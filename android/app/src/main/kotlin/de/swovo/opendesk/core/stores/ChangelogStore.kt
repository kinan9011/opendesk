package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.ChangelogCategory
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.ChangelogFilter
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiClient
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

data class ChangelogState(
    /** Every entry (up to 500), newest first. */
    val entries: List<ChangelogEntry> = emptyList(),
    val categories: List<ChangelogCategory> = emptyList(),
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    /** The server's best matches while searching; null when not searching. */
    val matches: List<ChangelogEntry>? = null,
    /** In memory only: it often names a customer. */
    val search: String = "",
    val filter: ChangelogFilter = ChangelogFilter.All,
    val category: String? = null,
) {
    private fun inCategory(e: ChangelogEntry) = category == null || e.categories.any { it.equals(category, ignoreCase = true) }

    /** What the list shows: the search's matches or every entry, with the status and category filters applied. */
    fun list(nowMs: Long): List<ChangelogEntry> = (matches ?: entries).filter { inCategory(it) && filter.matches(it, nowMs) }
    fun count(filter: ChangelogFilter, nowMs: Long): Int = entries.count { inCategory(it) && filter.matches(it, nowMs) }
}

/**
 * The changelog of the open workspace: every entry (cursor pages of 100, at most five), the categories in use, filtered here by status and
 * category and searched by the server. In memory only; a stale answer is dropped by a generation; a refresh replaces the list; a `404` on an entry
 * removes it; events ask for a reload of each kind without dropping one.
 */
class ChangelogStore(private val scope: CoroutineScope, private val searchDebounceMs: Long = 250, private val eventDebounceMs: Long = 400) {
    private val mutable = MutableStateFlow(ChangelogState())
    val state: StateFlow<ChangelogState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var bound: Bound? = null
    @Volatile private var generation = 0
    private var reloadJob: Job? = null
    private var searchJob: Job? = null
    private var eventJob: Job? = null
    @Volatile private var running = false
    private val dirty = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun start(api: ApiClient, bound: Bound) { stop(); this.api = api; this.bound = bound; reload() }

    fun stop() {
        generation++
        reloadJob?.cancel(); searchJob?.cancel(); eventJob?.cancel(); dirty.clear(); running = false
        api = null; bound = null
        mutable.value = ChangelogState()
    }

    fun setFilter(filter: ChangelogFilter) { mutable.update { it.copy(filter = filter) } }
    fun setCategory(name: String?) { mutable.update { it.copy(category = name) } }

    fun setSearch(text: String) {
        val value = text.trim()
        if (value == mutable.value.search) return
        searchJob?.cancel()
        if (value.isEmpty()) { mutable.update { it.copy(search = "", matches = null) }; return }
        mutable.update { it.copy(search = value) }
        searchJob = scope.launch {
            delay(searchDebounceMs)
            val client = api ?: return@launch
            val b = bound ?: return@launch
            val gen = generation
            try {
                val found = client.get<Page<ChangelogEntry>>("v1/changelog/entries", mapOf("q" to value, "limit" to "50"), b.scope)
                if (gen == generation && mutable.value.search == value) mutable.update { it.copy(matches = found.data) }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (gen == generation && mutable.value.search == value) mutable.update { it.copy(matches = emptyList(), error = e.userMessage) }
            }
        }
    }

    fun reload() { reloadJob?.cancel(); reloadJob = scope.launch { refresh() } }

    suspend fun refresh() {
        val client = api ?: return
        val b = bound ?: return
        val gen = ++generation
        mutable.update { it.copy(loading = true) }
        try {
            val all = mutableListOf<ChangelogEntry>()
            var cursor: String? = null
            for (round in 0 until 5) {
                val query = buildMap { put("limit", "100"); cursor?.let { put("cursor", it) } }
                val page = client.get<Page<ChangelogEntry>>("v1/changelog/entries", query, b.scope)
                all += page.data
                cursor = page.nextCursor
                if (cursor == null) break
            }
            if (gen != generation) return
            val categories = try { client.get<Page<ChangelogCategory>>("v1/changelog/categories", emptyMap(), b.scope).data.filter { it.name.isNotEmpty() } } catch (c: CancellationException) { throw c } catch (_: Exception) { mutable.value.categories }
            if (gen != generation) return
            mutable.update { it.copy(entries = sortedEntries(all), categories = categories, loading = false, loadedOnce = true, error = null) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (gen == generation) mutable.update { it.copy(loading = false, loadedOnce = true, error = e.userMessage) }
        }
    }

    private fun sortedEntries(list: List<ChangelogEntry>) = list.sortedWith(compareByDescending<ChangelogEntry> { it.sortDate }.thenByDescending { it.id })

    fun entry(id: String?): ChangelogEntry? = id?.let { wanted -> mutable.value.entries.firstOrNull { it.id == wanted } ?: mutable.value.matches?.firstOrNull { it.id == wanted } }

    fun upsert(entry: ChangelogEntry) {
        mutable.update { s ->
            val entries = if (s.entries.any { it.id == entry.id }) s.entries.map { if (it.id == entry.id) entry else it } else s.entries + entry
            s.copy(entries = sortedEntries(entries), matches = s.matches?.map { if (it.id == entry.id) entry else it })
        }
        dirty += "categories"; schedule()
    }

    fun remove(id: String) {
        mutable.update { s -> s.copy(entries = s.entries.filter { it.id != id }, matches = s.matches?.filter { it.id != id }) }
        dirty += "categories"; schedule()
    }

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        when (update) {
            RealtimeUpdate.Resync -> { dirty += "all"; schedule() }
            is RealtimeUpdate.Event -> {
                val type = update.envelope.type
                if (!type.startsWith("changelog_entry.")) return
                when (type) {
                    "changelog_entry.deleted" -> update.envelope.string("changelog_entry_id")?.takeIf(Ids::ok)?.let { id ->
                        mutable.update { s -> s.copy(entries = s.entries.filter { it.id != id }, matches = s.matches?.filter { it.id != id }) }
                    }
                    else -> update.envelope.member("changelog_entry", ChangelogEntry.serializer())?.let { e ->
                        mutable.update { s ->
                            val entries = if (s.entries.any { it.id == e.id }) s.entries.map { if (it.id == e.id) e else it } else s.entries + e
                            s.copy(entries = sortedEntries(entries), matches = s.matches?.map { if (it.id == e.id) e else it })
                        }
                    }
                }
                dirty += "categories"; schedule()
            }
        }
    }

    private suspend fun reloadCategories() {
        val client = api ?: return
        val b = bound ?: return
        val gen = generation
        try {
            val list = client.get<Page<ChangelogCategory>>("v1/changelog/categories", emptyMap(), b.scope).data.filter { it.name.isNotEmpty() }
            if (gen == generation) mutable.update { it.copy(categories = list) }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
        }
    }

    private fun schedule() {
        if (running) return
        eventJob?.cancel()
        eventJob = scope.launch {
            delay(eventDebounceMs)
            running = true
            try {
                while (dirty.isNotEmpty()) {
                    val kinds = dirty.toSet(); dirty.removeAll(kinds)
                    if ("all" in kinds) refresh() else if ("categories" in kinds) reloadCategories()
                }
            } finally {
                running = false
                if (dirty.isNotEmpty() && api != null) schedule()
            }
        }
    }
}
