package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.OutboundUrl
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.Bound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the person typed for the workspace's own provider key. The key is write-only: it lives in the form until it is sent and is never in any state, message or log. */
class ProviderInput(val kind: String, val apiKey: String, val baseUrl: String = "", val model: String = "", val fastModel: String = "") {
    override fun toString() = "ProviderInput($kind)"
}

/** What a test of a key said (the server's reason, a fixed line for each; its free text is not shown). */
data class ProviderTest(val ok: Boolean, val reason: String?)

data class ProviderState(val key: JsonObject? = null, val mode: String = "instance", val loaded: Boolean = false, val error: String? = null, val test: ProviderTest? = null)

/**
 * The workspace's own AI provider key (`/v1/ai/provider`): who has one (its kind, last four characters, status), test a key, save it, remove it. The typed
 * key goes to the server through the sign-in check ([StepUp]) and is dropped after the send; what comes back never holds it. Admin only.
 */
class AiProviderStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val stepUp: StepUp) : SettingsStore {
    private val mutable = MutableStateFlow(ProviderState())
    val state: StateFlow<ProviderState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    val write = Capability.write(SettingsPage.Ai)
    @Volatile private var generation = 0

    fun canWrite() = gate.offers(write)

    suspend fun load() {
        if (!canWrite()) return // the provider is for admins; the server would refuse it
        val gen = ++generation
        try {
            val view: JsonObject = api.get("v1/ai/provider", emptyMap(), bound.scope)
            if (gen == generation && bound.live()) mutable.value = mutable.value.copy(key = view["key"] as? JsonObject, mode = (view["mode"] as? JsonPrimitive)?.content ?: "instance", loaded = true, error = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /**
     * What the server's `checkKeyInput` refuses, in its order: an OpenAI-compatible endpoint needs an https address and a model; the key is 8 to 500 plain ASCII characters
     * without spaces; a model id has no spaces or markup characters. The other two providers take no address (the server drops one). A line for a person, or null.
     */
    private fun problem(i: ProviderInput): String? {
        val key = i.apiKey.trim()
        val address = i.baseUrl.trim()
        if (i.kind !in KINDS) return "Choose a provider."
        if (key.isEmpty()) return "Paste the key."
        if (i.kind != "openai" && address.isNotEmpty()) return "Only an OpenAI-compatible provider takes an address."
        if (i.kind == "openai") {
            if (address.isEmpty()) return "Enter a full URL starting with https://."
            if (OutboundUrl.check(address) == null) return OutboundUrl.REFUSED
            if (i.model.isBlank()) return "Enter the model to use on this endpoint."
        }
        if (key.length < 8 || key.length > 500 || key.any { it <= ' ' || it == '\u007f' || it.code > 127 }) return "Enter the API key exactly as the provider shows it."
        if (listOf(i.model.trim(), i.fastModel.trim()).any { it.isNotEmpty() && !validModelId(it) }) return "Model ids are up to 200 bytes of plain text, without spaces."
        return null
    }

    /** Up to 200 bytes, as the server counts them (Go `len`), not UTF-16 units. */
    private fun validModelId(id: String) = id.toByteArray(Charsets.UTF_8).size <= 200 && id.none { it <= ' ' || it == '\u007f' || it == '<' || it == '>' || it == '"' || it.isISOControl() || it.isWhitespace() }

    private fun body(i: ProviderInput): JsonObject = buildJsonObject {
        put("kind", i.kind); put("api_key", i.apiKey.trim())
        if (i.baseUrl.isNotBlank()) put("base_url", i.baseUrl.trim())
        if (i.model.isNotBlank()) put("model", i.model.trim())
        if (i.fastModel.isNotBlank()) put("fast_model", i.fastModel.trim())
    }

    /** Asks the provider whether the key works, without saving it. */
    suspend fun test(input: ProviderInput): String? {
        if (!canWrite()) return RefusalText.Write
        problem(input)?.let { return it }
        val result = sender.attempt { api.post<JsonObject>("v1/ai/provider/test", body(input), bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(write, failure); return failure.userMessage }
        val answer = result.getOrNull() ?: return null
        val ok = (answer["ok"] as? JsonPrimitive)?.booleanOrNull == true
        if (bound.live()) mutable.value = mutable.value.copy(test = ProviderTest(ok, (answer["reason"] as? JsonPrimitive)?.content))
        return null
    }

    /** Saves the key (the server tests it again). Null when it worked. */
    suspend fun save(input: ProviderInput): String? {
        if (!canWrite()) return RefusalText.Write
        problem(input)?.let { return it }
        val payload = body(input)
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.put<JsonObject>("v1/ai/provider", payload, bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(write, failure); return failure.userMessage }
        val view = result.getOrNull()
        if (view != null && bound.live()) mutable.value = ProviderState(view["key"] as? JsonObject, (view["mode"] as? JsonPrimitive)?.content ?: "own_key", loaded = true)
        return null
    }

    /** Removes the workspace's key: the instance's provider is used again. */
    suspend fun remove(): String? {
        if (!canWrite()) return RefusalText.Write
        val result = sender.attempt { stepUp.await(bound.workspaceCheck) { api.delete("v1/ai/provider", workspace = bound.scope) } }
        val failure = result.exceptionOrNull()
        if (failure != null && failure.statusOrZero != 404) { gate.refuseFrom(write, failure); return failure.userMessage }
        if (bound.live()) mutable.value = mutable.value.copy(key = null, mode = "instance", test = null)
        return null
    }

    override fun stop() { generation++ }

    companion object { val KINDS = listOf("openrouter", "openai", "anthropic") }
}
