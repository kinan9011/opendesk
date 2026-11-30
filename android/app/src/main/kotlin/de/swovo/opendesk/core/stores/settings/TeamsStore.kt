package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.TeamFull
import de.swovo.opendesk.core.model.TeamMemberRole
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class TeamsState(val teams: List<TeamFull> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/**
 * The workspace's teams: name, description, who is in it, whether it is private. A change to the members keeps each person's role (the server replaces the
 * whole list), a rename sends the name alone. Colours, signatures, hours and assignment rules stay on the web. A `404` removes the team from every list.
 */
class TeamsStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val gate: Gate,
    private val scope: CoroutineScope,
    private val role: () -> Role,
    private val onChanged: () -> Unit = {},
) : SettingsStore {
    private val mutable = MutableStateFlow(TeamsState())
    val state: StateFlow<TeamsState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    val write = Capability.write(SettingsPage.Teams)
    @Volatile private var generation = 0
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var again = false

    private fun sorted(l: List<TeamFull>) = l.sortedBy { it.name.lowercase() }

    suspend fun load() {
        val gen = ++generation
        try {
            val all = mutableListOf<TeamFull>()
            var cursor: String? = null
            var pages = 0
            do {
                val query = buildMap { put("limit", "100"); cursor?.let { put("cursor", it) } }
                val page: Page<TeamFull> = api.get("v1/teams", query, bound.scope)
                all += page.data.filter { Ids.ok(it.id) }
                cursor = page.nextCursor
            } while (cursor != null && ++pages < 50)
            if (gen == generation && bound.live()) mutable.value = TeamsState(sorted(all), loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    override fun handle(update: RealtimeUpdate) {
        val relevant = update is RealtimeUpdate.Resync || (update is RealtimeUpdate.Event && update.envelope.type.startsWith("team."))
        if (!relevant) return
        if (!running.compareAndSet(false, true)) { again = true; return }
        scope.launch { try { do { again = false; load() } while (again) } finally { running.set(false) } }
    }

    fun canWrite(): Boolean = gate.offers(write)
    /** A private team is seen by its members; an admin who is not on one joins it (as an observer) to see its tickets. */
    fun canJoin(team: TeamFull, me: String?): Boolean = role().isAdmin && me != null && team.roles.none { it.userId == me }
    fun canLeave(team: TeamFull, me: String?): Boolean = me != null && team.roles.any { it.userId == me }

    suspend fun create(name: String, description: String, memberIds: Set<String>, private: Boolean): String? {
        if (!canWrite()) return RefusalText.Write
        val clean = name.trim()
        if (clean.isEmpty()) return "Give the team a name."
        if (clean.length > 80) return "Keep the name to 80 characters."
        if (description.length > 280) return "Keep the description to 280 characters."
        val ids = memberIds.filter { Ids.ok(it) }
        val body = buildJsonObject {
            put("name", clean)
            if (description.isNotBlank()) put("description", description.trim())
            if (private) put("private", true)
            put("member_ids", buildJsonArray { ids.sorted().forEach { add(JsonPrimitive(it)) } })
        }
        val result = sender.attempt { api.post<TeamFull>("v1/teams", body, bound.scope, idempotencyKey = createKey.forBody(body.toString())).also { createKey.reset() } }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(write, failure); return failure.userMessage }
        result.getOrNull()?.let { saved -> if (bound.live() && Ids.ok(saved.id)) mutable.value = mutable.value.copy(teams = sorted(mutable.value.teams + saved)) }
        onChanged()
        return null
    }

    /** Saves a rename, a description or a new member list: only what changed is sent, and a member list keeps every kept person's role. */
    suspend fun update(team: TeamFull, name: String, description: String, memberIds: Set<String>): String? {
        if (!canWrite()) return RefusalText.Write
        val clean = name.trim()
        if (clean.isEmpty()) return "Give the team a name."
        if (clean.length > 80) return "Keep the name to 80 characters."
        if (description.length > 280) return "Keep the description to 280 characters."
        val before = team.roles.map { it.userId }.toSet()
        val ids = memberIds.filter { Ids.ok(it) }.toSet()
        val body = buildJsonObject {
            if (clean != team.name) put("name", clean)
            if (description.trim() != team.description) put("description", description.trim())
            if (ids != before) put("members", buildJsonArray {
                for (id in ids.sorted()) add(buildJsonObject { put("user_id", id); put("role", team.roles.firstOrNull { it.userId == id }?.role ?: "member") })
            })
        }
        if (body.isEmpty()) return null
        val result = sender.attempt { api.patch<TeamFull>("v1/teams/${Ids.require(team.id)}", body, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) return failed(team.id, failure)
        result.getOrNull()?.let { saved -> if (bound.live()) mutable.value = mutable.value.copy(teams = sorted(mutable.value.teams.map { if (it.id == saved.id) saved else it })) }
        onChanged()
        return null
    }

    suspend fun delete(team: TeamFull): String? {
        if (!canWrite()) return RefusalText.Write
        val result = sender.attempt { api.delete("v1/teams/${Ids.require(team.id)}", workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(write, failure); return failure.userMessage }
        remove(team.id)
        return null
    }

    /** `POST /v1/teams/{id}/join` answers the team. */
    suspend fun join(team: TeamFull): String? = membership(team) { api.post<TeamFull>("v1/teams/${Ids.require(team.id)}/join", null, bound.scope) }

    /** `POST /v1/teams/{id}/leave` answers 204 with no body. */
    suspend fun leave(team: TeamFull): String? = membership(team) { api.post<EmptyBody>("v1/teams/${Ids.require(team.id)}/leave", null, bound.scope) }

    private suspend fun membership(team: TeamFull, call: suspend () -> Any?): String? {
        val result = sender.attempt { call() }
        val failure = result.exceptionOrNull()
        if (failure != null) return failed(team.id, failure)
        scope.launch { load(); onChanged() }
        return null
    }

    private fun failed(id: String, failure: Throwable): String {
        if (failure.statusOrZero == 404) { remove(id); return SettingsText.GONE }
        gate.refuseFrom(write, failure)
        return failure.userMessage
    }

    /** A team that is gone leaves this list; the caller's lookups reload through [onChanged] (lesson 5). */
    private fun remove(id: String) { if (bound.live()) mutable.value = mutable.value.copy(teams = mutable.value.teams.filter { it.id != id }); onChanged() }

    override fun stop() { generation++ }
}
