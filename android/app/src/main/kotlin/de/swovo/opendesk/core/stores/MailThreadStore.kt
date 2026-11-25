package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MailAction
import de.swovo.opendesk.core.model.MailAudience
import de.swovo.opendesk.core.model.MailComment
import de.swovo.opendesk.core.model.MailMessage
import de.swovo.opendesk.core.model.MailMessageDetails
import de.swovo.opendesk.core.model.MailPerson
import de.swovo.opendesk.core.model.MailThreadDetail
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/** A teammate picked from the @ list while writing a comment. */
data class MailMention(val id: String, val name: String)

/** Comments are written as plain text with @ mentions and stored as the HTML the web's editor reads. */
object MailCommentText {
    fun html(text: String, mentions: List<MailMention>): String {
        var html = HtmlText.fromPlain(text)
        for (m in mentions.toSet().sortedByDescending { it.name.length }) {
            if (!Ids.ok(m.id)) continue
            val token = "@" + HtmlText.escape(m.name)
            val span = """<span data-type="mention" class="mention" data-id="${m.id}" data-label="${HtmlText.escape(m.name)}">$token</span>"""
            html = html.replace(token, span)
        }
        return html
    }

    /** The ids of the picked mentions still in the text, in order. */
    fun mentionIds(text: String, mentions: List<MailMention>): List<String> =
        mentions.filter { Ids.ok(it.id) && text.contains("@" + it.name) }.map { it.id }.distinct()
}

data class MailThreadState(
    val detail: MailThreadDetail? = null,
    val loading: Boolean = true,
    val error: String? = null,
    /** The conversation is a `404`/`403`: deleted, unshared, or a private account that is not the person's. Nothing of it is kept. */
    val gone: Boolean = false,
    /** Comments that arrived while the conversation was open (they glow once). */
    val freshComments: Set<String> = emptySet(),
    val postedComment: String? = null,
    /** The unsent comment and the comment it answers; also kept sealed. */
    val commentText: String = "",
    val replyTo: String? = null,
    val commentBusy: Boolean = false,
    val commentError: String? = null,
) {
    val thread get() = detail?.thread
    val messages: List<MailMessage> get() = detail?.messages?.filter { !it.draft }.orEmpty()
    val drafts: List<MailMessage> get() = detail?.messages?.filter { it.draft }.orEmpty()
}

/**
 * One open conversation: its messages, comments, shares and assignees, kept live (iOS `MailThreadStore`). In memory only; the one thing
 * kept is the unsent comment, in the sealed draft store under the account this store was made for. A `404`/`403` makes it gone.
 */
