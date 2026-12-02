package de.swovo.opendesk.core.settings.collab

import de.swovo.opendesk.core.settings.DisplayName
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.support.Ids
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Who an account is shared with (`collab/types.go` `Audience`): everyone, teams, people, and the pending invitations by id (their addresses are never kept). */
data class AccountAudience(val everyone: Boolean = false, val teamIds: List<String> = emptyList(), val userIds: List<String> = emptyList(), val invitedIds: List<String> = emptyList())

/**
 * One mail account of the person's list, as `GET /v1/collab/accounts` answers it (`collab/types.go` `MailAccount` 119). Only what the page needs: no signature, no addresses of its identities, no mail.
 * [ownerId] is null for an account whose owner left (it stays shared).
 */
data class MailAccountRow(
    val id: String, val provider: String, val email: String, val name: String, val color: String, val ownerId: String?, val ownerName: String, val visibility: String, val audience: AccountAudience,
    val status: String, val reconnect: Boolean, val lastSyncedAt: String?, val canManage: Boolean, val handling: Boolean, val replyAll: Boolean,
) {
    val isPrivate: Boolean get() = visibility != "shared"
    val label: String get() = name.ifEmpty { email }

    companion object {
        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        private fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
        private fun JsonObject.ids(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(Ids::ok) }.take(250)

        fun parse(o: JsonObject): MailAccountRow? {
            val id = o.str("id").takeIf(Ids::ok) ?: return null
            val owner = o["owner"] as? JsonObject
            val shared = o["shared_with"] as? JsonObject
            val invited = (shared?.get("invited") as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf(Ids::ok) }.take(250)
            return MailAccountRow(
                id, o.str("provider").let { if (it == "google" || it == "microsoft") it else "imap" }, PlainText.clean(o.str("email"), 254), PlainText.clean(o.str("name"), 80), o.str("color").let { if (it in MailAccountRules.COLORS) it else "gray" },
                owner?.str("id")?.takeIf(Ids::ok), PlainText.clean(owner?.str("name").orEmpty(), 80), if (o.str("visibility") == "shared") "shared" else "private",
                AccountAudience(shared?.flag("everyone") == true, shared?.ids("team_ids").orEmpty(), shared?.ids("user_ids").orEmpty(), invited),
                o.str("status").let { if (it in setOf("syncing", "active", "error", "paused")) it else "active" }, o.flag("reconnect"), o.str("last_synced_at").takeIf { it.length in 10..40 }, o.flag("can_manage"), o.flag("handling_enabled"), o.flag("reply_all"),
            )
        }
    }
}

/** What a person changes on one account: only the parts that differ from the row go to the server. */
data class AccountEdit(
    val name: String? = null, val color: String? = null, val replyAll: Boolean? = null, val handling: Boolean? = null, val visibility: String? = null, val audience: AccountAudience? = null,
    /** The row the form was opened from. A part of the form counts as changed only when it differs from THIS, never from a row that was read again meanwhile: a save of a colour must not send an old audience over somebody else's newer one. Null: the row itself. */
    val base: MailAccountRow? = null,
)

/**
 * The rules of `PATCH /v1/collab/accounts/{id}` (`collab/api_accounts.go` 95-325, `access.go` 175 `checkAudience`) and the words for an account's status. Mirrored: a name goes through the workspace name rule (an empty
 * name resets to the address), a colour is one of ten, a private account is the owner's alone to make (an account whose owner left stays shared), handling is for shared accounts, an audience is at most 50 teams and
 * 200 people, and **a sent audience replaces everything, the pending invitations too** (`saveAudience` 243): the invitations of the latest answer are always sent back.
 */
object MailAccountRules {
    val COLORS = listOf("gray", "red", "orange", "amber", "green", "teal", "blue", "indigo", "violet", "pink")
    const val MAX_TEAMS = 50
    const val MAX_USERS = 200

    fun colorTitle(c: String) = c.replaceFirstChar { it.uppercase() }

    /** The words for an account's state; the provider's own error text is never shown. */
    fun statusLine(a: MailAccountRow): String = when {
        a.reconnect -> "Reconnect needed: the provider refused the saved sign-in. Connect it again on the web to resume syncing."
        a.status == "error" -> "Syncing failed. It tries again by itself; Sync now tries at once."
        a.status == "paused" -> "Syncing is paused."
        a.status == "syncing" -> "Syncing"
        else -> "Active"
    }

