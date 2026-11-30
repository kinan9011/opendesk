package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.AiClientConnection
import de.swovo.opendesk.core.model.AiClientConnections
import de.swovo.opendesk.core.model.AiClientServer
import de.swovo.opendesk.core.model.ApiKey
import de.swovo.opendesk.core.model.ApiKeyCreated
import de.swovo.opendesk.core.model.ApiKeyRequest
import de.swovo.opendesk.core.model.ApiKeyScopes
import de.swovo.opendesk.core.model.AuditEntry
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Webhook
import de.swovo.opendesk.core.model.WebhookCreated
import de.swovo.opendesk.core.model.WebhookDelivery
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.OutboundUrl
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

private fun expiry(days: Int?, now: Long): String? = days?.let { DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(now).plusSeconds(it * 86_400L).atOffset(ZoneOffset.UTC)) }

data class ApiKeysState(val keys: List<ApiKey> = emptyList(), val loaded: Boolean = false, val error: String? = null)
/** [keyId] is the key the rows belong to: another key's rows are never shown under this one. */
data class KeyRequestsState(val rows: List<ApiKeyRequest> = emptyList(), val next: String? = null, val loading: Boolean = false, val loaded: Boolean = false, val error: String? = null, val keyId: String? = null)

/**
 * API keys (admins only). The secret of a new key goes from the answer to the overlay inside [create] and is in no state; a create, a change of
 * scopes or expiry and a revoke go through the API's own sign-in check, one key per attempt, and show only once the server accepted them.
 */
class ApiKeysStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val gate: Gate,
    private val stepUp: StepUp,
    private val secrets: SecretPresenter,
    private val clock: () -> Long = System::currentTimeMillis,
) : SettingsStore {
    private val mutable = MutableStateFlow(ApiKeysState())
    val state: StateFlow<ApiKeysState> = mutable.asStateFlow()
    private val requestsMutable = MutableStateFlow(KeyRequestsState())
    val requests: StateFlow<KeyRequestsState> = requestsMutable.asStateFlow()
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    val write = Capability.write(SettingsPage.ApiKeys)
    @Volatile private var generation = 0
    @Volatile private var requestsGeneration = 0

    suspend fun load() {
        val gen = ++generation
        try {
            val all: List<ApiKey> = api.allPages("v1/api-keys", bound.scope)
            if (gen == generation && bound.live()) mutable.value = ApiKeysState(all.filter { Ids.ok(it.id) }, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) { gate.refuseFrom(Capability.read(SettingsPage.ApiKeys), error); mutable.value = mutable.value.copy(loaded = true, error = error.userMessage) }
        }
    }

    /** Creates a key. Name 1 to 80, at least one known scope; [days] is the lifetime (null: never expires). Returns the error line, or null; the secret is on the overlay. */
    suspend fun create(name: String, scopes: Set<String>, days: Int?, recordRequests: Boolean): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 80) return "Give the key a name of up to 80 characters."
        val chosen = ApiKeyScopes.ALL.filter { it in scopes }
        if (chosen.isEmpty()) return "Pick at least one permission."
        // The one-time secret needs the overlay free: asked before anything is sent, so a key is never made whose secret could not be shown.
        if (secrets.shown.value != null) return "Close the secret on screen first, then create the key again."
        val body = buildJsonObject {
            put("name", clean)
            put("scopes", buildJsonArray { chosen.forEach { add(JsonPrimitive(it)) } })
            expiry(days, clock())?.let { put("expires_at", it) }
            if (recordRequests) put("record_requests", true)
        }
        val result = sender.attempt {
            // The key is read inside the action: a sign-in that was asked for resets it, so the retry is a new request and not the server's stored refusal.
            val created: ApiKeyCreated = stepUp.await(bound.workspaceCheck, createKey) { api.post("v1/api-keys", body, bound.scope, idempotencyKey = createKey.forBody(body.toString())) }
            // The secret goes to the overlay here and nowhere else.
            // The account and workspace are checked again here, after the wait: a secret that arrives for someone who left is dropped, never shown to whoever is open now.
            val offered = secrets.offer("Your new API key", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("Secret", created.secret)), owner = bound.workspaceOwner())
            if (bound.live() && Ids.ok(created.id)) mutable.value = mutable.value.copy(keys = mutable.value.keys.filter { it.id != created.id } + created.meta())
            offered.orThrow("Close the secret on screen first, then create the key again.", SettingsText.KEY_LOST)
        }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(write, failure); return failure.userMessage }
        createKey.reset()
        return null
    }

    /** Changes the name, the permissions, the expiry or whether requests are recorded: only what differs is sent. `collab:draft` is the creator's to add (the server decides). */
    suspend fun update(key: ApiKey, name: String, scopes: Set<String>, days: Int?, keepExpiry: Boolean, recordRequests: Boolean): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val clean = name.trim()
        if (clean.isEmpty() || clean.length > 80) return "Give the key a name of up to 80 characters."
        val chosen = ApiKeyScopes.ALL.filter { it in scopes }
        if (chosen.isEmpty()) return "Pick at least one permission."
        val body = buildJsonObject {
            if (clean != key.name) put("name", clean)
            if (chosen.toSet() != key.scopes.toSet()) put("scopes", buildJsonArray { chosen.forEach { add(JsonPrimitive(it)) } })
            if (!keepExpiry) { val e = expiry(days, clock()); if (e == null) put("expires_at", JsonNull) else put("expires_at", e) }
            if (recordRequests != key.recordRequests) put("record_requests", recordRequests)
        }
        if (body.isEmpty()) return null
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.patch<ApiKey>("v1/api-keys/${Ids.require(key.id)}", body, bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null) return failed(key.id, failure)
        result.getOrNull()?.let { saved -> if (bound.live()) mutable.value = mutable.value.copy(keys = mutable.value.keys.map { if (it.id == saved.id) saved else it }) }
        return null
    }

    /** Revokes a key (a `404` is success: it is gone). */
    suspend fun revoke(key: ApiKey): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.delete("v1/api-keys/${Ids.require(key.id)}", workspace = bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) return failed(key.id, failure)
        if (bound.live()) mutable.value = mutable.value.copy(keys = mutable.value.keys.filter { it.id != key.id })
        return null
    }

    /** The recorded requests of a key, newest first, read-only text. The first page replaces; a later page appends and never doubles. */
    suspend fun loadRequests(keyId: String, errorsOnly: Boolean, more: Boolean = false) {
        val id = Ids.require(keyId)
        // A later page only continues the key whose rows are shown; another key starts from nothing, so no row of the key before it stays up.
        if (more && requestsMutable.value.keyId != id) return
        val gen = if (more) requestsGeneration else ++requestsGeneration
        val cursor = if (more) requestsMutable.value.next ?: return else null
        if (more && requestsMutable.value.loading) return
        requestsMutable.value = if (more) requestsMutable.value.copy(loading = true, error = null) else KeyRequestsState(loading = true, keyId = id)
        try {
            val query = buildMap { put("limit", "50"); if (errorsOnly) put("status", "errors"); cursor?.let { put("cursor", it) } }
            val page: Page<ApiKeyRequest> = api.get("v1/api-keys/$id/requests", query, bound.scope)
            if (gen == requestsGeneration && bound.live()) {
                val known = if (more) requestsMutable.value.rows else emptyList()
                requestsMutable.value = KeyRequestsState((known + page.data.filter { r -> Ids.ok(r.id) && known.none { it.id == r.id } }), page.nextCursor, loaded = true, keyId = id)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == requestsGeneration) requestsMutable.value = requestsMutable.value.copy(loading = false, loaded = true, error = error.userMessage)
        } finally {
            // Whatever the answer, the flag is released for this call's own generation only when it is still the current one.
            if (gen == requestsGeneration) requestsMutable.value = requestsMutable.value.copy(loading = false)
        }
    }

    private fun failed(id: String, failure: Throwable): String {
        if (failure.statusOrZero == 404) { mutable.value = mutable.value.copy(keys = mutable.value.keys.filter { it.id != id }); return SettingsText.GONE }
        gate.refuseFrom(write, failure)
        return failure.userMessage
    }

    override fun stop() { generation++; requestsGeneration++ }
}

