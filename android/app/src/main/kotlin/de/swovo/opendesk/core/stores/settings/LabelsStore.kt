package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The workspace's labels and their groups: two lists on the one form engine, and merging a label into another (the one thing that is neither a form nor a reorder). */
class LabelsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, scope: CoroutineScope) : SettingsStore {
    val tags = SpecListStore(api, bound, gate, scope, InboxSpecs.tags)
    val groups = SpecListStore(api, bound, gate, scope, InboxSpecs.groups)
    private val sender = Sender(bound)
    private val mergeKey = AttemptKey()

    suspend fun load() { tags.load(); groups.load() }

    override fun handle(update: RealtimeUpdate) { tags.handle(update); groups.handle(update) }
    override fun stop() { tags.stop(); groups.stop() }

    /** Folds [sourceId] into [intoId]: its uses move over and it is gone. A retry of the same merge carries the same key. */
    suspend fun merge(sourceId: String, intoId: String): String? {
        if (!tags.canWrite()) return RefusalText.Write
        if (!Ids.ok(sourceId) || !Ids.ok(intoId)) return SettingsText.GONE
        val body = buildJsonObject { put("into", intoId) }
        val result = sender.attempt { api.post<JsonObject>("v1/tags/${Ids.require(sourceId)}/merge", body, bound.scope, idempotencyKey = mergeKey.forBody("$sourceId>$intoId")) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            gate.refuseFrom(tags.write, failure)
            // The label (or the one it goes into) is gone, or the server refused: the list is read again either way, nothing is dropped by guess.
            if (failure.statusOrZero == 404 || failure.statusOrZero == 422) tags.load()
            return if (failure.statusOrZero == 404) SettingsText.GONE else failure.userMessage
        }
        mergeKey.reset()
        tags.load()
        return null
    }
}
