package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.settings.spec.SpecDiff
import de.swovo.opendesk.core.stores.AttemptKey
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.Sender
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.core.stores.settings.statusOrZero
import de.swovo.opendesk.core.stores.settings.workspaceCheck
import de.swovo.opendesk.core.settings.Digest
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The workspace's tool servers (`/v1/ai/mcp-servers`): the agent's company tools. A server's sign-in secrets are write-only: typed into boxes that are blanked as the call leaves, sent through the
 * sign-in check (the API's own answers decide whether it asks), never returned and never held (the record carries `has_secret`, nothing else). A create connects out to the typed address before the server
 * saves, so it takes a while: one attempt per typing (its key is made from a digest salted per store, so the key object holds no copy of the body and no table of digests of common secrets
 * fits it), one at a time, and a lost answer is replayed, never run twice. Signing in to a
 * server that needs it (OAuth) is the instance's own web page: the start route is never called here.
 */
class ToolsStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate, private val stepUp: StepUp, scope: CoroutineScope) : SettingsStore {
    val list = SpecListStore(api, bound, gate, scope, AgentSpecs.tools, stepUp)
    private val sender = Sender(bound)
    private val createKey = AttemptKey()
    /** Random for this store only: the digest of a body that holds a token is never the plain digest of it. */
    private val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }

    fun canWrite(): Boolean = list.canWrite()

    /** Makes the server of the open form. Null when it worked. */
    suspend fun create(edited: Map<String, FieldValue>): String? {
        if (!canWrite()) return RefusalText.Write
        val open = list.state.value.open ?: return SettingsText.GONE
        val diff = SpecDiff.create(AgentSpecs.toolPage, edited)
        diff.problems.firstOrNull()?.let { return it }
        val body = diff.body
        val withSecret = (body["auth"] as? JsonObject)?.let { a -> "token" in a || "header_value" in a } == true
        val digest = saltedDigest(salt, body.toString())
        val result = sender.attempt {
            val call: suspend () -> JsonObject = { api.post(AgentSpecs.tools.listPath, body, bound.scope, idempotencyKey = createKey.forBody(digest)) }
            if (withSecret) stepUp.await(bound.workspaceCheck, createKey) { call() } else call().also { createKey.reset() }
        }
        val failure = result.exceptionOrNull()
        if (failure != null) { gate.refuseFrom(list.write, failure); return AgentText.line(failure, TOOL_LINES) }
        result.getOrNull()?.let { list.addRecord(it) }
        if (list.state.value.open?.generation == open.generation) list.close()
        return null
    }

    /** One tool's settings: only the keys given go, under the tool's name exactly as the server listed it. */
    suspend fun setTool(serverId: String, tool: String, enabled: Boolean? = null, policy: String? = null, verifiedOnly: Boolean? = null): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(serverId)) return SettingsText.GONE
        val record = list.state.value.items.firstOrNull { (it["id"] as? JsonPrimitive)?.content == serverId } ?: return SettingsText.GONE
        val listed = (record["tools"] as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.content == tool }
        if (!listed) return SettingsText.GONE
        if (policy != null && policy != "auto" && policy != "confirm") return "Choose Ask first or Run on its own."
        if (enabled == null && policy == null && verifiedOnly == null) return "Nothing to change."
        val body = buildJsonObject {
            put("tools", buildJsonObject { put(tool, buildJsonObject { enabled?.let { put("enabled", it) }; policy?.let { put("policy", it) }; verifiedOnly?.let { put("verified_only", it) } }) })
        }
        val result = sender.attempt { api.patch<JsonObject>("v1/ai/mcp-servers/${Ids.require(serverId)}", body, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(serverId); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return AgentText.line(failure, TOOL_LINES)
        }
        result.getOrNull()?.let { list.adoptRecord(it) }
        return null
    }

    /** Connects again and lists the server's tools again (tool settings are kept by name). */
    suspend fun sync(id: String): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(id)) return SettingsText.GONE
        val result = sender.attempt { api.post<JsonObject>("v1/ai/mcp-servers/${Ids.require(id)}/sync", null, bound.scope) }
        val failure = result.exceptionOrNull()
        if (failure != null) {
            if (failure.statusOrZero == 404) { list.forget(id); return SettingsText.GONE }
            gate.refuseFrom(list.write, failure)
            return AgentText.line(failure, TOOL_LINES)
        }
        result.getOrNull()?.let { list.adoptRecord(it) }
        return null
    }

    override fun handle(update: RealtimeUpdate) = list.handle(update)
    override fun stop() = list.stop()

    companion object {
        /** The digest of a body under a store's salt (the salt first, then a separator, then the body). */
        internal fun saltedDigest(salt: ByteArray, body: String): String = Digest.sha256(salt.joinToString("") { "%02x".format(it) } + ":" + body)

        private val TOOL_LINES = mapOf("unknown_tool" to AgentText.TOOL_UNKNOWN, "conflict" to AgentText.TOOL_CONFLICT)
    }
}
