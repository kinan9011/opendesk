package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonConfig
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean

/** The models a workspace may choose. [unavailable]: the server has no AI provider (`404 ai_disabled`), which is not a failed read ([error]). */
data class ModelsState(val loaded: Boolean = false, val error: String? = null, val unavailable: Boolean = false, val items: List<Pair<String, String>> = emptyList())

/**
 * The agent's behaviour (`/v1/ai/config` `features`, `PATCH /v1/ai/settings`) and the models it may use (`GET /v1/ai/models`). The page's gates come from these reads: the config answer says
 * whether AI exists on the server ([SpecSingletonStore] `available`), a failed read is an error row, and a models list that could not be read is an error, never "the default model".
 */
class AgentConfigStore(private val api: ApiClient, private val bound: Bound, gate: Gate, private val scope: CoroutineScope) : SettingsStore {
    private val modelsState = MutableStateFlow(ModelsState())
    val models: StateFlow<ModelsState> = modelsState.asStateFlow()
    private val config: SpecSingletonConfig = AgentSpecs.behaviour { modelsState.value.items.map { it.first } }
    val behaviour = SpecSingletonStore(api, bound, gate, config)
    val page: SpecPage get() = config.page
    private val reloading = AtomicBoolean(false)

    fun canWrite(): Boolean = behaviour.canWrite()

    suspend fun load() { behaviour.load(); loadModels() }

    suspend fun loadModels() {
        try {
            val raw = api.get<JsonObject>("v1/ai/models", emptyMap(), bound.scope)
            val items = (raw["data"] as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                // An id reaches a request body: one the server would refuse (empty, over 200 characters, a control character) is never offered.
                if (id.isEmpty() || id.length > 200 || id.any { it.isISOControl() }) return@mapNotNull null
                id to ((o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: id)
            }
            if (bound.live()) modelsState.value = ModelsState(loaded = true, items = items)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (bound.live()) modelsState.value = if (AgentText.codeOf(error) == "ai_disabled") ModelsState(loaded = true, unavailable = true) else ModelsState(loaded = true, error = error.userMessage)
        }
    }

    suspend fun save(edited: Map<String, FieldValue>, generation: Int): String? = behaviour.change(edited, generation)

    override fun handle(update: RealtimeUpdate) {
        val relevant = update is RealtimeUpdate.Resync || (update is RealtimeUpdate.Event && update.envelope.type == "workspace.updated")
        if (!relevant || !reloading.compareAndSet(false, true)) return
        scope.launch { try { behaviour.load() } finally { reloading.set(false) } }
    }

    override fun stop() = behaviour.stop()
}
