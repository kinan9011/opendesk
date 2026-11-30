package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.SavedReplyItem
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.Need
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.Draft
import de.swovo.opendesk.core.stores.DraftKind
import de.swovo.opendesk.core.stores.DraftStore
import de.swovo.opendesk.core.stores.isGoneOnWrite
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What a saved reply form holds (the body is plain text; the shortcut is the server's rule: lower case, no slash, 32 of `[A-Za-z0-9_-]`). */
data class ReplyDraft(val title: String = "", val shortcut: String = "", val body: String = "", val teamId: String? = null) {
    val cleanShortcut: String get() = shortcut.trim().lowercase().trimStart('/')
    val shortcutProblem: String?
        get() {
            val v = cleanShortcut
            if (v.isEmpty()) return null
            if (v.length > 32) return "Keep the shortcut to 32 characters."
            if (v.any { !(it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_') }) return "Use letters, numbers, dashes and underscores."
            return null
        }
    val valid: Boolean get() = title.isNotBlank() && body.isNotBlank() && shortcutProblem == null

    companion object {
        fun of(r: SavedReplyItem) = ReplyDraft(r.title, r.shortcut.orEmpty(), HtmlText.toPlain(r.bodyHtml), r.teamId)
    }
}

data class SavedRepliesState(val replies: List<SavedReplyItem> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/**
 * The workspace's saved replies as the settings list edits them. A save sends only what changed (an unchanged body the web wrote as rich text is
 * never re-sent), one key per attempt for a create, and the typed body is kept sealed under the account, the mode, the target and the workspace.
 */
class SavedRepliesStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val gate: Gate,
    private val drafts: DraftStore,
    private val scope: CoroutineScope,
    private val debounceMs: Long = 800,
) : SettingsStore {
    private val mutable = MutableStateFlow(SavedRepliesState())
    val state: StateFlow<SavedRepliesState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    val capability = Capability.op("saved_replies.write", Need.Agent)
    @Volatile private var generation = 0
    private var pendingText: Pair<String?, String>? = null
    private var saver: Job? = null
    @Volatile private var sent = false

    private fun sorted(list: List<SavedReplyItem>) = list.sortedBy { it.title.lowercase() }

    suspend fun load() {
        val gen = ++generation
        try {
            val all: List<SavedReplyItem> = api.allPages("v1/saved-replies", bound.scope)
            if (gen == generation && bound.live()) mutable.value = SavedRepliesState(sorted(all.filter { Ids.ok(it.id) }), loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /** `saved_reply.*` events replace the list (a resync too); a reply someone deleted leaves it at once. */
    override fun handle(update: RealtimeUpdate) {
        when (update) {
            RealtimeUpdate.Resync -> scope.launch { load() }
            is RealtimeUpdate.Event -> if (update.envelope.type.startsWith("saved_reply.")) scope.launch { load() }
        }
    }

    private fun draftId(target: String?) = SettingsDrafts.id("sr", if (target == null) "create" else "edit", target, bound.workspaceId)

    /** The body typed and not sent, for [target] (a reply id, or null for a new one), if there is one. */
    suspend fun savedText(target: String?): String? = drafts.load(bound.owner, draftId(target), DraftKind.Settings)?.text

    /** Keeps the typed body (after a pause) under this account, mode, target and workspace; nothing after a send. */
    fun keepText(target: String?, text: String) {
        if (sent) return
        pendingText = target to text
        saver?.cancel()
        saver = scope.launch { delay(debounceMs); persist() }
    }

    private suspend fun persist() {
        val (target, text) = pendingText ?: return
        pendingText = null
        if (sent || !bound.accountLive()) return
        drafts.save(bound.owner, draftId(target), DraftKind.Settings, Draft(text = text))
    }

    override suspend fun flushForLeave() { saver?.cancel(); persist() }

    private suspend fun clearDraft(target: String?) { pendingText = null; saver?.cancel(); drafts.clear(bound.owner, draftId(target), DraftKind.Settings) }

    /** Creates a reply, or saves [existing] with the draft's values (only the changed ones). */
    suspend fun save(draft: ReplyDraft, existing: SavedReplyItem?): String? {
        if (!gate.offers(capability)) return de.swovo.opendesk.core.settings.RefusalText.Write
        if (draft.title.isBlank()) return "Give the reply a title."
        if (draft.body.isBlank()) return "Write the reply."
        draft.shortcutProblem?.let { return it }
        val result = sender.attempt {
            sent = true
            val title = draft.title.trim()
            val saved: SavedReplyItem
            if (existing != null) {
                val before = ReplyDraft.of(existing)
                val body = jsonBody(
                    "title" to title.takeIf { it != existing.title }, "shortcut" to draft.cleanShortcut.takeIf { it != existing.shortcut.orEmpty() },
                    // The body goes only when its text changed: rich text the web wrote is never replaced by a flattened copy.
                    "body_html" to HtmlText.fromPlain(draft.body.trim()).takeIf { draft.body.trim() != before.body.trim() },
                    "team_id" to (draft.teamId ?: "").takeIf { it != (existing.teamId ?: "") },
                )
                if (body.isEmpty()) { sent = false; return@attempt }
                saved = api.patch("v1/saved-replies/${Ids.require(existing.id)}", body, bound.scope)
            } else {
                val body = jsonBody("title" to title, "shortcut" to draft.cleanShortcut, "body_html" to HtmlText.fromPlain(draft.body.trim()), "team_id" to draft.teamId)
                saved = api.post("v1/saved-replies", body, bound.scope, idempotencyKey = createKey.forBody(body.toString()))
                createKey.reset()
            }
            if (bound.live()) mutable.value = mutable.value.copy(replies = sorted(mutable.value.replies.filter { it.id != saved.id } + saved))
            clearDraft(existing?.id)
        }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            sent = false
            if (failure.statusOrZero == 404 && existing != null) { removeEverywhere(existing.id); return SettingsText.GONE }
            gate.refuseFrom(capability, failure)
            return failure.userMessage
        }
        sent = false
        return null
    }

    suspend fun delete(id: String): String? {
        if (!gate.offers(capability)) return de.swovo.opendesk.core.settings.RefusalText.Write
        val result = sender.attempt { api.delete("v1/saved-replies/${Ids.require(id)}", workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(capability, failure); return failure.userMessage }
        removeEverywhere(id)
        return null
    }

    /** A reply that is gone leaves the list, and its saver stops with its sealed draft cleared (lessons 5, 29). */
    private suspend fun removeEverywhere(id: String) {
        if (bound.live()) mutable.value = mutable.value.copy(replies = mutable.value.replies.filter { it.id != id })
        clearDraft(id)
    }

    override fun stop() { generation++; saver?.cancel() }
}
