package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Invitation
import de.swovo.opendesk.core.model.InvitationLink
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.MemberRules
import de.swovo.opendesk.core.settings.Need
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

data class MembersState(
    val members: List<Member> = emptyList(),
    val invitations: List<Invitation> = emptyList(),
    val loaded: Boolean = false,
    val error: String? = null,
)

/**
 * The workspace's people and invitations. Every change waits for the server (no optimistic write: a role, a removal and an invitation are what the
 * server says they are), goes through the API's own sign-in check, and is offered by the member rules. A `403 forbidden` removes the control; a
 * `404` removes the row everywhere. An invitation's link is a secret and goes straight to the overlay.
 */
class MembersStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val gate: Gate,
    private val stepUp: StepUp,
    private val secrets: SecretPresenter,
    private val scope: CoroutineScope,
    private val me: () -> String?,
    private val role: () -> Role,
) : SettingsStore {
    private val mutable = MutableStateFlow(MembersState())
    val state: StateFlow<MembersState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val inviteKey = AttemptKey()
    val change = Capability.ChangeRole
    val grant = Capability.GrantAdmin
    val remove = Capability.RemoveMember
    val invite = Capability.op("member.invite", Need.Admin)
    @Volatile private var generation = 0
    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun sorted(list: List<Member>) = list.sortedBy { it.user.name.lowercase().ifEmpty { it.user.email.orEmpty().lowercase() } }

    /** Every page: the people the list holds are the people the rules are judged against. */
    suspend fun load() {
        val gen = ++generation
        try {
            val all = mutableListOf<Member>()
            var cursor: String? = null
            var pages = 0
            do {
                val query = buildMap { put("limit", "100"); cursor?.let { put("cursor", it) } }
                val page: Page<Member> = api.get("v1/members", query, bound.scope)
                all += page.data.filter { Ids.ok(it.user.id) }
                cursor = page.nextCursor
            } while (cursor != null && ++pages < 50)
            val invites = if (role().isAdmin) runCatching { api.get<Page<Invitation>>("v1/invitations", mapOf("limit" to "100"), bound.scope).data.filter { Ids.ok(it.id) } }.getOrDefault(emptyList()) else emptyList()
            // The list is replaced whole: a person who left, or a row that no longer qualifies, is gone (lesson 6).
            if (gen == generation && bound.live()) mutable.value = MembersState(sorted(all), invites, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /** A second event while a reload runs is not lost: the loop runs again once. */
    override fun handle(update: RealtimeUpdate) {
        val relevant = update is RealtimeUpdate.Resync || (update is RealtimeUpdate.Event && (update.envelope.type.startsWith("member.") || update.envelope.type.startsWith("invitation.")))
        if (!relevant) return
        if (!pending.compareAndSet(false, true)) { again = true; return }
        scope.launch { try { do { again = false; load() } while (again) } finally { pending.set(false) } }
    }
    @Volatile private var again = false

    fun assignable(target: Member): List<Role> = if (gate.offers(change)) MemberRules.assignable(role(), me().orEmpty(), target).filter { it != Role.Admin || gate.offers(grant) } else emptyList()
    fun canRemove(target: Member): Boolean = gate.offers(remove) && MemberRules.canRemove(role(), me().orEmpty(), target)

    suspend fun setRole(target: Member, newRole: Role): String? {
        if (newRole !in assignable(target)) return RefusalText.Write
        val wire = when (newRole) { Role.Owner -> return RefusalText.Write; Role.Admin -> "admin"; Role.Agent -> "agent"; Role.Viewer -> "viewer" }
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.patch<Member>("v1/members/${Ids.require(target.user.id)}", jsonBody("role" to wire), bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null) return failed(target.user.id, if (newRole == Role.Admin) grant else change, failure)
        result.getOrNull()?.let { saved -> adopt(saved) }
        return null
    }

    suspend fun removeMember(target: Member): String? {
        if (!canRemove(target)) return RefusalText.Write
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.delete("v1/members/${Ids.require(target.user.id)}", workspace = bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) return failed(target.user.id, remove, failure)
        if (bound.live()) mutable.value = mutable.value.copy(members = mutable.value.members.filter { it.user.id != target.user.id })
        return null
    }

    /** Leaves the workspace (`DELETE /v1/members/{own id}`); the owner hands it over first (`409 owner_cannot_leave`). */
    suspend fun leave(afterLeaving: suspend () -> Unit): String? {
        val id = me() ?: return SettingsText.ENDED
        if (!MemberRules.canLeave(role())) return "Transfer ownership before you leave."
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.delete("v1/members/${Ids.require(id)}", workspace = bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) return failure.userMessage
        runCatching { afterLeaving() }
        return null
    }

    /** An agent's own delete rule over the workspace's: `default`, `off`, `own` or `all` (admins only; agents only). */
    suspend fun setDeleteRule(target: Member, rule: String): String? {
        if (rule !in listOf("default", "off", "own", "all") || !MemberRules.canSetDeleteRule(role(), target) || !gate.offers(change)) return RefusalText.Write
        val result = sender.attempt { api.patch<Member>("v1/members/${Ids.require(target.user.id)}/permissions", jsonBody("message_delete" to rule), bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) return failed(target.user.id, change, failure)
        result.getOrNull()?.let { adopt(it) }
        return null
    }

    // MARK: Invitations

    /** One key per attempt: a retry of the same address and role replays, another is a new invitation. */
    suspend fun invite(email: String, newRole: Role): String? {
        if (!gate.offers(invite)) return RefusalText.Write
        val clean = email.trim()
        if (!MemberRules.emailOk(clean)) return "Enter a full email address."
        if (newRole !in MemberRules.inviteRoles(role())) return RefusalText.Write
        val wire = newRole.name.lowercase()
        val body = jsonBody("email" to clean, "role" to wire)
        val key = inviteKey.forBody(body.toString())
        val result = sender.attempt { api.post<Invitation>("v1/invitations", body, bound.scope, idempotencyKey = key) }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(invite, failure); return failure.userMessage }
        inviteKey.reset()
        result.getOrNull()?.let { inv -> if (bound.live() && Ids.ok(inv.id)) mutable.value = mutable.value.copy(invitations = mutable.value.invitations.filter { it.id != inv.id } + inv) }
        return null
    }

    suspend fun resend(id: String): String? {
        if (!gate.offers(invite)) return RefusalText.Write
        val result = sender.attempt { api.post<Invitation>("v1/invitations/${Ids.require(id)}/resend", null, bound.scope) }
        val failure = result.exceptionOrNull() ?: return null
        return invitationFailed(id, failure)
    }

    suspend fun revoke(id: String): String? {
        if (!gate.offers(invite)) return RefusalText.Write
        val result = sender.attempt { api.delete("v1/invitations/${Ids.require(id)}", workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(invite, failure); return failure.userMessage }
        if (bound.live()) mutable.value = mutable.value.copy(invitations = mutable.value.invitations.filter { it.id != id })
        return null
    }

    /** The link of an invitation goes to the overlay and nowhere else: it signs someone in as the invited person, and is never copied unless the person taps Copy there. */
    suspend fun showLink(id: String): String? {
        if (!gate.offers(invite)) return RefusalText.Write
        val result = sender.attempt { api.post<InvitationLink>("v1/invitations/${Ids.require(id)}/link", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) return invitationFailed(id, failure)
        val link = result.getOrNull() ?: return SettingsText.GONE
        return when (secrets.offer("Invitation link", SecretPresenter.Kind.InviteLink, listOf(SecretPresenter.Item("Link", link.url)), owner = bound.workspaceOwner())) {
            de.swovo.opendesk.core.settings.ShowResult.Shown -> null
            de.swovo.opendesk.core.settings.ShowResult.Busy -> SettingsText.BUSY
            de.swovo.opendesk.core.settings.ShowResult.Stale -> SettingsText.ENDED
        }
    }

    private fun invitationFailed(id: String, failure: Throwable): String {
        if (failure.statusOrZero == 404) { mutable.value = mutable.value.copy(invitations = mutable.value.invitations.filter { it.id != id }); return SettingsText.GONE }
        gate.refuseFrom(invite, failure)
        return failure.userMessage
    }

    private fun adopt(saved: Member) { if (bound.live() && Ids.ok(saved.user.id)) mutable.value = mutable.value.copy(members = sorted(mutable.value.members.map { if (it.user.id == saved.user.id) saved.copy(presence = it.presence, openTickets = saved.openTickets ?: it.openTickets) else it })) }

    private fun failed(userId: String, cap: Capability, failure: Throwable): String {
        if (failure.statusOrZero == 404) { mutable.value = mutable.value.copy(members = mutable.value.members.filter { it.user.id != userId }); return SettingsText.GONE }
        gate.refuseFrom(cap, failure)
        return failure.userMessage
    }

    override fun stop() { generation++ }
}
