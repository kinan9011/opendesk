package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiPagePatch
import de.swovo.opendesk.core.model.WikiText
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.support.KbMarkdown
import de.swovo.opendesk.core.support.WikiEmoji
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.concurrent.atomic.AtomicBoolean

enum class SaverStatus {
    /** Nothing left to send. */
    Saved,
    /** Typed, waiting for the pause. */
    Dirty,
    Saving,
    /** The last request failed; it is tried again. */
    Error,
    /** Someone else saved first (or the sealed draft was typed on an older version): the person chooses. */
    Conflict,
    /** The person may not edit the page (403). */
    Forbidden,
    /** The page is gone (404, or in the trash). */
    Deleted;

    val halted: Boolean get() = this == Conflict || this == Forbidden || this == Deleted
}

/** What the person sees of the page being edited. [body] is the markdown form, or null when the stored body cannot be edited here (it is never sent then). */
data class WikiDraft(val title: String, val icon: String, val body: String?)

data class SaverState(
    val status: SaverStatus = SaverStatus.Saved,
    val draft: WikiDraft,
    val version: Int,
    val page: WikiPage,
    /** The newer page after a conflict, to choose between. */
    val latest: WikiPage? = null,
)

@Serializable
private class DraftBlob(@SerialName("t") val title: String, @SerialName("i") val icon: String, @SerialName("b") val body: String?, @SerialName("v") val version: Int)

/**
 * Autosave for one wiki page (contracts/wiki.md "Editing together"): holds what was typed and sends it a moment after typing stops, one request
 * at a time, each with the version it edited. Only edits are sent, and the body only when its markdown text changed (opening the editor is never a
 * change). It is bound to the account and workspace it was opened under: before a request and again before an answer is applied it asks
 * [Bound.live], and every request carries that workspace's id. It runs in the container's scope, so leaving the screen cancels nothing. The typed
 * text is kept only in the sealed draft store, written before a send and removed after a successful save, never written back.
 */
