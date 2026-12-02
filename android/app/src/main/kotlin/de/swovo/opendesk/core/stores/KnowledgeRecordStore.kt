package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.session.DeviceAccount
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** What differs between an article and a changelog entry: the route, the shape, the draft kind and what happens to the lists. */
class RecordSpec<T>(
    val path: String,
    val serializer: KSerializer<T>,
    val kind: DraftKind,
    val onSaved: (T) -> Unit,
    val onGone: (String) -> Unit,
)

data class RecordState<T>(
    val record: T? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** A `404` or `403`: deleted, or not the person's to see. Nothing of the record is kept. */
    val gone: Boolean = false,
    val saving: Boolean = false,
    val saveError: String? = null,
)

/**
 * One open record (a knowledge base article or a changelog entry, or a new one: [id] is [NEW]) and its writes. Bound to the account and workspace
 * it was opened under: a save, a delete and the sealed form draft all check [Bound.live] first and again before applying an answer. A save claims
 * an atomic flag, so a double tap sends once; its `Idempotency-Key` is one per attempt, reused only by a retry of the same body and renewed when
 * the body changes. The form's unsent text is kept only in the sealed [DraftStore] (and never written back after a successful save); the store
 * lives in the hub, so leaving the screen cancels nothing.
 */
class KnowledgeRecordStore<T>(
    val id: String,
    private val spec: RecordSpec<T>,
    private val api: ApiClient,
    private val bound: Bound,
    private val drafts: DraftStore,
    private val scope: CoroutineScope,
    private val draftDelayMs: Long = 800,
    private val newKey: () -> String = { UUID.randomUUID().toString() },
) {
    private val mutable = MutableStateFlow(RecordState<T>(loading = id != NEW))
    val state: StateFlow<RecordState<T>> = mutable.asStateFlow()
    private val claimed = AtomicBoolean(false)
    @Volatile private var lastBody: JsonObject? = null
    @Volatile private var key: String? = null
    @Volatile private var pendingDraft: String? = null
    private var draftJob: Job? = null
    private var loadJob: Job? = null

    init { if (id != NEW) Ids.require(id) }

    /** The id the sealed draft is kept under: the record's own, or for a new one the workspace it is being written in (so it never shows in another). */
    private val draftId: String = draftId(id, bound.workspaceId)

    fun load() {
        if (id == NEW) return
        loadJob?.cancel()
        loadJob = scope.launch {
            mutable.update { it.copy(loading = true) }
            try {
                val record = api.send(ApiRequest("GET", "${spec.path}/$id", workspace = bound.scope), spec.serializer)
                if (!bound.live()) return@launch
                mutable.update { it.copy(record = record, loading = false, error = null, gone = false) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (!bound.live()) return@launch
                if (e.isGoneOnRead) gone() else mutable.update { it.copy(loading = false, error = e.userMessage) }
            }
        }
    }

    /** A `404` or `403`: forget the record, leave every list, keep nothing (the sealed draft too). */
    private fun gone() {
        // The list forgets the record first: whoever sees this record gone sees a list without it.
        spec.onGone(id)
        mutable.value = RecordState(gone = true)
        scope.launch { runCatching { drafts.clear(bound.owner, draftId, spec.kind) } }
        pendingDraft = null
    }

    /** The record changed elsewhere (an event): this copy is replaced. */
    fun apply(record: T) { if (!mutable.value.gone) mutable.update { it.copy(record = record) } }

    fun markGone() { if (!mutable.value.gone) gone() }

    /** Saves [body]; returns the saved record, or null when it failed, was refused as a second tap, or the account or workspace changed. */
    suspend fun save(body: JsonObject): T? {
        if (!claimed.compareAndSet(false, true)) return null
        // Snapshot before anything waits: the body and its key are this attempt's.
        val attempt = body
        if (attempt != lastBody) { key = newKey(); lastBody = attempt }
        val attemptKey = key
        draftJob?.cancel()
        mutable.update { it.copy(saving = true, saveError = null) }
        try {
            if (!bound.live()) return null
            val request = if (id == NEW) ApiRequest("POST", spec.path, body = attempt.toString(), workspace = bound.scope, idempotencyKey = attemptKey)
            else ApiRequest("PATCH", "${spec.path}/$id", body = attempt.toString(), workspace = bound.scope)
            val record = api.send(request, spec.serializer)
            if (!bound.live()) return null
            // What was sent is never written back: nothing pending, the sealed copy removed; a later edit is a new draft.
            pendingDraft = null; key = null; lastBody = null
            mutable.update { it.copy(record = record, saving = false, saveError = null) }
            runCatching { drafts.clear(bound.owner, draftId, spec.kind) }
            spec.onSaved(record)
            return record
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) {
                if (id != NEW && e.isGoneOnWrite) gone() else mutable.update { it.copy(saveError = e.userMessage) }
            }
            return null
        } finally {
            claimed.set(false)
            if (bound.live()) mutable.update { it.copy(saving = false) }
        }
    }

    /** Deletes the record; a `404` is already gone, which is the same outcome. */
    suspend fun delete(): Boolean {
        if (id == NEW || !bound.live()) return false
        return try {
            api.send(ApiRequest("DELETE", "${spec.path}/$id", workspace = bound.scope), de.swovo.opendesk.core.model.EmptyBody.serializer())
            if (bound.live()) gone()
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (e.isGoneOnWrite) { if (bound.live()) gone(); true } else { if (bound.live()) mutable.update { it.copy(saveError = e.userMessage) }; false }
        }
    }

    // Sealed form draft (the form as JSON; never plain storage)

    /** The form changed: sealed after a pause, under the account the form was opened in. */
    fun typed(formJson: String) {
        pendingDraft = formJson
        draftJob?.cancel()
        draftJob = scope.launch { delay(draftDelayMs); persist() }
    }

    private suspend fun persist() {
        val text = pendingDraft ?: return
        if (claimed.get() || !bound.accountLive()) return
        runCatching { drafts.save(bound.owner, draftId, spec.kind, Draft(text = text)) }
    }

    /** Saves what is pending now, under the captured account while it is still signed in (leaving a screen, a switch). */
    suspend fun flushForLeave() { draftJob?.cancel(); persist() }

    suspend fun restoreDraft(): String? = if (bound.live()) runCatching { drafts.load(bound.owner, draftId, spec.kind) }.getOrNull()?.text else null

    suspend fun discardDraft() { pendingDraft = null; draftJob?.cancel(); runCatching { drafts.clear(bound.owner, draftId, spec.kind) } }

    fun cancel() { draftJob?.cancel(); loadJob?.cancel() }

    companion object {
        const val NEW = "new"

        /** The id a draft is sealed under: the record's own, or for a new one `n` and a digest of its workspace (a plain id, so it passes the id check). */
        fun draftId(id: String, workspaceId: String): String =
            if (id == NEW) "n" + java.security.MessageDigest.getInstance("SHA-256").digest(workspaceId.toByteArray()).take(8).joinToString("") { "%02x".format(it) } else id
    }
}
