package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject

/** Which integration is being synced, and for which run: an answer for an earlier run (or another row) never shows under this one (lesson 39). */
data class SyncState(val id: String? = null, val generation: Int = 0, val problem: String? = null)

/**
 * The workspace's connected products: list, name, on and off (the form engine), sync now, disconnect. Connecting and signing in again is the instance's own web page:
 * no address from an answer is ever opened from here (the provider's sign-in address is a third party's).
 */
class IntegrationsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val stepUp: StepUp, scope: CoroutineScope) : SettingsStore {
    val list = SpecListStore(api, bound, gate, scope, InboxSpecs.integrations)
    private val mutableSync = MutableStateFlow(SyncState())
    val sync: StateFlow<SyncState> = mutableSync.asStateFlow()
    private val sender = Sender(bound)
    @Volatile private var run = 0

    suspend fun load() = list.load()
    override fun handle(update: RealtimeUpdate) = list.handle(update)
    override fun stop() { list.stop(); run++ }

    /** Reads the product's tools again. The answer replaces that one row, and only if it is still the run on show. */
    suspend fun sync(id: String): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val mine = ++run
        mutableSync.value = SyncState(id, mine)
        val result = sender.attempt { api.post<JsonObject>("v1/integrations/${Ids.require(id)}/sync", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return finish(mine, SettingsText.GONE) }
            gate.refuseFrom(list.write, failure)
            return finish(mine, failure.userMessage)
        }
        if (mine == run) result.getOrNull()?.let { list.adoptRecord(it) }
        return finish(mine, null)
    }

    private fun finish(mine: Int, problem: String?): String? {
        if (mine == run) mutableSync.value = SyncState(null, mine, problem)
        return problem
    }

    /** Disconnects it, through the sign-in check when the server asks. A `404` is success. */
    suspend fun delete(id: String): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.delete("v1/integrations/${Ids.require(id)}", workspace = bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(list.write, failure); return failure.userMessage }
        list.forget(id)
        return null
    }
}