class WikiSaver(
    page: WikiPage,
    private val api: ApiClient,
    private val bound: Bound,
    private val drafts: DraftStore,
    private val scope: CoroutineScope,
    private val delayMs: Long = 800,
    private val retryMs: Long = 4000,
    /** The page is a `404`: the owner drops it everywhere (tree, caches, the sealed draft). */
    private val onGone: () -> Unit = {},
) {
    val id: String = page.id
    private val baseBody: String? = KbMarkdown.toMarkdown(page.bodyHtml)
    private var base = WikiDraft(page.title, page.icon, baseBody)
    private val mutable = MutableStateFlow(SaverState(draft = base, version = page.version, page = page))
    val state: StateFlow<SaverState> = mutable.asStateFlow()
    private val claimed = AtomicBoolean(false)
    @Volatile private var force = false
    private var timer: Job? = null

    /** Whether the stored body can be edited here (it round-trips through the markdown form exactly). */
    val bodyEditable: Boolean get() = baseBody != null
    val pending: Boolean get() = force || mutable.value.draft != base
    val canEdit: Boolean get() = !mutable.value.page.locked && !mutable.value.page.inTrash && !mutable.value.status.let { it == SaverStatus.Forbidden || it == SaverStatus.Deleted }

    fun edit(title: String? = null, icon: String? = null, body: String? = null) {
        if (!canEdit) return
        val cur = mutable.value.draft
        val next = WikiDraft(
            title = title?.take(WikiText.MAX_TITLE) ?: cur.title,
            icon = icon?.takeIf { WikiEmoji.okOrEmpty(it) } ?: cur.icon,
            body = if (body != null && bodyEditable) body else cur.body,
        )
        if (next == cur) return
        mutable.update { s -> s.copy(draft = next, status = if (s.status.halted || s.status == SaverStatus.Saving) s.status else if (next != base || force) SaverStatus.Dirty else SaverStatus.Saved) }
        schedule(delayMs)
    }

    private fun schedule(wait: Long) {
        timer?.cancel()
        if (mutable.value.status.halted) return
        timer = scope.launch { delay(wait); persist(); send() }
    }

    private fun makePatch(s: SaverState): WikiPagePatch = WikiPagePatch(
        version = s.version,
        title = s.draft.title.takeIf { force || it != base.title },
        icon = s.draft.icon.takeIf { force || it != base.icon },
        bodyHtml = s.draft.body?.takeIf { bodyEditable && (force || it != base.body) }?.let(KbMarkdown::toHtml),
    )

    /** Sends what is pending now. A second caller while a request is out returns at once: the running one re-checks when it ends. */
    suspend fun flush() { timer?.cancel(); send() }

    private suspend fun send() {
        if (mutable.value.status.halted) return
        if (!claimed.compareAndSet(false, true)) return
        var again = false
        try {
            if (!bound.live()) return
            val s0 = mutable.value
            val patch = makePatch(s0)
            if (patch.isEmpty) { mutable.update { if (it.status == SaverStatus.Dirty || it.status == SaverStatus.Error) it.copy(status = SaverStatus.Saved) else it }; return }
            val sending = s0.draft
            mutable.update { it.copy(status = SaverStatus.Saving) }
            try {
                val saved = api.send(ApiRequest("PATCH", "v1/wiki/pages/$id", body = patch.json().toString(), workspace = bound.scope), WikiPage.serializer())
                if (!bound.live()) return
                base = WikiDraft(sending.title, sending.icon, sending.body)
                force = false
                mutable.update { it.copy(version = saved.version, page = saved, latest = null) }
                if (mutable.value.draft != base) { mutable.update { it.copy(status = SaverStatus.Dirty) }; again = true }
                else { mutable.update { it.copy(status = SaverStatus.Saved) }; runCatching { drafts.clear(bound.owner, id, DraftKind.WikiPage) } }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (!bound.live()) return
                val problem = e as? ApiError.Problem
                when {
                    problem?.status == 409 || problem?.code == "page_changed" -> conflict(sending)
                    problem?.status == 404 -> { halt(SaverStatus.Deleted); onGone() }
                    problem?.code == "page_in_trash" -> halt(SaverStatus.Deleted)
                    problem?.status == 403 -> halt(SaverStatus.Forbidden)
                    else -> { mutable.update { it.copy(status = SaverStatus.Error) }; schedule(retryMs) }
                }
            }
        } finally {
            claimed.set(false)
        }
        if (again) schedule(delayMs)
    }

    /** The page is gone: the status is set at once, so neither the debounce nor a leave flush seals anything again, and the sealed copy is removed. */
    fun haltGone() { timer?.cancel(); halt(SaverStatus.Deleted) }

    private fun halt(status: SaverStatus) {
        mutable.update { it.copy(status = status) }
        // The page is gone or closed to this person: its sealed draft is not kept (what was typed stays in memory for one "Copy my text").
        scope.launch { runCatching { drafts.clear(bound.owner, id, DraftKind.WikiPage) } }
    }

    /** A 409: read the page. If the server already holds what was sent (the answer to the earlier save was lost) it is our own save. */
    private suspend fun conflict(sent: WikiDraft) {
        val latest = try { api.send(ApiRequest("GET", "v1/wiki/pages/$id", workspace = bound.scope), WikiPage.serializer()) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
        if (!bound.live()) return
        if (latest == null) { mutable.update { it.copy(status = SaverStatus.Error) }; schedule(retryMs); return }
        val sameBody = !bodyEditable || sent.body == KbMarkdown.toMarkdown(latest.bodyHtml)
        if (WikiText.fold(latest.title) == WikiText.fold(sent.title) && latest.icon == sent.icon && sameBody) {
            base = WikiDraft(latest.title, latest.icon, KbMarkdown.toMarkdown(latest.bodyHtml)); force = false
            mutable.update { it.copy(version = latest.version, page = latest, latest = null, status = if (it.draft == base) SaverStatus.Saved else SaverStatus.Dirty) }
            if (mutable.value.status == SaverStatus.Dirty) schedule(delayMs)
        } else mutable.update { it.copy(status = SaverStatus.Conflict, latest = latest) }
    }

    /** After a conflict: keeps what was typed and saves it over the newer version. */
    fun overwrite() {
        val latest = mutable.value.latest ?: return
        force = true
        mutable.update { it.copy(version = latest.version, page = latest, latest = null, status = SaverStatus.Dirty) }
        scope.launch { flush() }
    }

    /** After a conflict: takes the newer page and drops what was typed. */
    fun useTheirs() {
        val latest = mutable.value.latest ?: return
        timer?.cancel()
        base = WikiDraft(latest.title, latest.icon, KbMarkdown.toMarkdown(latest.bodyHtml)); force = false
        mutable.value = SaverState(draft = base, version = latest.version, page = latest)
        scope.launch { runCatching { drafts.clear(bound.owner, id, DraftKind.WikiPage) } }
    }

    /** The page changed elsewhere (an event, a restored version): taken as it is while nothing is pending here; otherwise only its look, lock and verification are taken and what was typed is left alone. */
    fun rebase(page: WikiPage) {
        val s = mutable.value
        if (page.id != id) return
        if (!pending && s.status != SaverStatus.Saving && !s.status.halted && page.version > s.version) {
            timer?.cancel()
            base = WikiDraft(page.title, page.icon, KbMarkdown.toMarkdown(page.bodyHtml)); force = false
            mutable.value = SaverState(draft = base, version = page.version, page = page)
            return
        }
        mutable.update { it.copy(page = it.page.copy(locked = page.locked, verification = page.verification, cover = page.cover, coverY = page.coverY, fullWidth = page.fullWidth, smallText = page.smallText, font = page.font, aliases = page.aliases, tags = page.tags)) }
    }

    // The sealed draft

    private suspend fun persist() {
        if (!bound.accountLive() || claimed.get()) return
        val s = mutable.value
        if (s.status.halted) return
        if (!pending) { runCatching { drafts.clear(bound.owner, id, DraftKind.WikiPage) }; return }
        val blob = ApiJson.encodeToString(DraftBlob.serializer(), DraftBlob(s.draft.title, s.draft.icon, s.draft.body, s.version))
        runCatching { drafts.save(bound.owner, id, DraftKind.WikiPage, Draft(text = blob, subject = "")) }
    }

    /** Leaving the account or workspace: what is pending is sealed under the captured account while it is still signed in. */
    suspend fun flushForLeave() { timer?.cancel(); persist() }

    /** Puts back what was typed and not sent in an earlier session; on an older version it waits as a conflict instead of being sent. */
    suspend fun restoreDraft(): Boolean {
        if (!bound.live() || !canEdit) return false
        val raw = runCatching { drafts.load(bound.owner, id, DraftKind.WikiPage) }.getOrNull()?.text ?: return false
        val blob = runCatching { ApiJson.decodeFromString(DraftBlob.serializer(), raw) }.getOrNull() ?: return false
        val s = mutable.value
        val body = if (bodyEditable) blob.body else null
        val draft = WikiDraft(blob.title.take(WikiText.MAX_TITLE), if (WikiEmoji.okOrEmpty(blob.icon)) blob.icon else s.draft.icon, body ?: s.draft.body)
        if (draft == s.draft) { runCatching { drafts.clear(bound.owner, id, DraftKind.WikiPage) }; return false }
        if (blob.version != s.version) mutable.update { it.copy(draft = draft, status = SaverStatus.Conflict, latest = it.page) }
        else { mutable.update { it.copy(draft = draft, status = SaverStatus.Dirty) }; schedule(delayMs) }
        return true
    }

    /** What was typed, for the one "Copy my text" of a page that turned out gone; memory only. */
    fun typedText(): String? = mutable.value.draft.let { d -> if (pending) listOfNotNull(d.title.takeIf { it.isNotBlank() }, d.body).joinToString("\n\n") else null }

    fun cancel() { timer?.cancel() }
}
