package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * The workspace's bots (`/v1/bots`): the list and its form are the engine's ([list]); a copy, a new default and a delete are calls of their own. A copy is one attempt per bot (its key is
 * kept while the same bot is copied and replayed after a lost answer, never a second copy), a delete maps the server's refusals to fixed lines (the server's detail names what answers as the
 * bot), and a refusal for lack of the role takes the controls away.
 */
class BotsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, scope: CoroutineScope) : SettingsStore {
    val list = SpecListStore(api, bound, gate, scope, AgentSpecs.bots)
    private val sender = Sender(bound)
    private val copyKey = AttemptKey()

    fun canWrite(): Boolean = list.canWrite()

    override fun handle(update: RealtimeUpdate) = list.handle(update)
    override fun stop() = list.stop()

    /** Makes a copy placed right after the bot; the list is read again so what is shown is the server's order. */
    suspend fun duplicate(id: String): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val key = copyKey.forBody(id)
        val result = sender.attempt { api.post<JsonObject>("v1/bots/${Ids.require(id)}/duplicate", null, bound.scope, idempotencyKey = key) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return AgentText.line(failure, emptyMap())
        }
        copyKey.reset()
        list.load()
        return null
    }

    /** The bot answers wherever nothing else is assigned; the list is read again (the old default is no longer one). */
    suspend fun makeDefault(id: String): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val result = sender.attempt { api.post<JsonObject>("v1/bots/${Ids.require(id)}/default", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return AgentText.line(failure, emptyMap())
        }
        list.load()
        return null
    }

    /** Deletes a bot. The default and a bot that still answers somewhere are refused with a fixed line; a bot that is already gone is success. */
    suspend fun delete(id: String): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val result = sender.attempt { api.delete("v1/bots/${Ids.require(id)}", workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) {
            gate.refuseFrom(list.write, failure)
            return AgentText.line(failure, mapOf("bot_is_default" to AgentText.BOT_IS_DEFAULT, "bot_in_use" to AgentText.BOT_IN_USE))
        }
        list.forget(id)
        return null
    }
}
