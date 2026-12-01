package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The support channel connections of the model server, from `internal/supportchannels/api.go`: providers 39 (viewer; descriptors `{key, name, description, fields: [{name, label, secret, generated?, discovered?, help?}],
 * configures}`), list 104 (viewer), the PATCH that is called "rotate credentials" 184 (admin **user**: `name` of 80 and `credentials`; `keepSetup` 748 fills a **generated or discovered** field left blank from the
 * stored ones; `cleanCredentials` 721 then needs every field: **a rename without the credentials is `422 "Provide every required credential."`**; the provider validates them
 * (`422 support_channel_failed` "Couldn't connect to the provider."); the account must be the connection's own: `422 "The credentials must belong to the same provider account."`; a blank name keeps the stored one),
 * test 260, delete 334 (204), `webhookURL` 780.
 */
class SupportServer(private val server: ChannelsServer) {
    private class Provider(val key: String, val name: String, val fields: List<JsonObject>, val configures: Boolean)
    private fun field(name: String, label: String, secret: Boolean, generated: Boolean = false, discovered: Boolean = false) = buildJsonObject {
        put("name", name); put("label", label); put("secret", secret); if (generated) put("generated", true); if (discovered) put("discovered", true)
    }
    private val providers = listOf(
        Provider("slackco", "SlackCo", listOf(field("bot_token", "Bot token", true), field("workspace", "Workspace", false, discovered = true)), true),
        Provider("tgco", "TgCo", listOf(field("bot_token", "Bot token", true), field("webhook_secret", "Webhook secret", true, generated = true)), false),
    )
    val connections = LinkedHashMap<String, JsonObject>()
    val stored = HashMap<String, Map<String, String>>()
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    @Volatile var otherAccountToken = "other-account-token"
    @Volatile var badToken = "bad-token"

    init { server.supportHook = { r -> handle(r) } }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun one(code: Int, o: JsonObject) = json(code, Json.encodeToString(JsonObject.serializer(), o))
    private fun parse(r: RecordedRequest): JsonObject = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private val admin get() = server.role == "admin"
    private val viewerUp get() = server.role in listOf("viewer", "agent", "admin")

    fun seed(id: String, provider: String = "slackco", name: String = "Support Slack"): JsonObject {
        val c = buildJsonObject {
            put("id", id); put("provider", provider); put("name", name); put("external_account_id", "acct-$id"); put("external_account_name", "Acme HQ"); put("external_account_handle", "")
            put("status", "connected"); put("last_error", ""); put("health_status", "healthy"); put("health_detail", ""); put("created_at", "2026-01-01T00:00:00Z")
            put("webhook_url", "https://api.test/v1/support-channels/hooks/$provider/$id")
        }
        connections[id] = c
        stored[id] = if (provider == "tgco") mapOf("bot_token" to "tok1", "webhook_secret" to "gen-secret") else mapOf("bot_token" to "tok1", "workspace" to "ws-1")
        return c
    }

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts.firstOrNull() != "support-channels") return null
        return when {
            parts == listOf("support-channels", "providers") && r.method == "GET" -> if (!viewerUp) problem(403, "forbidden", "no") else one(200, buildJsonObject { put("data", JsonArray(providers.map { p -> buildJsonObject {
                put("key", p.key); put("name", p.name); put("description", "x"); put("fields", JsonArray(p.fields)); put("configures", p.configures) } })) })
            parts == listOf("support-channels", "connections") && r.method == "GET" -> if (!viewerUp) problem(403, "forbidden", "no") else one(200, buildJsonObject { put("data", JsonArray(connections.values.toList())) })
            parts.size == 3 && parts[1] == "connections" && r.method == "PATCH" -> patch(parts[2], parse(r))
            parts.size == 3 && parts[1] == "connections" && r.method == "DELETE" -> delete(parts[2])
            parts.size == 4 && parts[3] == "test" && r.method == "POST" -> test(parts[2])
            else -> null
        }
    }

    private fun patch(id: String, body: JsonObject): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        Huma.problem(body, mapOf("name" to K.Opt(K.Str(max = 80)), "credentials" to K.Any))?.let { return problem(422, "validation_failed", it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val cur = connections[id] ?: return problem(404, "not_found", "Support channel not found")
        val p = providers.first { it.key == str(cur, "provider") }
        val input = (body["credentials"] as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.content.orEmpty() }
        val merged = LinkedHashMap<String, String>()
        for (f in p.fields) {
            val n = str(f, "name")!!
            var v = input[n].orEmpty().trim()
            if (v.isEmpty() && ((f["generated"] != null) || (f["discovered"] != null))) v = stored[id]!![n].orEmpty()
            if (v.isEmpty()) return problem(422, "validation_failed", "Provide every required credential.")
            merged[n] = v
        }
        if (merged["bot_token"] == badToken) return problem(422, "support_channel_failed", "Couldn't connect to the provider.")
        if (merged["bot_token"] == otherAccountToken) return problem(422, "validation_failed", "The credentials must belong to the same provider account.")
        val m = cur.toMutableMap()
        val name = str(body, "name")?.trim().orEmpty()
        if (name.isNotEmpty()) {
            if (name.codePointCount(0, name.length) > 64 || name.any { it == '<' || it == '>' } || "@" in name) return problem(422, "invalid_name", "Name contains characters that are not allowed.")
            m["name"] = JsonPrimitive(name.replace(Regex("\\s+"), " "))
        }
        stored[id] = merged
        connections[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), buildJsonObject { body["name"]?.let { put("name", it) }; put("credentials", "sent") })}"
        return one(200, connections[id]!!)
    }

    private fun test(id: String): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        val cur = connections[id] ?: return problem(404, "not_found", "Support channel not found")
        connections[id] = JsonObject(cur + ("health_checked_at" to JsonPrimitive("2026-02-01T00:00:00Z")) + ("health_status" to JsonPrimitive("healthy")))
        writes += "POST $id test"
        return one(200, connections[id]!!)
    }

    private fun delete(id: String): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        if (connections.remove(id) == null) return problem(404, "not_found", "Support channel not found")
        stored.remove(id); writes += "DELETE $id"
        return json(204, "")
    }

    fun bodyOf(prefix: String): JsonObject = Json.parseToJsonElement(writes.last { it.startsWith(prefix) }.substringAfter(' ').substringAfter(' ')).jsonObject
}