data class WebhooksState(val hooks: List<Webhook> = emptyList(), val loaded: Boolean = false, val error: String? = null)
/** [hookId] is the webhook the rows belong to. */
data class DeliveriesState(val rows: List<WebhookDelivery> = emptyList(), val loaded: Boolean = false, val error: String? = null, val hookId: String? = null)

/** What the webhook form holds: the address, a note, which events, and up to ten extra request headers (their values are write-only and never come back). */
data class WebhookInput(val url: String, val description: String, val allEvents: Boolean, val events: String, val enabled: Boolean, val headers: List<Pair<String, String>>)

/**
 * Webhooks (admins only). The address must be https (checked here for shape only; the server refuses private targets and its words are replaced by one
 * fixed line). The signing secret goes to the overlay once; creating one or changing its address goes through the sign-in check; the page says the hook
 * receives nothing until its address answered the verification.
 */
class WebhooksStore(
    private val api: ApiClient,
    private val bound: Bound,
    private val gate: Gate,
    private val stepUp: StepUp,
    private val secrets: SecretPresenter,
) : SettingsStore {
    private val mutable = MutableStateFlow(WebhooksState())
    val state: StateFlow<WebhooksState> = mutable.asStateFlow()
    private val deliveriesMutable = MutableStateFlow(DeliveriesState())
    val deliveries: StateFlow<DeliveriesState> = deliveriesMutable.asStateFlow()
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    val write = Capability.write(SettingsPage.Webhooks)
    @Volatile private var generation = 0
    @Volatile private var deliveriesGeneration = 0

    companion object {
        private val EVENT = Regex("^[a-z][a-z_]*(\\.([a-z_]+|\\*))?$")
        private val HEADER_NAME = Regex("^[A-Za-z0-9-]{1,64}$")
        const val HEADERS_AS_A_SET = "Headers are saved as a set. Type every header again with its value, or leave the headers alone."
    }

    suspend fun load() {
        val gen = ++generation
        try {
            val all: List<Webhook> = api.allPages("v1/webhooks", bound.scope)
            if (gen == generation && bound.live()) mutable.value = WebhooksState(all.filter { Ids.ok(it.id) }, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) { gate.refuseFrom(Capability.read(SettingsPage.Webhooks), error); mutable.value = mutable.value.copy(loaded = true, error = error.userMessage) }
        }
    }

    /** The first problem a form has, in words (the server's rules for the shape), or null. */
    fun problem(input: WebhookInput): String? {
        if (OutboundUrl.check(input.url) == null) return OutboundUrl.REFUSED
        if (input.description.length > 200) return "Keep the note to 200 characters."
        if (!input.allEvents) {
            val list = eventList(input.events)
            if (list.isEmpty() || list.size > 50 || list.any { !EVENT.matches(it) }) return "List event types such as ticket.created or ticket.*, separated by commas."
        }
        if (input.headers.size > 10) return "A webhook takes at most 10 headers."
        for ((n, v) in input.headers) { if (!HEADER_NAME.matches(n.trim())) return "A header name uses letters, digits and dashes."; if (v.length > 1000 || v.any { it.isISOControl() }) return "A header value can't hold line breaks." }
        return null
    }

    private fun eventList(text: String) = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun urlRefused(failure: Throwable): Boolean {
        val p = (failure as? StepUp.FailedException)?.error as? ApiError.Problem ?: failure as? ApiError.Problem ?: return false
        return p.status == 422 && (p.fieldErrors.any { it.location?.contains("url", true) == true } || p.detail?.contains("url", true) == true)
    }

    suspend fun create(input: WebhookInput): String? {
        if (!gate.offers(write)) return RefusalText.Write
        problem(input)?.let { return it }
        if (secrets.shown.value != null) return "Close the secret on screen first, then create the webhook again."
        val body = buildJsonObject {
            put("url", OutboundUrl.check(input.url)!!.toString())
            if (input.description.isNotBlank()) put("description", input.description.trim())
            put("events", buildJsonArray { if (input.allEvents) add(JsonPrimitive("*")) else eventList(input.events).forEach { add(JsonPrimitive(it)) } })
            put("enabled", input.enabled)
            if (input.headers.isNotEmpty()) put("headers", buildJsonObject { input.headers.forEach { (n, v) -> put(n.trim(), v) } })
        }
        val result = sender.attempt {
            val created: WebhookCreated = stepUp.await(bound.workspaceCheck, createKey) { api.post("v1/webhooks", body, bound.scope, idempotencyKey = createKey.forBody(body.toString())) }
            val offered = secrets.offer("Signing secret", SecretPresenter.Kind.WebhookSecret, listOf(SecretPresenter.Item("Secret", created.secret)), owner = bound.workspaceOwner())
            if (bound.live() && Ids.ok(created.id)) mutable.value = mutable.value.copy(hooks = mutable.value.hooks.filter { it.id != created.id } + created.meta())
            offered.orThrow("Close the secret on screen first, then create the webhook again.", SettingsText.HOOK_LOST)
        }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(write, failure); return if (urlRefused(failure)) OutboundUrl.REFUSED else failure.userMessage }
        createKey.reset()
        return null
    }

    /** Changes the note, the events, the switch or the address (the address goes through the sign-in check, and the hook is unverified again): only what differs is sent. */
    suspend fun update(hook: Webhook, input: WebhookInput): String? {
        if (!gate.offers(write)) return RefusalText.Write
        problem(input)?.let { return it }
        val url = OutboundUrl.check(input.url)!!.toString()
        val events = if (input.allEvents) listOf("*") else eventList(input.events)
        // The headers are one set: the server replaces them all, and their values never come back. A form that names some of them would silently
        // delete the others, so it is refused unless it names every header the webhook has (each with its value typed again).
        val named = input.headers.map { it.first.trim().lowercase() }.toSet()
        if (input.headers.isNotEmpty() && hook.headerNames.any { it.lowercase() !in named }) return HEADERS_AS_A_SET
        val body = buildJsonObject {
            // The address is sent only when the typed text is not the text the form was filled with: the canonical form of the same address is not a change
            // (a changed address makes the server ask for verification again).
            if (input.url.trim() != hook.url) put("url", url)
            if (input.description.trim() != hook.description) put("description", input.description.trim())
            if (events != hook.events) put("events", buildJsonArray { events.forEach { add(JsonPrimitive(it)) } })
            if (input.enabled != hook.enabled) put("enabled", input.enabled)
            if (input.headers.isNotEmpty()) put("headers", buildJsonObject { input.headers.forEach { (n, v) -> put(n.trim(), v) } })
        }
        if (body.isEmpty()) return null
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.patch<Webhook>("v1/webhooks/${Ids.require(hook.id)}", body, bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null) return failed(hook.id, failure)
        result.getOrNull()?.let { saved -> if (bound.live()) mutable.value = mutable.value.copy(hooks = mutable.value.hooks.map { if (it.id == saved.id) saved else it }) }
        return null
    }

    suspend fun delete(hook: Webhook): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val result = sender.attempt { api.delete("v1/webhooks/${Ids.require(hook.id)}", workspace = bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) return failed(hook.id, failure)
        if (bound.live()) mutable.value = mutable.value.copy(hooks = mutable.value.hooks.filter { it.id != hook.id })
        return null
    }

    /** With a code the admin read off the delivery, or without: a new challenge is sent to the address. */
    suspend fun verify(hook: Webhook, code: String?): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val body = buildJsonObject { code?.trim()?.takeIf { it.isNotEmpty() }?.let { put("code", it) } }
        val result = sender.attempt { api.post<Webhook>("v1/webhooks/${Ids.require(hook.id)}/verify", body, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) return failed(hook.id, failure)
        result.getOrNull()?.let { saved -> if (bound.live()) mutable.value = mutable.value.copy(hooks = mutable.value.hooks.map { if (it.id == saved.id) saved else it }) }
        return null
    }

    /** Sends a test event; `409 webhook_unverified` is said as fixed text. */
    suspend fun test(hook: Webhook): String? {
        if (!gate.offers(write)) return RefusalText.Write
        val result = sender.attempt { api.post<JsonObject>("v1/webhooks/${Ids.require(hook.id)}/test", null, bound.scope) }
        val failure = result.exceptionOrNull() ?: return null
        if ((failure as? ApiError.Problem)?.code == "webhook_unverified") return "Verify the address first: it receives nothing until it has answered."
        return failed(hook.id, failure)
    }

    suspend fun loadDeliveries(hookId: String) {
        val id = Ids.require(hookId)
        val gen = ++deliveriesGeneration
        // Opening another webhook starts from nothing, and an answer for an earlier one is dropped.
        deliveriesMutable.value = DeliveriesState(hookId = id)
        try {
            val page: Page<WebhookDelivery> = api.get("v1/webhooks/$id/deliveries", mapOf("limit" to "50"), bound.scope)
            if (gen == deliveriesGeneration && bound.live()) deliveriesMutable.value = DeliveriesState(page.data.filter { Ids.ok(it.id) }, loaded = true, hookId = id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == deliveriesGeneration) deliveriesMutable.value = deliveriesMutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    private fun failed(id: String, failure: Throwable): String {
        if (failure.statusOrZero == 404) { mutable.value = mutable.value.copy(hooks = mutable.value.hooks.filter { it.id != id }); return SettingsText.GONE }
        gate.refuseFrom(write, failure)
        return if (urlRefused(failure)) OutboundUrl.REFUSED else failure.userMessage
    }

    override fun stop() { generation++; deliveriesGeneration++ }
}

data class AuditState(val rows: List<AuditEntry> = emptyList(), val next: String? = null, val loading: Boolean = false, val loaded: Boolean = false, val error: String? = null)

/** The audit log: a read-only list (admins), newest first, filtered by the server. Plain text only; a later page appends without doubling, and its flag is released whatever happens. */
class AuditStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate) : SettingsStore {
    private val mutable = MutableStateFlow(AuditState())
    val state: StateFlow<AuditState> = mutable.asStateFlow()
    @Volatile private var generation = 0