    fun statusTitle(a: MailAccountRow): String = when { a.reconnect -> "Reconnect needed"; a.status == "error" -> "Error"; a.status == "paused" -> "Paused"; a.status == "syncing" -> "Syncing"; else -> "Active" }

    /** The people a row may be shown to: the person's own accounts, and the accounts shared with them. The server never sends another member's private account; if one arrives anyway it is not drawn. */
    fun visibleTo(a: MailAccountRow, me: String): Boolean = !a.isPrivate || a.ownerId == me

    /** Only the owner makes an account private, and an account with no owner cannot be. */
    fun canMakePrivate(a: MailAccountRow, me: String): Boolean = a.ownerId != null && a.ownerId == me

    /** The line for an edit the server would refuse, or null. */
    fun problem(a: MailAccountRow, e: AccountEdit, me: String): String? {
        // Go keeps the address as the name of an account that has none, and accepts a name equal to it (case-insensitively) without the name rule (`api_accounts.go` 114-116): a name left as it is, or equal to the address, is not judged.
        e.name?.let { n -> val clean = DisplayName.normalize(n); if (clean.isNotEmpty() && clean != a.name && clean != (e.base?.name ?: a.name) && !clean.equals(a.email, true)) DisplayName.problem("Name", n)?.let { return it } }
        e.color?.let { if (it !in COLORS) return "Choose one of the colours." }
        val visibility = e.visibility ?: a.visibility
        if (e.visibility != null && visibility != "shared" && visibility != "private") return "Choose private or shared."
        if (visibility == "private" && a.visibility != "private" && !canMakePrivate(a, me)) return if (a.ownerId == null) "An account whose owner left stays shared. Disconnect it instead." else "Only the member who connected an account can make it private."
        if (e.handling == true && visibility != "shared") return "Tracking what needs action is for shared accounts."
        e.audience?.let { au -> if (au.teamIds.size > MAX_TEAMS || au.userIds.size > MAX_USERS) return "Share with at most 50 teams and 200 people." }
        return null
    }

    /** Whether the account may be synced by this person: Go's `visibleAccount` (`api_accounts.go` 373, `access.go` 45) has no admin exception, so an account with no owner is offered only when it is shared with everyone or with the person themselves (a team the person is in is not known here, so it is not offered). */
    fun canSync(a: MailAccountRow, me: String): Boolean = a.ownerId != null || a.audience.everyone || me in a.audience.userIds

    /**
     * The PATCH body: only what the person changed, judged against the row the form was opened from ([AccountEdit.base]) and left out when it already is what the latest row says. A change of visibility or audience sends the whole
     * audience with the invitations of the LATEST row [a] (the server replaces them with what is sent, so an invitation accepted meanwhile is never put back). Empty when nothing changed.
     */
    fun body(a: MailAccountRow, e: AccountEdit): JsonObject {
        val b = e.base ?: a
        val visTouched = e.visibility != null && e.visibility != b.visibility
        val sharing = if (visTouched) e.visibility else a.visibility
        return buildJsonObject {
            e.name?.let { n ->
                val clean = DisplayName.normalize(n)
                fun same(r: MailAccountRow) = clean == r.name || (clean.isEmpty() && r.name.isEmpty()) || (clean.equals(r.email, true) && r.name.equals(r.email, true))
                if (!same(b) && !same(a)) put("name", clean)
            }
            e.color?.let { if (it != b.color && it != a.color) put("color", it) }
            e.replyAll?.let { if (it != b.replyAll && it != a.replyAll) put("reply_all", it) }
            e.handling?.let { if (it != b.handling && it != a.handling) put("handling_enabled", it) }
            if (visTouched && e.visibility != a.visibility) put("visibility", e.visibility)
            val au = e.audience
            val audTouched = au != null && au != b.audience
            if (sharing == "shared" && (audTouched || (visTouched && a.visibility != "shared"))) {
                val send = au ?: a.audience
                put("shared_with", buildJsonObject {
                    put("everyone", send.everyone)
                    put("team_ids", JsonArray(send.teamIds.distinct().map { JsonPrimitive(it) }))
                    put("user_ids", JsonArray(send.userIds.distinct().map { JsonPrimitive(it) }))
                    put("invited", JsonArray(a.audience.invitedIds.distinct().map { id -> buildJsonObject { put("id", id) } }))
                })
            }
        }
    }
}
