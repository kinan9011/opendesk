package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.CredentialForm
import de.swovo.opendesk.core.settings.CredentialSpec
import de.swovo.opendesk.core.settings.Digest
import de.swovo.opendesk.core.settings.DisplayName
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Invalid
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.orThrow
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.stores.settings.workspaceCheck
import de.swovo.opendesk.core.stores.settings.workspaceOwner
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.support.Secret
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

/** A phone provider the instance can connect, as the server describes it (nothing about a provider is known here): the credentials it asks for, and whether its webhook is added by hand. */
data class PhoneProvider(val key: String, val name: String, val fields: List<CredentialSpec>, val manualWebhook: Boolean)

data class PhoneProviders(val items: List<PhoneProvider> = emptyList(), val loaded: Boolean = false, val error: String? = null)

/**
 * The workspace's phone connections (`/v1/phone`): connect a provider with the credentials it asks for, change a connection's name and call settings, replace its credentials, test and repair it,
 * replace its webhook address, disconnect. Credentials are typed, write-only and blanked before the call leaves ([CredentialForm.consume]); a connection's webhook address (it can end with a secret, so
 * it is treated as one for every provider) is cut out of every record that is kept and shown only on the secure overlay, read again each time it is asked for.
 */
class PhoneStore(
    private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val stepUp: StepUp, private val secrets: SecretPresenter, scope: CoroutineScope,
    /** A test seam: runs between the server's answer to a replacement and the offer of the new address (the window in which the send claim is free but the address is not yet shown). */
    private val beforeOffer: suspend () -> Unit = {},
) : SettingsStore {
    val list = SpecListStore(api, bound, gate, scope, ChannelSpecs.phone)
    private val mutableProviders = MutableStateFlow(PhoneProviders())
    val providers: StateFlow<PhoneProviders> = mutableProviders.asStateFlow()
    private val sender = Sender(bound)
    private val connectKey = AttemptKey()
    private val replacing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var providerGeneration = 0

    suspend fun load() { list.load(); loadProviders() }
    override fun handle(update: RealtimeUpdate) = list.handle(update)
    override fun stop() { list.stop(); providerGeneration++ }

    private suspend fun loadProviders() {
        val gen = ++providerGeneration
        try {
            val answer: JsonObject = api.get("v1/phone/providers", emptyMap(), bound.scope)
            val items = (answer["data"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { p ->
                val key = (p["key"] as? JsonPrimitive)?.content?.takeIf { it.matches(Regex("^[a-z0-9_-]{1,40}$")) } ?: return@mapNotNull null
                val fields = (p["fields"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { f ->
                    val name = (f["name"] as? JsonPrimitive)?.content?.takeIf { it.matches(Regex("^[A-Za-z0-9_]{1,40}$")) } ?: return@mapNotNull null
                    CredentialSpec(name, de.swovo.opendesk.core.settings.PlainText.clean((f["label"] as? JsonPrimitive)?.content, 60).ifEmpty { name }, (f["secret"] as? JsonPrimitive)?.booleanOrNull == true)
                }
                PhoneProvider(key, de.swovo.opendesk.core.settings.PlainText.clean((p["name"] as? JsonPrimitive)?.content, 60).ifEmpty { key }, fields, (p["manual_webhook"] as? JsonPrimitive)?.booleanOrNull == true)
            }
            if (gen == providerGeneration && bound.live()) mutableProviders.value = PhoneProviders(items, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == providerGeneration) mutableProviders.value = mutableProviders.value.copy(loaded = true, error = error.userMessage)
        }
    }

    private fun providerOf(record: JsonObject): PhoneProvider? = (record["provider"] as? JsonPrimitive)?.content?.let { k -> providers.value.items.firstOrNull { it.key == k } }
    private fun record(id: String): JsonObject? = list.state.value.items.firstOrNull { (it["id"] as? JsonPrimitive)?.content == id }

    /** Connects [providerKey] with the typed [values] (blanked here, before anything waits). Null when it worked. */
    suspend fun connect(providerKey: String, name: String, values: MutableMap<String, String>): String? {
        if (!list.canWrite()) return RefusalText.Write
        val provider = providers.value.items.firstOrNull { it.key == providerKey } ?: return if (providers.value.error != null || !providers.value.loaded) PROVIDERS_LINE else "Choose a provider."
        val form = CredentialForm(provider.fields, CredentialForm.Mode.EveryField)
        form.problem(values)?.let { return it }
        val label = name.trim()
        if (label.isNotEmpty()) { DisplayName.problem("Name", label)?.let { return it }; if (label.codePointCount(0, label.length) > 80) return "Name must be 80 characters or less." }
        val credentials = form.consume(values)
        val body = buildJsonObject { put("provider", provider.key); if (label.isNotEmpty()) put("name", label); put("credentials", credentials) }
        // The key is made from a digest of the body: the key object never holds a credential, and a retry of the same typing is the same request.
        val digest = Digest.sha256(body.toString())
        val result = sender.attempt { stepUp.await(bound.workspaceCheck, connectKey) { api.post<JsonObject>("v1/phone/connections", body, bound.scope, idempotencyKey = connectKey.forBody(digest)) } }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(list.write, failure); return failure.userMessage }
        val answer = result.getOrNull() ?: return null
        val url = webhookOf(answer)
        list.addRecord(clean(answer))
        // A provider whose webhook is added by hand needs the address now: it goes to the overlay (never to the list).
        if (provider.manualWebhook && url != null) return offer(url)
        return null
    }

    /** Replaces the credentials of one connection: every field again, through the sign-in check. Null when it worked. */
    suspend fun replaceCredentials(id: String, values: MutableMap<String, String>): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        // One replacement per connection from the first tap to the end of its offer: a form that was cancelled and opened again starts with no state of its own, and the send claim is free
        // between the server's answer and the address being shown, so without this a second tap there rotates the address twice and leaves the first one on the overlay stale.
        if (!replacing.add(id)) return SettingsText.BUSY
        try {
            val record = record(id) ?: return SettingsText.GONE
            val provider = providerOf(record) ?: return providersLine()
            val form = CredentialForm(provider.fields, CredentialForm.Mode.EveryField)
            form.problem(values)?.let { return it }
            // A provider whose webhook is added by hand may get a new address from a replacement (the server keeps it only when a stable account id confirms the same account): the new one is shown
            // on the overlay, so it must be free before anything is sent, and the address as it is now is read first, to tell whether it changed.
            val manual = provider.manualWebhook
            if (manual && secrets.shown.value != null) return BUSY
            val owner = bound.workspaceOwner()
            val before = if (manual) currentWebhookUrl(id) else null
            val body = buildJsonObject { put("credentials", form.consume(values)) }
            val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.patch<JsonObject>("v1/phone/connections/${Ids.require(id)}", body, bound.scope) } }
            val line = finish(id, result)
            if (line != null || !manual) return line
            val after = result.getOrNull()?.let(::webhookOf)
            beforeOffer()
            return if (after != null && after != before) offer(after, owner) else null
        } finally {
            replacing.remove(id)
        }
    }

    /** The address the server holds for one connection now (read from the list; kept only for the length of one call). */
    private suspend fun currentWebhookUrl(id: String): String? = try {
        api.get<Page<JsonObject>>("v1/phone/connections", emptyMap(), bound.scope).data.firstOrNull { (it["id"] as? JsonPrimitive)?.content == id }?.let(::webhookOf)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    private fun providersLine() = if (providers.value.error != null || !providers.value.loaded) PROVIDERS_LINE else SettingsText.GONE

    /** Checks the credentials and the provider's webhook and registers it again if it is gone. The answer replaces that one row. */
    suspend fun test(id: String): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        return finish(id, sender.attempt { api.post<JsonObject>("v1/phone/connections/${Ids.require(id)}/test", null, bound.scope) })
    }

    private fun finish(id: String, result: Result<JsonObject?>): String? {
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return failure.userMessage
        }
        result.getOrNull()?.let { list.adoptRecord(clean(it)) }
        return null
    }

    /** Shows the webhook address of one connection on the secure overlay: read again now (it is in no list), bound to the account and workspace open now. */
    suspend fun showWebhookUrl(id: String): String? {
        if (!Ids.ok(id)) return SettingsText.GONE
        if (secrets.shown.value != null) return BUSY
        val owner = bound.workspaceOwner()
        val result = sender.attempt { api.get<Page<JsonObject>>("v1/phone/connections", emptyMap(), bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) return failure.userMessage
        val url = result.getOrNull()?.data?.firstOrNull { (it["id"] as? JsonPrimitive)?.content == id }?.let(::webhookOf) ?: return "There is no webhook address for this connection."
        return offer(url, owner)
    }

    /** Gives a connection whose webhook is added by hand a new webhook address; the old one stops working at once. The new one is shown on the overlay. */
    suspend fun rotateWebhook(id: String): String? {
        if (!list.canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val provider = record(id)?.let(::providerOf) ?: return providersLine()
        if (!provider.manualWebhook) return "opendesk sets this provider's webhook up itself. Test the connection to repair it."
        if (secrets.shown.value != null) return BUSY
        val owner = bound.workspaceOwner()
        val result = sender.attempt { api.post<JsonObject>("v1/phone/connections/${Ids.require(id)}/rotate-webhook", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return failure.userMessage
        }
        val answer = result.getOrNull() ?: return null
        list.adoptRecord(clean(answer))
        val url = webhookOf(answer) ?: return "There is no webhook address for this connection."
        return offer(url, owner)
    }

    private fun webhookOf(record: JsonObject): String? = (record["webhook_url"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }

    private fun offer(url: String, owner: SecretPresenter.Owner = bound.workspaceOwner()): String? {
        val shown = secrets.offer("Webhook address", SecretPresenter.Kind.PhoneWebhookUrl, listOf(SecretPresenter.Item("Address", Secret(url))), owner = owner)
        return runCatching { shown.orThrow(BUSY, SettingsText.ENDED) }.exceptionOrNull()?.let { (it as? Invalid)?.message ?: it.userMessage }
    }


    companion object {
        const val BUSY = "Close the secret on screen first, then try again."
        const val PROVIDERS_LINE = "Couldn't load the providers. Try again."
        /** A connection as it is kept: without its webhook address. */
        fun clean(record: JsonObject) = JsonObject(record - "webhook_url")
    }
}