class MailThreadStore(
    id: String,
    private val api: ApiClient,
    private val mail: MailStore,
    private val scope: CoroutineScope,
    private val drafts: DraftStore,
    private val account: () -> DeviceAccount?,
    private val known: (DeviceAccount) -> Boolean = { true },
    private val workspaceId: String? = null,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
    private val saveDebounceMs: Long = 600,
    private val quietMs: Long = 350,
) {
    val id: String = Ids.require(id)
    private val mutable = MutableStateFlow(MailThreadState())
    val state: StateFlow<MailThreadState> = mutable.asStateFlow()
    /** The account this store belongs to, fixed at creation: a comment draft is only ever written under it. */
    private val owner: DeviceAccount? = account()
    private var quietJob: Job? = null
    private var saveJob: Job? = null
    private var seenMessages: Set<String>? = null
    private var restored = false

    // The key of the comment being sent: kept for a retry of the same text, a new one when it changed.
    private var commentKey: String? = null
    private var commentHash = 0

    private fun isGone(e: Throwable) = e is ApiError.Problem && (e.status == 404 || e.status == 403)

    private fun markGone() {
        mutable.value = MailThreadState(loading = false, gone = true)
        mail.drop(id)
    }

    val canAct: Boolean get() = mutable.value.detail?.canAct ?: false

    suspend fun load() {
        mutable.update { it.copy(loading = it.detail == null) }
        try {
            val value = api.get<MailThreadDetail>("v1/collab/threads/$id")
            mutable.update { s ->
                val known = s.detail?.comments?.map { it.id }?.toSet()
                val fresh = if (known == null) s.freshComments else s.freshComments + value.comments.map { it.id }.filter { it !in known }
                s.copy(detail = value, loading = false, error = null, gone = false, freshComments = fresh)
            }
            mail.update(value.thread)
            readDelivered()
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e is ApiError.Problem && e.status == 403 && e.code == "feature_disabled") { mail.collabRefused(); markGone() }
            else if (isGone(e)) markGone() else mutable.update { if (it.detail == null) it.copy(error = e.userMessage, loading = false) else it.copy(loading = false) }
        }
    }

    /** Shows it read when it opens and again for each message that arrives while it is on screen (the sidebar setting `mark_read_on_open`). */
    private suspend fun readDelivered() {
        val d = mutable.value.detail ?: return
        if (!d.canAct || !mail.state.value.prefs.markReadOnOpen) return
        val ids = d.messages.filter { !it.draft }.map { it.id }.toSet()
        val delivered = seenMessages?.let { (ids - it).isNotEmpty() } ?: true
        seenMessages = ids
        if (delivered && d.thread.unread) runCatching { act(MailAction.Read) }
    }

    // MARK: Actions

    suspend fun act(action: MailAction, folderId: String? = null, category: String? = null, until: String? = null) {
        val d = mutable.value.detail ?: return
        val before = d.thread
        val after = mail.state.value.applied(action, folderId, category, before)
        mutable.update { s -> s.copy(detail = s.detail?.copy(thread = after)) }
        try {
            val fresh = mail.act(listOf(id), action, folderId, category, until, known = listOf(before)).firstOrNull { it.id == id }
            if (fresh != null) mutable.update { s -> s.copy(detail = s.detail?.copy(thread = fresh)) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e is ApiError.Problem && e.status == 404) markGone()
            else mutable.update { s -> if (s.detail?.thread == after) s.copy(detail = s.detail.copy(thread = before)) else s }
            throw e
        }
    }

    suspend fun share(audience: MailAudience) {
        val value = api.send(ApiRequest("PUT", "v1/collab/threads/$id/shares", body = jsonBody("shares" to kotlinx.serialization.json.Json.encodeToJsonElement(MailAudience.serializer(), audience)).toString()), MailThreadDetail.serializer())
        apply(value)
    }

    suspend fun assign(userIds: List<String>, members: List<Member>) {
        val current = mutable.value.detail ?: return
        userIds.forEach { Ids.require(it) }
        val assignees = userIds.mapNotNull { uid -> current.thread.assignees.firstOrNull { it.id == uid } ?: members.firstOrNull { it.id == uid }?.let { m -> de.swovo.opendesk.core.model.UserRef(m.id, m.user.name, m.user.email, m.user.avatarUrl) } }
        val optimistic = current.thread.copy(assignees = assignees)
        mutable.update { s -> s.copy(detail = s.detail?.copy(thread = optimistic)) }
        try {
            apply(api.send(ApiRequest("PUT", "v1/collab/threads/$id/assignees", body = jsonBody("user_ids" to JsonArray(userIds.map { JsonPrimitive(it) })).toString()), MailThreadDetail.serializer()))
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mutable.update { s -> if (s.detail?.thread == optimistic) s.copy(detail = s.detail.copy(thread = current.thread)) else s }
            throw e
        }
    }

    suspend fun setFollowing(follow: Boolean) {
        val before = mutable.value.detail ?: return
        mutable.update { s -> s.copy(detail = s.detail?.copy(following = follow)) }
        try {
            if (follow) api.send(ApiRequest("PUT", "v1/collab/threads/$id/follow"), de.swovo.opendesk.core.model.EmptyBody.serializer()) else api.delete("v1/collab/threads/$id/follow")
        } catch (c: CancellationException) { throw c } catch (e: Exception) {
            mutable.update { s -> s.copy(detail = s.detail?.copy(following = before.following)) }; throw e
        }
    }

    private fun apply(value: MailThreadDetail) { mutable.update { it.copy(detail = value) }; mail.update(value.thread) }

    // MARK: Comments (the unsent text is sealed, bound to the account captured at creation)

    private class Snap(val text: String, val replyTo: String?)
    private fun snapshot() = mutable.value.let { Snap(it.commentText, it.replyTo) }

    /** Reads the sealed unsent comment once, when the conversation opens. */
    suspend fun restoreDraft() {
        if (restored) return
        restored = true
        val acc = owner ?: return
        val stored = drafts.load(acc, id, DraftKind.MailComment) ?: return
        mutable.update { if (it.commentText.isBlank()) it.copy(commentText = stored.text, replyTo = stored.replyTo.takeIf(Ids::ok)) else it }
    }

    fun setCommentText(text: String) {
        mutable.update { it.copy(commentText = text, commentError = null) }
        saveSoon()
    }

    fun setReplyTo(commentId: String?) { mutable.update { it.copy(replyTo = commentId?.takeIf(Ids::ok)) }; saveSoon() }

    private fun saveSoon() {
        val snap = snapshot()
        saveJob?.cancel()
        saveJob = scope.launch { delay(saveDebounceMs); persist(snap, leaving = false) }
    }

    /** Writes a snapshot (taken when the save was asked for, not when it runs) under the account this store was made for, and only while that account is still the open one. */
    private suspend fun persist(snap: Snap, leaving: Boolean) {
        val acc = owner ?: return
        if (leaving) { if (!known(acc)) return } else if (account()?.id != acc.id) return
        drafts.save(acc, id, DraftKind.MailComment, Draft(snap.text, replyTo = snap.replyTo.orEmpty()))
    }

    /** Saves what is typed before the store is dropped (a switch of account; a sign-out is checked by [known]). */
    suspend fun flushForLeave() { saveJob?.cancel(); persist(snapshot(), leaving = true) }

    fun cancel() { saveJob?.cancel(); quietJob?.cancel() }

    /**
     * Posts the typed comment. The text and the comment it answers are read once, before anything is reset; the request carries one key for
     * this text (a retry of the same text replays, a changed text gets a new key); a failure keeps the text in the bar. Runs in the
     * container's scope, so leaving the screen does not cancel it.
     */
    fun postComment(mentions: List<MailMention>): kotlinx.coroutines.Deferred<Boolean> {
        val snap = snapshot()
        // A save that is still waiting would write the text back after it was sent.
        saveJob?.cancel()
        return scope.async(kotlinx.coroutines.Dispatchers.Unconfined) {
            if (snap.text.isBlank()) return@async false
            mutable.update { it.copy(commentBusy = true, commentError = null) }
            val html = MailCommentText.html(snap.text, mentions)
            val ids = MailCommentText.mentionIds(snap.text, mentions)
            val hash = (html + "|" + snap.replyTo + "|" + ids.joinToString(",")).hashCode()
            if (commentKey == null || hash != commentHash) { commentKey = newKey(); commentHash = hash }
            try {
                val comment = api.post<MailComment>("v1/collab/threads/$id/comments", jsonBody("body_html" to html, "mentions" to JsonArray(ids.map { JsonPrimitive(it) }), "reply_to" to snap.replyTo), idempotencyKey = commentKey)
                mutable.update { s ->
                    val d = s.detail
                    val add = d != null && d.comments.none { it.id == comment.id }
                    val comments = if (add) d!!.comments + comment else d?.comments.orEmpty()
                    val next = d?.copy(comments = comments, thread = d.thread.copy(commentCount = comments.size))
                    // What was typed after the tap stays; only the text that was sent is cleared.
                    val cleared = if (s.commentText == snap.text) s.copy(commentText = "", replyTo = null) else s
                    cleared.copy(detail = next ?: s.detail, freshComments = s.freshComments + comment.id, postedComment = comment.id, commentBusy = false)
                }
                commentKey = null
                owner?.let { drafts.clear(it, id, DraftKind.MailComment) }
                mutable.value.detail?.thread?.let(mail::update)
                if (ids.isNotEmpty()) load()
                true
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (e is ApiError.Problem && e.status == 404) markGone()
                else mutable.update { it.copy(commentBusy = false, commentError = "Couldn't send the comment. Try again.") }
                false
            }
        }
    }

    suspend fun editComment(comment: MailComment, text: String, mentions: List<MailMention>) {
        Ids.require(comment.id)
        val saved = api.patch<MailComment>("v1/collab/comments/${comment.id}", jsonBody("body_html" to MailCommentText.html(text, mentions)))
        mutable.update { s -> s.copy(detail = s.detail?.copy(comments = s.detail.comments.map { if (it.id == saved.id) saved else it })) }
    }

    suspend fun deleteComment(comment: MailComment) {
        Ids.require(comment.id)
        val before = mutable.value.detail ?: return
        mutable.update { s -> s.copy(detail = s.detail?.let { d -> val cs = d.comments.filter { it.id != comment.id }; d.copy(comments = cs, thread = d.thread.copy(commentCount = cs.size)) }) }
        try { api.delete("v1/collab/comments/${comment.id}") } catch (c: CancellationException) { throw c } catch (e: Exception) {
            // Only this comment goes back, into the comments as they are now.
            mutable.update { s -> s.copy(detail = s.detail?.let { d -> if (d.comments.none { it.id == comment.id }) {
                val at = before.comments.indexOfFirst { it.id == comment.id }
                // A comment that was never in the list has nothing to put back.
                if (at < 0) d else {
                    val cs = d.comments.toMutableList().also { list -> list.add(at.coerceIn(0, list.size), before.comments[at]) }
                    d.copy(comments = cs, thread = d.thread.copy(commentCount = cs.size))
                }
            } else d }) }
            throw e
        }
        mutable.value.detail?.thread?.let(mail::update)
    }

    // MARK: Reads

    suspend fun details(message: MailMessage): MailMessageDetails = api.get("v1/collab/messages/${Ids.require(message.id)}/details")

    suspend fun person(email: String): MailPerson = api.get("v1/collab/person", mapOf("email" to email, "exclude" to id, "limit" to "8"))

    suspend fun syncAccount() {
        val acc = mutable.value.detail?.account?.id ?: return
        api.send(ApiRequest("POST", "v1/collab/accounts/${Ids.require(acc)}/sync", body = "{}"), de.swovo.opendesk.core.model.EmptyBody.serializer())
    }

    // MARK: Realtime

    fun handle(update: RealtimeUpdate) {
        when (update) {
            RealtimeUpdate.Resync -> scheduleQuiet()
            is RealtimeUpdate.Event -> {
                val e = update.envelope
                if (workspaceId != null && e.workspaceId.isNotEmpty() && e.workspaceId != workspaceId) return
                if (e.type == "event.hidden" || e.visibility == "hidden") return
                when (e.type) {
                    "collab.changed" -> {
                        val ids = (e.data as? kotlinx.serialization.json.JsonObject)?.get("thread_ids")?.let { it as? JsonArray }?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                        val acc = e.string("account_id")
                        if (id in ids || ids.isEmpty() && acc != null && acc == mutable.value.detail?.account?.id) scheduleQuiet()
                    }
                    "collab.accounts" -> if (e.string("account_id") == mutable.value.detail?.account?.id) scheduleQuiet()
                }
            }
        }
    }

    private fun scheduleQuiet() {
        quietJob?.cancel()
        quietJob = scope.launch { delay(quietMs); load() }
    }
}
