package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TicketCountsState(val counts: TicketCounts? = null, val error: String? = null, val loadedOnce: Boolean = false)

/**
 * The inbox's numbers (`GET /v1/tickets/counts`): folders, views, teams and inboxes. They are
 * read again when a ticket event or a resync says they may have changed, never on a timer.
 */
class TicketCountsStore(private val scope: CoroutineScope, private val debounceMs: Long = 400) {
    private val mutable = MutableStateFlow(TicketCountsState())
    val state: StateFlow<TicketCountsState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var reload: Job? = null

    fun start(api: ApiClient) {
        this.api = api
        mutable.value = TicketCountsState()
        scope.launch { load() }
    }

    fun stop() {
        reload?.cancel()
        api = null
        mutable.value = TicketCountsState()
    }

    suspend fun load() {
        val client = api ?: return
        try {
            val counts: TicketCounts = client.get("v1/tickets/counts")
            if (api === client) mutable.update { it.copy(counts = counts, error = null, loadedOnce = true) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (api === client) mutable.update { it.copy(error = error.userMessage, loadedOnce = true) }
        }
    }

    /** Events that can change a number: tickets and their messages. Anything else leaves the counts alone. */
    fun handle(update: RealtimeUpdate) {
        val relevant = when (update) {
            RealtimeUpdate.Resync -> true
            is RealtimeUpdate.Event -> update.envelope.type.startsWith("ticket.") || update.envelope.type.startsWith("view.") || update.envelope.type == "team.updated"
        }
        if (!relevant || api == null) return
        reload?.cancel()
        reload = scope.launch {
            delay(debounceMs)
            load()
        }
    }
}
