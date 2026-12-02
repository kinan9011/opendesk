package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.CredentialForm
import de.swovo.opendesk.core.settings.CredentialSpec
import de.swovo.opendesk.core.settings.DisplayName
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.stores.settings.workspaceCheck
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A support channel provider (Slack, Discord, Telegram ...) as the server describes it; nothing about one is known here. [configures]: opendesk sets the webhook up itself (otherwise an admin pastes the address at the provider). */
data class SupportProvider(val key: String, val name: String, val fields: List<CredentialSpec>, val configures: Boolean)

data class SupportProviders(val items: List<SupportProvider> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/**
 * The workspace's support channel connections: the list, test and repair, rename, disconnect. **Renaming needs the credentials again**: the server validates the whole set with the provider on every
 * change (`PATCH` with a name alone is refused), so a rename is a form with the name and every credential the server did not generate or pick itself, typed into write-only boxes, blanked as they are sent
 * and sent through the sign-in check. Connecting a provider is the instance's own web page (it authorises there).
 */
class SupportChannelsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val stepUp: StepUp, scope: CoroutineScope) : SettingsStore {
    val list = SpecListStore(api, bound, gate, scope, ChannelSpecs.supportChannels)
    /** The channels each connection's tickets are mirrored to (list, create, change, delete; discovery is the server's call with the stored credentials). */
    val destinations = SupportDestinationsStore(api, bound, gate, scope)
    private val mutableProviders = MutableStateFlow(SupportProviders())
    val providers: StateFlow<SupportProviders> = mutableProviders.asStateFlow()
    private val sender = Sender(bound)
    @Volatile private var providerGeneration = 0

    suspend fun load() { list.load(); loadProviders(); destinations.load() }
    override fun handle(update: RealtimeUpdate) { list.handle(update); destinations.handle(update) }
    override fun stop() { list.stop(); providerGeneration++; destinations.stop() }

    private suspend fun loadProviders() {
        val gen = ++providerGeneration
        try {
            val answer: JsonObject = api.get("v1/support-channels/providers", emptyMap(), bound.scope)
            val items = (answer["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { p ->
                val key = (p["key"] as? JsonPrimitive)?.content?.takeIf { it.matches(Regex("^[a-z0-9_-]{1,40}$")) } ?: return@mapNotNull null
                val fields = (p["fields"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { f ->
                    val name = (f["name"] as? JsonPrimitive)?.content?.takeIf { it.matches(Regex("^[A-Za-z0-9_]{1,40}$")) } ?: return@mapNotNull null
                    CredentialSpec(
                        name, PlainText.clean((f["label"] as? JsonPrimitive)?.content, 60).ifEmpty { name }, (f["secret"] as? JsonPrimitive)?.booleanOrNull == true,
                        generated = (f["generated"] as? JsonPrimitive)?.booleanOrNull == true, discovered = (f["discovered"] as? JsonPrimitive)?.booleanOrNull == true,
                    )
                }
                SupportProvider(key, PlainText.clean((p["name"] as? JsonPrimitive)?.content, 60).ifEmpty { key }, fields, (p["configures"] as? JsonPrimitive)?.booleanOrNull == true)
            }
            if (gen == providerGeneration && bound.live()) mutableProviders.value = SupportProviders(items, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == providerGeneration) mutableProviders.value = mutableProviders.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /** Why a connection's provider is not known: the list of providers did not load (say so), or the connection is not there. */
    private fun providersLine() = if (providers.value.error != null || !providers.value.loaded) "Couldn't load the providers. Try again." else SettingsText.GONE

    fun providerOf(record: JsonObject): SupportProvider? = (record["provider"] as? JsonPrimitive)?.content?.let { k -> providers.value.items.firstOrNull { it.key == k } }
    private fun record(id: String): JsonObject? = list.state.value.items.firstOrNull { (it["id"] as? JsonPrimitive)?.content == id }

    /** Renames a connection and/or replaces its credentials: [values] hold every credential the server needs again (blanked here, before anything waits). Null when it worked. */
    suspend fun rename(id: String, name: String, values: MutableMap<String, String>): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val current = record(id) ?: return SettingsText.GONE
        val provider = providerOf(current) ?: return providersLine()
        val form = CredentialForm(provider.fields, CredentialForm.Mode.Rotate)
        form.problem(values)?.let { return it }
        val label = name.trim()
        val stored = (current["name"] as? JsonPrimitive)?.content.orEmpty()
        // The form shows the cleaned name: a name left as shown is not a rename.
        val changed = label.isNotEmpty() && label != stored && label != PlainText.clean(stored, 80)
        if (changed) { DisplayName.problem("Name", label)?.let { return it } }
        val body = buildJsonObject { if (changed) put("name", label); put("credentials", form.consume(values)) }
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.patch<JsonObject>("v1/support-channels/connections/${Ids.require(id)}", body, bound.scope) } }
        return finish(id, result)
    }

    /** Checks the connection and sets its webhook up again if it is gone. The answer replaces that one row. */
    suspend fun test(id: String): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        return finish(id, sender.attempt { api.post<JsonObject>("v1/support-channels/connections/${Ids.require(id)}/test", null, bound.scope) })
    }

    private fun finish(id: String, result: Result<JsonObject?>): String? {
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return failure.userMessage
        }
        result.getOrNull()?.let { list.adoptRecord(it) }
        return null
    }
}
