package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.support.Clock
import de.swovo.opendesk.core.support.RichSpan
import de.swovo.opendesk.core.support.RichText
import de.swovo.opendesk.core.support.SystemClock
import kotlinx.serialization.Serializable
import java.security.MessageDigest

enum class DraftKind(val raw: String) { Reply("reply"), Note("note"), Thread("thread"), MailComment("mailcomment"), MailCompose("mailcompose"),
    /** Knowledge: a wiki page being edited (title in `subject`, markdown in `text`), a comment on a page, and the forms of an article and a changelog entry (`text` holds the form as JSON). */
    WikiPage("wikipage"), WikiComment("wikicomment"), KbArticle("kbarticle"), Changelog("changelog"),
    /** Settings: a long text typed in a settings form (a saved reply body); the record id carries the page, the mode, the target and the workspace. */
    Settings("settings") }

/** What was typed and not sent: the text as typed (never HTML), who it is copied to, the files already uploaded for it. */
@Serializable
data class Draft(
    val text: String,
    val cc: List<String> = emptyList(),
    val attachmentIds: List<String> = emptyList(),
    val savedAtMs: Long = 0,
    /** Mail compose only: recipients, subject and the comment a reply is to (ids and text typed by the person; empty for tickets). */
    val to: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String = "",
    val replyTo: String = "",
    /** Replies and notes: the formatting of [text] (marks, links, lists, mentions). Drafts saved before it existed have none. */
    val spans: List<RichSpan> = emptyList(),
)

/**
 * Unsent replies and notes, one per account, ticket and kind, kept only in the sealed store (AES-GCM under the Keystore, the
 * record's name as associated data, so a draft cannot be moved to another ticket or account). They are wiped with the account
 * ([wipe], called from the session's `onAccountEnded`) and dropped after [MAX_AGE_MS]. Nothing of a draft is in a Bundle, a
 * log or a plain preference.
 */
class DraftStore(private val sealed: SealedStore, private val clock: Clock = SystemClock) {
    suspend fun load(account: DeviceAccount, ticketId: String, kind: DraftKind): Draft? {
        val name = recordName(account, ticketId, kind) ?: return null
        val raw = sealed.get(name) ?: return null
        val draft = runCatching { ApiJson.decodeFromString(Draft.serializer(), raw.toString(Charsets.UTF_8)) }.getOrNull()
        if (draft == null || clock.nowMs() - draft.savedAtMs > MAX_AGE_MS) { sealed.remove(name); return null }
        return if (draft.spans.isEmpty()) draft else draft.copy(spans = RichText.normalize(draft.text, draft.spans))
    }

    suspend fun save(account: DeviceAccount, ticketId: String, kind: DraftKind, draft: Draft) {
        val name = recordName(account, ticketId, kind) ?: return
        if (draft.text.isBlank() && draft.attachmentIds.isEmpty() && draft.to.isEmpty() && draft.subject.isBlank()) { sealed.remove(name); return }
        sealed.put(name, ApiJson.encodeToString(Draft.serializer(), draft.copy(savedAtMs = clock.nowMs())).toByteArray(Charsets.UTF_8))
    }

    suspend fun clear(account: DeviceAccount, ticketId: String, kind: DraftKind) {
        recordName(account, ticketId, kind)?.let { sealed.remove(it) }
    }

    /** Drops the draft only if it is still the text that was sent: what was typed since a held reply went out is not lost. */
    suspend fun clearIfSent(account: DeviceAccount, ticketId: String, kind: DraftKind, text: String) {
        if (load(account, ticketId, kind)?.text == text) clear(account, ticketId, kind)
    }

    /** Every draft of an account: sign-out, removal, an ended session, a deleted account. */
    suspend fun wipe(account: DeviceAccount) {
        val prefix = prefix(account)
        for (name in sealed.names()) if (name.startsWith(prefix)) sealed.remove(name)
    }

    internal fun recordName(account: DeviceAccount, ticketId: String, kind: DraftKind): String? =
        if (ID.matches(ticketId)) prefix(account) + kind.raw + "." + ticketId else null

    private fun prefix(account: DeviceAccount): String = "draft." + MessageDigest.getInstance("SHA-256").digest(account.id.toByteArray()).take(8).joinToString("") { "%02x".format(it) } + "."

    companion object {
        const val MAX_AGE_MS = 30L * 24 * 3600 * 1000
        private val ID = de.swovo.opendesk.core.support.Ids.REGEX
    }
}