    suspend fun load(action: String = "", entityType: String = "", more: Boolean = false) {
        val gen = if (more) generation else ++generation
        val cursor = if (more) mutable.value.next ?: return else null
        if (more && mutable.value.loading) return
        mutable.value = mutable.value.copy(loading = true, error = null)
        try {
            val query = buildMap {
                put("limit", "50")
                action.trim().takeIf { Regex("^[a-z_.*]{1,60}$").matches(it) }?.let { put("action", it) }
                entityType.trim().takeIf { Regex("^[a-z_]{1,40}$").matches(it) }?.let { put("entity_type", it) }
                cursor?.let { put("cursor", it) }
            }
            val page: Page<AuditEntry> = api.get("v1/audit-logs", query, bound.scope)
            if (gen == generation && bound.live()) {
                val known = if (more) mutable.value.rows else emptyList()
                mutable.value = AuditState(known + page.data.filter { r -> Ids.ok(r.id) && known.none { it.id == r.id } }, page.nextCursor, loaded = true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) { gate.refuseFrom(Capability.read(SettingsPage.AuditLog), error); mutable.value = mutable.value.copy(loading = false, loaded = true, error = error.userMessage) }
        } finally {
            if (gen == generation) mutable.value = mutable.value.copy(loading = false)
        }
    }

    override fun stop() { generation++ }
}

data class AiClientsState(val connections: List<AiClientConnection> = emptyList(), val serverUrl: String = "", val loaded: Boolean = false, val error: String? = null)

/** AI clients connected with OAuth (your own; an admin sees everyone's) and the address of the MCP server to connect one to. */
class AiClientsStore(private val api: ApiClient, private val bound: Bound) : SettingsStore {
    private val mutable = MutableStateFlow(AiClientsState())
    val state: StateFlow<AiClientsState> = mutable.asStateFlow()
    private val sender = Sender(bound)

    suspend fun load() {
        try {
            val server = runCatching { api.get<AiClientServer>("v1/ai-clients/server", emptyMap(), bound.scope).url }.getOrDefault("")
            val list: AiClientConnections = api.get("v1/ai-clients/connections", emptyMap(), bound.scope)
            if (bound.live()) mutable.value = AiClientsState(list.data.filter { Ids.ok(it.id) }, server, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    suspend fun disconnect(id: String): String? = sender.act {
        try { api.delete("v1/ai-clients/connections/${Ids.require(id)}", workspace = bound.scope) } catch (error: ApiError) { if (error.statusOrZero != 404) throw error }
        if (bound.live()) mutable.value = mutable.value.copy(connections = mutable.value.connections.filter { it.id != id })
    }
}
