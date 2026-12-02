package de.swovo.opendesk.core.stores.settings.spec

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.settings.spec.SpecDiff
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject

/** [path] is where it is changed; [readPath] and [select] say where and how the same record is read when that is another route (the AI settings are read inside `/v1/ai/config`);
 *  [available] reads, from that same answer, whether the thing the record belongs to is on at all (AI's top-level `enabled`): the page is gated on what its own read said, never on another store's copy. */
class SpecSingletonConfig(
    val path: String, val page: SpecPage, val write: Capability, val readPath: String = path, val select: (JsonObject) -> JsonObject = { it },
    val available: (JsonObject) -> Boolean? = { null },
    /** The page's own line for a refusal whose code it knows (null: the app's wording for the failure). */
    val refusal: (Throwable) -> String? = { null },
)

/** The one record and its [generation]: it moves whenever the record is replaced by what the server holds, so a form seeded from an earlier one is known to be stale. */
data class SpecSingletonState(val record: JsonObject? = null, val generation: Int = 0, val loaded: Boolean = false, val error: String? = null, val available: Boolean? = null)

/** A setting that is one object (assignment, triage): read, and changed by a diff of only what the person touched. A list the server replaces whole is sent whole, after a fresh read. */
class SpecSingletonStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val config: SpecSingletonConfig) : SettingsStore {
    private val mutable = MutableStateFlow(SpecSingletonState())
    val state: StateFlow<SpecSingletonState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    @Volatile private var generation = 0

    val write: Capability get() = config.write
    fun canWrite(): Boolean = gate.offers(config.write)

    suspend fun load() {
        val gen = ++generation
        try {
            val raw = api.get<JsonObject>(config.readPath, emptyMap(), bound.scope)
            if (gen == generation && bound.live()) mutable.value = SpecSingletonState(config.select(raw), mutable.value.generation + 1, loaded = true, available = config.available(raw))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /** Saves what the form of [formGeneration] changed. A form seeded from an earlier record than the one held now is refused: look again and save once more. */
    suspend fun change(edited: Map<String, FieldValue>, formGeneration: Int): String? {
        if (!canWrite()) return RefusalText.Write
        val now = mutable.value
        val base = now.record ?: return SettingsText.GONE
        if (formGeneration != now.generation) return SettingsText.CHANGED
        val diff = SpecDiff.patch(config.page, base, edited)
        diff.problems.firstOrNull()?.let { return it }
        if (diff.body.isEmpty()) return null
        val wholeKeys = diff.body.keys.filter { key -> config.page.edit.firstOrNull { it.key == key }?.whole == true }
        val result = sender.attempt {
            if (wholeKeys.isNotEmpty()) {
                val raw = api.get<JsonObject>(config.readPath, emptyMap(), bound.scope)
                val fresh = config.select(raw)
                if (wholeKeys.any { fresh[it] != base[it] }) throw Changed(fresh, config.available(raw))
            }
            api.patch<JsonObject>(config.path, diff.body, bound.scope)
        }
        val failure = result.exceptionOrNull()
        if (failure is Changed) { replace(failure.fresh, failure.available); return SettingsText.CHANGED }
        if (failure != null) { gate.refuseFrom(config.write, failure); return config.refusal(failure) ?: failure.userMessage }
        result.getOrNull()?.let { replace(it) }
        return null
    }

    private class Changed(val fresh: JsonObject, val available: Boolean?) : Exception()

    /** [available] is what the server's own answer said, when this replacement came from a read of it; the answer to a PATCH says nothing of it, so the held value stays. */
    private fun replace(record: JsonObject, available: Boolean? = mutable.value.available) {
        if (bound.live()) mutable.value = mutable.value.copy(record = record, generation = mutable.value.generation + 1, available = available)
    }

    override fun stop() { generation++ }
}
