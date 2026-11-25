package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.SearchResults
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchState(val query: String = "", val hits: SearchResults? = null, val searching: Boolean = false, val error: String? = null)

/**
 * The words search (`GET /v1/search`): tickets and contacts. A query waits [debounceMs] for more typing, one under two characters
 * searches nothing, and an answer to an older query is dropped. What was searched for is kept in memory only (it often names a
 * customer), so there is no "recent searches" list on disk. Searching with Ollie is part of the AI work (W3).
 */
class SearchStore(private val scope: CoroutineScope, private val debounceMs: Long = 250) {
    private val mutable = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var job: Job? = null

    fun start(api: ApiClient) { this.api = api; mutable.value = SearchState() }

    fun stop() { job?.cancel(); api = null; mutable.value = SearchState() }

    fun setQuery(text: String) {
        if (text == mutable.value.query) return
        mutable.update { it.copy(query = text) }
        schedule(debounceMs)
    }

    fun retry() = schedule(0)

    private fun schedule(delayMs: Long) {
        job?.cancel()
        val text = mutable.value.query.trim()
        if (text.length < 2) { mutable.update { it.copy(hits = null, searching = false, error = null) }; return }
        mutable.update { it.copy(searching = true) }
        job = scope.launch {
            if (delayMs > 0) delay(delayMs)
            run(text)
        }
    }

    private suspend fun run(text: String) {
        val client = api ?: return
        try {
            val result: SearchResults = client.get("v1/search", mapOf("q" to text))
            if (text != mutable.value.query.trim()) return
            mutable.update { it.copy(hits = result, error = null, searching = false) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (text == mutable.value.query.trim()) mutable.update { it.copy(error = error.userMessage, searching = false) }
        }
    }
}
