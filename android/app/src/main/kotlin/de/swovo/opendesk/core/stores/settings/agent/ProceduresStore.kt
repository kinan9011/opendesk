package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The bots a procedure may be limited to: [error] means the list could not be read (no choice is offered, and it is not the same as "no bots"). */
data class BotChoices(val loaded: Boolean = false, val error: String? = null, val items: List<Pair<String, String>> = emptyList())

/**
 * The agent's procedures (`/v1/ai/procedures`): instructions for one kind of conversation. The list and the form are the engine's; the bots a procedure may be limited to are read from `/v1/bots`
 * for the form only. The texts live in the form's memory and in the list this store holds, nowhere else.
 */
class ProceduresStore(private val api: ApiClient, private val bound: Bound, gate: Gate, scope: CoroutineScope) : SettingsStore {
    private val botsState = MutableStateFlow(BotChoices())
    val bots: StateFlow<BotChoices> = botsState.asStateFlow()
    val list = SpecListStore(api, bound, gate, scope, AgentSpecs.procedures { botsState.value.items.map { it.first } })
    val page get() = AgentSpecs.procedurePage { botsState.value.items.map { it.first } }

    fun canWrite(): Boolean = list.canWrite()

    suspend fun load() { list.load(); loadBots() }

    suspend fun loadBots() {
        try {
            val raw = api.get<JsonObject>("v1/bots", emptyMap(), bound.scope)
            val items = (raw["data"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(Ids::ok) ?: return@mapNotNull null
                id to ((o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: id)
            }
            if (bound.live()) botsState.value = BotChoices(loaded = true, items = items)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (bound.live()) botsState.value = BotChoices(loaded = true, error = error.userMessage)
        }
    }

    override fun handle(update: RealtimeUpdate) = list.handle(update)
    override fun stop() = list.stop()
}
