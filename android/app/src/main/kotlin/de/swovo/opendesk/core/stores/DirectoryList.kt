package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement

data class DirectoryListState<T>(
    val items: List<T> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    val search: String = "",
    val sort: String = "",
    /** A label name the list is narrowed to. */
    val tag: String? = null,
    /** A company the list is narrowed to (contacts only). */
    val companyId: String? = null,
) {
    val isFiltered: Boolean get() = search.isNotEmpty() || tag != null || companyId != null
}

/**
 * A paged, searchable list of contacts or of companies (iOS `ContactsStore`, `CompaniesStore`): search debounced, filters and sort
 * reload it, a stale answer (an older filter, a restart) is dropped by a generation, pages are de-duplicated, and `contact.*` or
 * `company.*` events patch a row in place or remove it. In memory only; [stop] forgets every row.
 */
class DirectoryListStore<T>(
    private val scope: CoroutineScope,
    private val path: String,
    private val serializer: KSerializer<T>,
    private val idOf: (T) -> String,
    private val entity: String,
    defaultSort: String,
    private val searchDebounceMs: Long = 280,
    private val eventDebounceMs: Long = 400,
) {
    private val defaultSort = defaultSort
    private val mutable = MutableStateFlow(DirectoryListState<T>(sort = defaultSort))
    val state: StateFlow<DirectoryListState<T>> = mutable.asStateFlow()
    private var api: ApiClient? = null
    @Volatile private var generation = 0
    private var reloadJob: Job? = null
    private var searchJob: Job? = null
    private var eventJob: Job? = null

    fun start(api: ApiClient) {
        stop()
        this.api = api
        reload()
    }

    fun stop() {
        generation++
        reloadJob?.cancel(); searchJob?.cancel(); eventJob?.cancel()
        api = null
        mutable.value = DirectoryListState(sort = defaultSort)
    }

    fun setSearch(text: String) {
        val trimmed = text.trim()
        if (trimmed == mutable.value.search) return
        mutable.update { it.copy(search = trimmed) }
        searchJob?.cancel()
        searchJob = scope.launch { delay(searchDebounceMs); reload() }
    }

    fun setSort(sort: String) { if (sort != mutable.value.sort) { mutable.update { it.copy(sort = sort) }; reload() } }
    fun setTag(tag: String?) { if (tag != mutable.value.tag) { mutable.update { it.copy(tag = tag) }; reload() } }
    fun setCompany(id: String?) { if (id != mutable.value.companyId) { mutable.update { it.copy(companyId = id?.takeIf(Ids::ok)) }; reload() } }

    private fun query(limit: Int = 50): Map<String, String> = buildMap {
        put("limit", limit.toString())
        val s = mutable.value
        if (s.search.isNotEmpty()) put("q", s.search)
        s.tag?.let { put("tag", it) }
        s.companyId?.let { put("company_id", it) }
        if (s.sort.isNotEmpty()) put("sort", s.sort)
    }

    fun reload() {
        reloadJob?.cancel()
        reloadJob = scope.launch { refresh() }
    }

    suspend fun refresh(limit: Int = 50) {
        val client = api ?: return
        val gen = ++generation
        mutable.update { it.copy(loading = true, loadingMore = false) }
        try {
            val page = client.get<Page<JsonElement>>(path, query(limit))
            if (gen != generation) return
            val items = page.data.mapNotNull { decode(it) }
            mutable.update { it.copy(items = items, nextCursor = page.nextCursor, error = null, loadedOnce = true, loading = false) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (gen == generation) mutable.update { it.copy(error = e.userMessage, loadedOnce = true, loading = false) }
        }
    }

    suspend fun loadMore() {
        val client = api ?: return
        val s = mutable.value
        val cursor = s.nextCursor ?: return
        if (s.loadingMore || s.loading) return
        val gen = generation
        mutable.update { it.copy(loadingMore = true) }
        try {
            val page = client.get<Page<JsonElement>>(path, query() + ("cursor" to cursor))
            if (gen != generation) return
            val more = page.data.mapNotNull { decode(it) }
            mutable.update { cur ->
                val known = cur.items.map(idOf).toSet()
                cur.copy(items = cur.items + more.filter { idOf(it) !in known }, nextCursor = page.nextCursor)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
        } finally {
            if (gen == generation) mutable.update { it.copy(loadingMore = false) }
        }
    }

    private fun decode(e: JsonElement): T? = try { ApiJson.decodeFromJsonElement(serializer, e) } catch (_: Exception) { null }

    /** A row gone (deleted, merged away, `404` on its detail): out of the list at once. */
    fun remove(id: String) { mutable.update { s -> s.copy(items = s.items.filter { idOf(it) != id }) } }

    /** A fresh copy of a row the list already shows. */
    fun replace(item: T) { mutable.update { s -> s.copy(items = s.items.map { if (idOf(it) == idOf(item)) item else it }) } }

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        when (update) {
            RealtimeUpdate.Resync -> scheduleReload()
            is RealtimeUpdate.Event -> {
                val type = update.envelope.type
                if (!type.startsWith("$entity.")) return
                val data = update.envelope.data
                when (type.removePrefix("$entity.")) {
                    "deleted" -> (data.getString("${entity}_id"))?.let { if (Ids.ok(it)) remove(it) }
                    "updated" -> {
                        val row = data.getObject(entity)?.let { decode(it) }
                        if (row != null && mutable.value.items.any { idOf(it) == idOf(row) }) replace(row)
                        scheduleReload()
                    }
                    else -> scheduleReload()
                }
            }
        }
    }

    // One round at a time and the latest event restarts it: a burst reloads once, the view is the first page as long as it was.
    private fun scheduleReload() {
        eventJob?.cancel()
        eventJob = scope.launch { delay(eventDebounceMs); refresh(limit = minOf(100, maxOf(50, mutable.value.items.size))) }
    }
}

private fun JsonElement.getString(key: String): String? = (this as? kotlinx.serialization.json.JsonObject)?.get(key)?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content }
private fun JsonElement.getObject(key: String): JsonElement? = (this as? kotlinx.serialization.json.JsonObject)?.get(key)?.takeIf { it is kotlinx.serialization.json.JsonObject }

typealias ContactsStore = DirectoryListStore<Contact>
typealias CompaniesStore = DirectoryListStore<Company>

fun contactsStore(scope: CoroutineScope) = DirectoryListStore(scope, "v1/contacts", Contact.serializer(), { it.id }, "contact", "-created")
fun companiesStore(scope: CoroutineScope) = DirectoryListStore(scope, "v1/companies", Company.serializer(), { it.id }, "company", "name")
