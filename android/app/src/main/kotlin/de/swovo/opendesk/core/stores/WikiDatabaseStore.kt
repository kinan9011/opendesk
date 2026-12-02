package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.DbRow
import de.swovo.opendesk.core.model.DbRows
import de.swovo.opendesk.core.model.WikiNode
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

data class WikiDatabaseState(
    val rows: List<DbRow> = emptyList(),
    val templates: List<WikiNode> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    /** The database is a `404` or `403`: gone for this person, nothing of its rows is kept. */
    val gone: Boolean = false,
    val message: String? = null,
)

/**
 * The rows of one database (`GET /v1/wiki/databases/{id}/rows`, each a page with its values by property id) and the writes to them. Bound to the
 * account and workspace it opened under. A value is changed with a merge (`PATCH` with `props`; `null` takes a value away), shown at once and put
 * back for that property alone, and only while it is still the optimistic value.
 */
class WikiDatabaseStore(
    val id: String,
    private val api: ApiClient,
    private val bound: Bound,
    private val scope: CoroutineScope,
    private val eventDebounceMs: Long = 400,
) {
    private val mutable = MutableStateFlow(WikiDatabaseState())
    val state: StateFlow<WikiDatabaseState> = mutable.asStateFlow()
    private var loadJob: Job? = null
    private var eventJob: Job? = null
    @Volatile private var generation = 0

    init { Ids.require(id) }

    fun load() {
        loadJob?.cancel()
        val gen = ++generation
        loadJob = scope.launch {
            mutable.update { it.copy(loading = true) }
            try {
                val rows = api.send(ApiRequest("GET", "v1/wiki/databases/$id/rows", workspace = bound.scope), DbRows.serializer())
                if (!bound.live() || gen != generation) return@launch
                mutable.update { it.copy(rows = rows.data.filter { r -> Ids.ok(r.id) }, templates = rows.templates.filter { t -> Ids.ok(t.id) }, loading = false, error = null, gone = false) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (!bound.live() || gen != generation) return@launch
                if (e.isGoneOnRead) mutable.value = WikiDatabaseState(loading = false, gone = true) else mutable.update { it.copy(loading = false, error = e.userMessage) }
            }
        }
    }

    /** A new row (a page under the database) with its title and values; one key per attempt, supplied by the caller. */
    suspend fun createRow(title: String, props: JsonObject, key: String): Boolean {
        if (!bound.live()) return false
        return try {
            val body = buildJsonObject {
                put("parent_id", kotlinx.serialization.json.JsonPrimitive(id)); put("title", kotlinx.serialization.json.JsonPrimitive(de.swovo.opendesk.core.model.WikiText.fold(title))); put("props", props)
            }
            api.post<de.swovo.opendesk.core.model.WikiPage>("v1/wiki/pages", body, bound.scope, idempotencyKey = key)
            if (bound.live()) load()
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) mutable.update { it.copy(message = e.userMessage) }
            false
        }
    }

    /** Sets one property of a row (`null` clears it); shown at once, and put back for that property alone while it is still the optimistic value. */
    suspend fun setProperty(rowId: String, property: String, value: JsonElement?): Boolean {
        Ids.require(rowId)
        if (!bound.live() || !PROPERTY_ID.matches(property)) return false
        val before = mutable.value.rows.firstOrNull { it.id == rowId }?.props?.get(property)
        val optimistic = value ?: JsonNull
        mutable.update { s -> s.copy(rows = s.rows.map { if (it.id == rowId) it.copy(props = JsonObject(it.props + (property to optimistic))) else it }) }
        return try {
            api.send(ApiRequest("PATCH", "v1/wiki/pages/$rowId", body = buildJsonObject { put("props", buildJsonObject { put(property, optimistic) }) }.toString(), workspace = bound.scope), de.swovo.opendesk.core.model.WikiPage.serializer())
            true
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (bound.live()) {
                if (e.isGoneOnWrite) load()
                mutable.update { s ->
                    s.copy(
                        rows = s.rows.map { r ->
                            if (r.id == rowId && r.props[property] == optimistic) r.copy(props = JsonObject(if (before == null) r.props - property else r.props + (property to before))) else r
                        },
                        message = e.userMessage,
                    )
                }
            }
            false
        }
    }

    fun handle(update: RealtimeUpdate) {
        if (mutable.value.gone) return
        val relevant = when (update) {
            RealtimeUpdate.Resync -> true
            is RealtimeUpdate.Event -> update.envelope.type.startsWith("wiki_page.")
        }
        if (!relevant) return
        eventJob?.cancel()
        eventJob = scope.launch { delay(eventDebounceMs); load() }
    }

    fun clearMessage() { mutable.update { it.copy(message = null) } }
    fun cancel() { loadJob?.cancel(); eventJob?.cancel() }

    companion object { val PROPERTY_ID = Regex("^[a-z0-9_]{1,24}$") }
}
