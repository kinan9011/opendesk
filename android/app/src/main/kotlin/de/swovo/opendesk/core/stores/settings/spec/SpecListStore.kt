package de.swovo.opendesk.core.stores.settings.spec

import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.settings.spec.SpecDiff
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.settings.spec.at
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.allPages
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.stores.settings.workspaceCheck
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where one kind of record lives and what it may carry. [itemPath] is built from a checked id only. */
class SpecListConfig(
    val listPath: String,
    val itemPath: (String) -> String,
    val page: SpecPage,
    val write: Capability,
    /** The realtime event prefix that means this list changed (`tag.`), or null. */
    val eventPrefix: String? = null,
    val listQuery: Map<String, String> = emptyMap(),
    /** Added to every create body (a custom field's entity, fixed by the tab the person is on). */
    val createExtra: JsonObject = JsonObject(emptyMap()),
    /** `POST` path and the body of a reorder from the ids in their new order, when the list can be reordered. */
    val reorderPath: String? = null,
    val reorderBody: (List<String>) -> JsonObject = { ids -> buildJsonObject { put("ids", JsonArray(ids.map { JsonPrimitive(it) })) } },
    /** The server pages this list (a cursor): it is read to its end, 100 at a time, at most 20 pages. A failed page is an error, never a short list. */
    val paged: Boolean = false,
    /** Words of the server's `422` for a reorder that went stale (an id is gone, or repeats): such a refusal reads the list again; any other `422` is shown as it is. */
    val staleWords: List<String> = listOf("of this workspace", "must not repeat"),
    /** Keys added to an update's body from what it changes (a mailbox's `verify: true` with a server setting or a password). Never added to a body that is empty. */
    val patchExtras: (JsonObject) -> JsonObject = { JsonObject(emptyMap()) },
    /** Keys added to an update's body from the record as it is and what changes (a tool server's `auth.kind`, which the server needs beside any change of its sign-in). Never added to a body that is empty. */
    val patchFrom: (record: JsonObject, body: JsonObject) -> JsonObject = { _, _ -> JsonObject(emptyMap()) },
    /** An update of this body goes through the sign-in check ([StepUp]): the API's own answers decide whether it asks. */
    val signsIn: (JsonObject) -> Boolean = { false },
    /** Applied to every record before the list keeps it (a phone connection's webhook address is cut out: it is shown on the secure overlay only). */
    val sanitize: (JsonObject) -> JsonObject = { it },
    /** The page's own line for a refusal whose code it knows (null: the app's wording for the failure). */
    val refusal: (Throwable) -> String? = { null },
)

/** The record that is open in a form: its id (null for a new one), a generation (a late answer for an earlier one never seeds this one), and the record as it was when it was opened. */
data class OpenRecord(val id: String?, val generation: Int, val seed: JsonObject)

data class SpecListState(val items: List<JsonObject> = emptyList(), val loaded: Boolean = false, val error: String? = null, val open: OpenRecord? = null)

/**
 * One kind of settings record (labels, custom fields, SLA policies): the list, the form of one record, and the writes. The form's values are typed
 * ([FieldValue]) and what is sent is only what changed ([SpecDiff]); the server decides, and a `403 forbidden` removes the controls.
 * A record that is gone (`404`) leaves the list and closes its form; an all-or-nothing call the server refuses (a reorder) reads the list again.
 */
class SpecListStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val gate: Gate,
    private val scope: CoroutineScope,
    private val config: SpecListConfig,
    private val stepUp: de.swovo.opendesk.core.settings.StepUp? = null,
    /** Told the id of a record the server has just accepted a change of (a mailbox's connection test is about the settings from before). */
    private val onSaved: (String) -> Unit = {},
) : SettingsStore {
    private val mutable = MutableStateFlow(SpecListState())
    val state: StateFlow<SpecListState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    @Volatile private var generation = 0
    @Volatile private var openGeneration = 0
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var again = false

    val write: Capability get() = config.write
    fun canWrite(): Boolean = gate.offers(config.write)

    suspend fun load() {
        val gen = ++generation
        try {
            val rows: List<JsonObject> = if (config.paged) api.allPages(config.listPath, bound.scope) else api.get<Page<JsonObject>>(config.listPath, config.listQuery, bound.scope).data
            val items = rows.map(config.sanitize).filter { (it["id"] as? JsonPrimitive)?.content?.let(Ids::ok) == true }
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(items = items, loaded = true, error = null, open = mutable.value.open?.takeIf { o -> o.id == null || items.any { it.idOrNull() == o.id } })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    override fun handle(update: RealtimeUpdate) {
        val prefix = config.eventPrefix ?: return
        val relevant = update is RealtimeUpdate.Resync || (update is RealtimeUpdate.Event && update.envelope.type.startsWith(prefix))
        if (!relevant) return
        if (!running.compareAndSet(false, true)) { again = true; return }
        scope.launch { try { do { again = false; load() } while (again) } finally { running.set(false) } }
    }

    private fun JsonObject.idOrNull(): String? = (this["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun current(id: String): JsonObject? = mutable.value.items.firstOrNull { it.idOrNull() == id }

    /** Opens a record for a form, seeded from the record as it is now; null opens a new one. False when there is no such record. */
    fun open(id: String?): Boolean {
        if (id != null && !Ids.ok(id)) return false
        val seed = if (id == null) JsonObject(emptyMap()) else current(id) ?: return false
        mutable.value = mutable.value.copy(open = OpenRecord(id, ++openGeneration, seed))
        return true
    }

    fun close() { mutable.value = mutable.value.copy(open = null) }

    /** Saves the open record: a create for a new one, otherwise only what changed. Null when it worked (or nothing changed). */
    suspend fun save(edited: Map<String, FieldValue>): String? {
        val open = mutable.value.open ?: return SettingsText.GONE
        return if (open.id == null) create(open, edited) else change(open.id, edited, open)
    }

    private suspend fun create(open: OpenRecord, edited: Map<String, FieldValue>): String? {
        if (!canWrite()) return RefusalText.Write
        val diff = SpecDiff.create(config.page, edited)
        diff.problems.firstOrNull()?.let { return it }
        val body = JsonObject(config.createExtra + diff.body)
        val result = sender.attempt { api.post<JsonObject>(config.listPath, body, bound.scope, idempotencyKey = createKey.forBody(body.toString())) }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(config.write, failure); return config.refusal(failure) ?: failure.userMessage }
        createKey.reset()
        val saved = result.getOrNull()
        if (saved != null && bound.live() && saved.idOrNull()?.let(Ids::ok) == true) {
            mutable.value = mutable.value.copy(items = mutable.value.items + saved, open = mutable.value.open?.takeIf { it.generation != open.generation })
        }
        return null
    }

    /** Changes one record without a form (a switch, archiving): [edited] holds only the keys to change. */
    suspend fun change(id: String, edited: Map<String, FieldValue>, open: OpenRecord? = null): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        // A snapshot taken now, before anything waits: the form may be reset or closed while the request is out (lesson 2).
        val seed = open?.seed ?: current(id) ?: return SettingsText.GONE
        val base = current(id) ?: seed
        val diff = SpecDiff.patch(config.page, base, edited)
        diff.problems.firstOrNull()?.let { return it }
        if (diff.body.isEmpty()) { if (open != null) closeIf(open); return null }
        val wholeKeys = diff.keys.filter { key -> config.page.edit.firstOrNull { it.key == key }?.whole == true }
        val path = config.itemPath(Ids.require(id))
        val sent = JsonObject(diff.body + config.patchExtras(diff.body) + config.patchFrom(base, diff.body))
        val call: suspend () -> JsonObject = {
            if (wholeKeys.isNotEmpty()) {
                // The server replaces the whole list: if somebody changed it since this form was seeded, it is not overwritten.
                val fresh: JsonObject = api.get(path, emptyMap(), bound.scope)
                if (wholeKeys.any { fresh.at(it) != seed.at(it) }) throw Changed(fresh)
            }
            api.patch(path, sent, bound.scope)
        }
        val result = sender.attempt { if (stepUp != null && config.signsIn(diff.body)) stepUp.await(bound.workspaceCheck) { call() } else call() }
        val failure = result.exceptionOrNull()
        if (failure is Changed) { adopt(failure.fresh); reseed(id, failure.fresh, open); return SettingsText.CHANGED }
        if (failure != null) return failed(id, failure, open)
        result.getOrNull()?.let { saved -> adopt(saved) }
        onSaved(id)
        if (open != null) closeIf(open)
        return null
    }

    private class Changed(val fresh: JsonObject) : Exception()

    private fun adopt(saved: JsonObject) {
        val id = saved.idOrNull()?.takeIf(Ids::ok) ?: return
        if (!bound.live()) return
        mutable.value = mutable.value.copy(items = mutable.value.items.map { if (it.idOrNull() == id) config.sanitize(saved) else it })
    }

    private fun reseed(id: String, fresh: JsonObject, open: OpenRecord?) {
        if (open == null || !bound.live()) return
        val now = mutable.value.open
        if (now != null && now.generation == open.generation) mutable.value = mutable.value.copy(open = OpenRecord(id, ++openGeneration, fresh))
    }

    private fun closeIf(open: OpenRecord) {
        val now = mutable.value.open
        if (now != null && now.generation == open.generation) mutable.value = mutable.value.copy(open = null)
    }

    suspend fun delete(id: String): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val result = sender.attempt { api.delete(config.itemPath(Ids.require(id)), workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(config.write, failure); return config.refusal(failure) ?: failure.userMessage }
        remove(id)
        return null
    }

    /**
     * Moves a record up or down one place among the records of [within] (the ones the person sees in its run: the same group, not hidden) and waits for the server; the
     * list is then read again, so what is shown is what the server holds. The record changes places with its neighbour in that run, never with one the person cannot see.
     */
    suspend fun move(id: String, by: Int, within: (JsonObject) -> Boolean = { true }): String? {
        val path = config.reorderPath ?: return null
        if (!canWrite()) return RefusalText.Write
        val ids = mutable.value.items.mapNotNull { it.idOrNull() }
        val run = mutable.value.items.filter(within).mapNotNull { it.idOrNull() }
        val from = run.indexOf(id)
        val to = from + by
        if (from < 0 || to !in run.indices) return null
        val other = run[to]
        // The ids go back in the order the server lists them, the two exchanging places: positions are the index in this list.
        val order = ids.map { when (it) { id -> other; other -> id; else -> it } }
        val body = config.reorderBody(order)
        val result = sender.attempt { api.post<JsonObject>(path, body, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            // An all-or-nothing call the server refused (a record is gone, the list changed): read it again, never drop ids.
            if (failure.statusOrZero == 404 || isStaleOrder(failure)) { load(); return SettingsText.REORDER_STALE }
            gate.refuseFrom(config.write, failure)
            return failure.userMessage
        }
        load()
        return null
    }

    /** The server's `422` for ids that are not all this workspace's (a record is gone) or that repeat; any other `422` is something else and is shown as it is. */
    private fun isStaleOrder(failure: Throwable): Boolean {
        val problem = ((failure as? de.swovo.opendesk.core.settings.StepUp.FailedException)?.error ?: failure) as? de.swovo.opendesk.core.net.ApiError.Problem ?: return false
        return problem.status == 422 && config.staleWords.any { problem.detail?.contains(it) == true }
    }

    private fun failed(id: String, failure: Throwable, open: OpenRecord?): String {
        if (failure.statusOrZero == 404) { remove(id); return SettingsText.GONE }
        gate.refuseFrom(config.write, failure)
        return config.refusal(failure) ?: failure.userMessage
    }

    /** A record that is gone, or that a caller removed itself, leaves the list and closes its form (lesson 5). */
    fun forget(id: String) = remove(id)

    /** A record the server just made joins the list (once: a record with this id is replaced). */
    fun addRecord(saved: JsonObject) {
        val id = saved.idOrNull()?.takeIf(Ids::ok) ?: return
        if (!bound.live()) return
        mutable.value = mutable.value.copy(items = mutable.value.items.filter { it.idOrNull() != id } + config.sanitize(saved))
    }

    /** The server's answer for one record replaces what the list holds of it. */
    fun adoptRecord(saved: JsonObject) = adopt(saved)

    private fun remove(id: String) {
        if (!bound.live()) return
        val now = mutable.value
        mutable.value = now.copy(items = now.items.filter { it.idOrNull() != id }, open = now.open?.takeIf { it.id != id })
    }

    override fun stop() { generation++ }
}
