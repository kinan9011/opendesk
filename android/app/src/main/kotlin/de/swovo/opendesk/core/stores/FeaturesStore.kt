package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AIConfig
import de.swovo.opendesk.core.model.CollabStatus
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whether the workspace has AI and Collab, as the API says (`GET /v1/ai/config`, `GET /v1/collab`). Nothing here knows a plan by name. */
data class Features(
    val ai: AIConfig = AIConfig.Off,
    /** Null until the first answer. */
    val collab: CollabStatus? = null,
    val loaded: Boolean = false,
) {
    val collabOn: Boolean get() = collab?.enabled == true
    val assistantOn: Boolean get() = ai.assistantOn
    val assistantName: String get() = ai.assistantName?.takeIf { it.isNotBlank() } ?: "Ollie"
}

class FeaturesStore(private val scope: CoroutineScope, private val debounceMs: Long = 600) {
    private val mutable = MutableStateFlow(Features())
    val state: StateFlow<Features> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var flush: Job? = null
    @Volatile private var generation = 0

    fun start(api: ApiClient) {
        this.api = api
        val gen = ++generation
        mutable.value = Features()
        scope.launch { load(api, gen); if (gen == generation) mutable.value = mutable.value.copy(loaded = true) }
    }

    fun stop() {
        generation++
        flush?.cancel()
        api = null
        mutable.value = Features()
    }

    /** `403 feature_disabled` on any Collab call: Collab is off now, whatever the last answer said. */
    fun collabRefused() { mutable.value = mutable.value.copy(collab = CollabStatus(enabled = false, reason = mutable.value.collab?.reason)) }

    fun handle(update: RealtimeUpdate) {
        val client = api ?: return
        val relevant = when (update) {
            RealtimeUpdate.Resync -> true
            is RealtimeUpdate.Event -> update.envelope.type.let { it.startsWith("ai.") || it == "collab.accounts" || it.startsWith("workspace.") || it.startsWith("plan.") }
        }
        if (!relevant) return
        flush?.cancel()
        val gen = generation
        flush = scope.launch { delay(debounceMs); load(client, gen) }
    }

    private suspend fun load(client: ApiClient, gen: Int) {
        val ai = try { client.get<AIConfig>("v1/ai/config") } catch (c: CancellationException) { throw c } catch (e: Exception) { if (e is ApiError.Problem && e.status == 404) AIConfig.Off else null }
        val collab = try { client.get<CollabStatus>("v1/collab") } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
        if (gen != generation || api !== client) return
        mutable.value = mutable.value.copy(ai = ai ?: mutable.value.ai, collab = collab ?: mutable.value.collab)
    }
}
