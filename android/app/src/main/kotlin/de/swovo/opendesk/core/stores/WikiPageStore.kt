package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.WikiComments
import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiThread
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WikiPageState(
    val page: WikiPage? = null,
    val loading: Boolean = true,
    val error: String? = null,
    /** A `404` or `403`: the page is gone for this person. Nothing of it is kept but, in memory, what they had typed (one "Copy my text"). */
    val gone: Boolean = false,
    val typedCopy: String? = null,
    val threads: List<WikiThread> = emptyList(),
    val following: Boolean = false,
    val commentsLoading: Boolean = false,
    val commentsError: String? = null,
)

/**
 * One open wiki page: its read, its autosaver ([saver], opened once the page is there), its comment threads and whether the person follows it.
 * Bound to the account and workspace it was opened under; the store lives in the hub, so rotating the phone or leaving the screen loses nothing
 * and cancels no write. A `404` or `403` on the page or its comments makes it gone: the tree forgets it and its subpages, the saver stops, and
 * nothing of the page stays here.
 */
class WikiPageStore(
    val id: String,
    private val api: ApiClient,
    private val bound: Bound,
    private val drafts: DraftStore,
    private val scope: CoroutineScope,
    private val wiki: WikiStore,
) {
    private val mutable = MutableStateFlow(WikiPageState())
    val state: StateFlow<WikiPageState> = mutable.asStateFlow()
    var saver: WikiSaver? = null
        private set
    private val saverState = MutableStateFlow<WikiSaver?>(null)
    val saverFlow: StateFlow<WikiSaver?> = saverState.asStateFlow()
    private var loadJob: Job? = null
    private var commentsJob: Job? = null

    init { Ids.require(id) }

    fun load() {
        loadJob?.cancel()
        loadJob = scope.launch {
            mutable.update { it.copy(loading = true) }
            try {
                val page = api.send(ApiRequest("GET", "v1/wiki/pages/$id", workspace = bound.scope), WikiPage.serializer())
                if (!bound.live()) return@launch
                // A page read from the trash stays out of the tree.
                if (!page.inTrash) wiki.upsert(page.node)
                val current = saver
                if (current == null) {
                    val created = WikiSaver(page, api, bound, drafts, scope, onGone = { markGone() })
                    saver = created; saverState.value = created
                    mutable.update { it.copy(page = page, loading = false, error = null, gone = false) }
                    created.restoreDraft()
                } else {
                    current.rebase(page)
                    mutable.update { it.copy(page = page, loading = false, error = null, gone = false) }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (!bound.live()) return@launch
                if (e.isGoneOnRead) markGone() else mutable.update { it.copy(loading = false, error = e.userMessage) }
            }
        }
    }

    fun loadComments() {
        commentsJob?.cancel()
        commentsJob = scope.launch {
            mutable.update { it.copy(commentsLoading = true) }
            try {
                val comments = api.send(ApiRequest("GET", "v1/wiki/pages/$id/comments", workspace = bound.scope), WikiComments.serializer())
                if (!bound.live()) return@launch
                mutable.update { it.copy(threads = comments.data, following = comments.following, commentsLoading = false, commentsError = null) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (!bound.live()) return@launch
                if (e.isGoneOnRead) markGone() else mutable.update { it.copy(commentsLoading = false, commentsError = e.userMessage) }
            }
        }
    }

    @Volatile private var goneInProgress = false

    /** Gone for this person: the tree forgets the page and its subpages, the saver stops, and only a memory copy of the typing remains. */
    fun markGone() {
        if (mutable.value.gone || goneInProgress) return
        goneInProgress = true
        val typed = saver?.typedText()
        saver?.haltGone()
        saver = null; saverState.value = null
        pendingComment = null; commentJob?.cancel()
        // The tree and favorites forget the page first: whoever sees this page gone sees the tree without it. (The tree calls back into this store; goneInProgress turns that into a no-op.)
        try { wiki.gone(id) } finally { goneInProgress = false }
        mutable.value = WikiPageState(page = null, loading = false, gone = true, typedCopy = typed)
        scope.launch { runCatching { drafts.clear(bound.owner, id, DraftKind.WikiPage); drafts.clear(bound.owner, id, DraftKind.WikiComment) } }
    }

    /** The one "Copy my text" of a gone page is taken: nothing stays in memory. */
    fun clearTypedCopy() { mutable.update { it.copy(typedCopy = null) } }

    // Writes (each bound to the account and workspace the page was opened under; the answer is applied only while they still hold)

    private fun <T> guarded(b: Bound, v: T?): T? = if (b.live()) v else null

    /** Posts a comment (a new thread, or a reply in [threadId]); one key per attempt, supplied by the caller (the same for a retry of the same text). True when it was sent. */
    suspend fun postComment(text: String, threadId: String?, key: String): Boolean {
        threadId?.let { Ids.require(it) }
        val html = de.swovo.opendesk.core.support.HtmlText.fromPlain(text)
        if (html.isEmpty() || !bound.live()) return false
        return try {
            val body = kotlinx.serialization.json.buildJsonObject { put("body_html", kotlinx.serialization.json.JsonPrimitive(html)); threadId?.let { put("thread_id", kotlinx.serialization.json.JsonPrimitive(it)) } }
            api.post<WikiThread>("v1/wiki/pages/$id/comments", body, bound.scope, idempotencyKey = key)
            if (bound.live()) { loadComments(); runCatching { drafts.clear(bound.owner, id, DraftKind.WikiComment) } }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) { if (e.isGoneOnWrite) markGone() else mutable.update { it.copy(commentsError = e.userMessage) } }
            false
        }
    }

    /** The unsent comment of this page, sealed under the account (never in saved state). */
    suspend fun commentDraft(): String? = if (bound.live()) runCatching { drafts.load(bound.owner, id, DraftKind.WikiComment) }.getOrNull()?.text else null
    @Volatile private var pendingComment: String? = null
    private var commentJob: Job? = null

    /** The comment box changed: sealed after a pause (or cleared when emptied), and by [flushForLeave] if the person leaves sooner. */
    fun typedComment(text: String) {
        pendingComment = text
        commentJob?.cancel()
        commentJob = scope.launch { if (text.isNotBlank()) delay(800); persistComment() }
    }

    private suspend fun persistComment() {
        val text = pendingComment ?: return
        if (!bound.accountLive() || mutable.value.gone) return
        runCatching { if (text.isBlank()) drafts.clear(bound.owner, id, DraftKind.WikiComment) else drafts.save(bound.owner, id, DraftKind.WikiComment, Draft(text = text)) }
        // Only what was written is forgotten: a newer text typed while the write ran is kept for its own write.
        if (pendingComment == text) pendingComment = null
    }

    suspend fun saveCommentDraft(text: String) { if (bound.accountLive()) runCatching { drafts.save(bound.owner, id, DraftKind.WikiComment, Draft(text = text)) } }

    suspend fun resolve(threadId: String, resolved: Boolean): Boolean {
        Ids.require(threadId)
        if (!bound.live()) return false
        return try {
            val thread = api.post<WikiThread>("v1/wiki/threads/$threadId/resolve", kotlinx.serialization.json.buildJsonObject { put("resolved", kotlinx.serialization.json.JsonPrimitive(resolved)) }, bound.scope)
            if (bound.live()) mutable.update { s -> s.copy(threads = s.threads.map { if (it.id == thread.id) thread else it }) }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) { if (e.isGoneOnWrite) loadComments() else mutable.update { it.copy(commentsError = e.userMessage) } }
            false
        }
    }

    /** Deletes a comment of the person's own (an admin's too); a `404` is already gone. The list is read again after. */
    suspend fun deleteComment(commentId: String): Boolean {
        Ids.require(commentId)
        if (!bound.live()) return false
        return try {
            api.send(ApiRequest("DELETE", "v1/wiki/comments/$commentId", workspace = bound.scope), de.swovo.opendesk.core.model.EmptyBody.serializer())
            if (bound.live()) loadComments()
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e.isGoneOnWrite) { if (bound.live()) loadComments(); true } else { if (bound.live()) mutable.update { it.copy(commentsError = e.userMessage) }; false }
        }
    }

    /** Follows or unfollows the page; shown at once, put back if refused (and only while unchanged). */
    suspend fun follow(on: Boolean): Boolean {
        if (!bound.live()) return false
        val before = mutable.value.following
        mutable.update { it.copy(following = on) }
        return try {
            val answer = api.send(ApiRequest("PUT", "v1/wiki/pages/$id/follow", body = kotlinx.serialization.json.buildJsonObject { put("following", kotlinx.serialization.json.JsonPrimitive(on)) }.toString(), workspace = bound.scope), de.swovo.opendesk.core.model.WikiFollowing.serializer())
            if (bound.live()) mutable.update { it.copy(following = answer.following) }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) mutable.update { s -> if (s.following == on) s.copy(following = before, commentsError = e.userMessage) else s }
            false
        }
    }

    /** Verifies the page as the person (for [days] days, or until someone changes it), or takes the verification away. It keeps the version, so what is typed is left alone. */
    suspend fun verify(on: Boolean, days: Int? = null): Boolean {
        if (!bound.live()) return false
        return try {
            val body = kotlinx.serialization.json.buildJsonObject { put("verified", kotlinx.serialization.json.JsonPrimitive(on)); if (on && days != null) put("verified_days", kotlinx.serialization.json.JsonPrimitive(days)) }
            val page = api.send(ApiRequest("PATCH", "v1/wiki/pages/$id", body = body.toString(), workspace = bound.scope), WikiPage.serializer())
            if (bound.live()) { saver?.rebase(page); mutable.update { it.copy(page = it.page?.copy(verification = page.verification)) }; wiki.upsert(page.node) }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) { if (e.isGoneOnWrite) markGone() else mutable.update { it.copy(error = e.userMessage) } }
            false
        }
    }

    /** The versions of the page, newest first (without bodies); read each time, never kept. */
    suspend fun revisions(): List<de.swovo.opendesk.core.model.WikiRevision>? =
        try { api.send(ApiRequest("GET", "v1/wiki/pages/$id/revisions", workspace = bound.scope), de.swovo.opendesk.core.model.PageSerializer(de.swovo.opendesk.core.model.WikiRevision.serializer())).data.filter { Ids.ok(it.id) } } catch (c: CancellationException) { throw c } catch (_: Exception) { null }

    /** Puts a version's title, icon and body back as a new version. */
    suspend fun restoreRevision(revisionId: String, key: String): Boolean {
        Ids.require(revisionId)
        if (!bound.live()) return false
        return try {
            val page = api.post<WikiPage>("v1/wiki/pages/$id/revisions/$revisionId/restore", null, bound.scope, idempotencyKey = key)
            if (bound.live()) { saver?.rebase(page); mutable.update { it.copy(page = page, error = null) }; wiki.upsert(page.node) }
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) mutable.update { it.copy(error = e.userMessage) }
            false
        }
    }

    /** A draft article from this page (blocks become their article equivalents); the article and how many blocks were left out, or null. */
    suspend fun toArticle(key: String): de.swovo.opendesk.core.model.KbFromWiki? {
        if (!bound.live()) return null
        return try {
            guarded(bound, api.post<de.swovo.opendesk.core.model.KbFromWiki>("v1/kb/articles/from-wiki", kotlinx.serialization.json.buildJsonObject { put("page_id", kotlinx.serialization.json.JsonPrimitive(id)) }, bound.scope, idempotencyKey = key))
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) mutable.update { it.copy(error = e.userMessage) }
            null
        }
    }

    fun handle(update: RealtimeUpdate) {
        if (mutable.value.gone) {
            // A page that is open in its gone state and is restored comes back (a closed one is read again when it is reopened).
            if (update is RealtimeUpdate.Event && update.envelope.type == "wiki_page.restored" && restores(update.envelope)) { mutable.value = WikiPageState(); load(); loadComments() }
            return
        }
        when (update) {
            RealtimeUpdate.Resync -> { load(); loadComments() }
            is RealtimeUpdate.Event -> {
                val env = update.envelope
                val data = env.data as? kotlinx.serialization.json.JsonObject
                when (env.type) {
                    // Bodies are left out of the event: the page is read again (the saver keeps what is typed).
                    "wiki_page.updated" -> if (env.member("wiki_page", de.swovo.opendesk.core.model.WikiNode.serializer())?.id == id) load()
                    "wiki_comment.changed" -> if (data?.str("page_id") == id) loadComments()
                }
            }
        }
    }

    private fun restores(env: de.swovo.opendesk.core.model.Envelope): Boolean {
        val obj = env.data as? kotlinx.serialization.json.JsonObject ?: return false
        val ids = buildList { obj.str("wiki_page_id")?.let(::add); ((obj["wiki_page"] as? kotlinx.serialization.json.JsonObject)?.str("id"))?.let(::add); (obj["wiki_page_ids"] as? kotlinx.serialization.json.JsonArray)?.forEach { it.stringOrNull()?.let(::add) } }
        return id in ids
    }

    suspend fun flushForLeave() { saver?.flushForLeave(); persistComment() }

    fun cancel() { loadJob?.cancel(); commentsJob?.cancel(); commentJob?.cancel(); saver?.cancel() }
}
