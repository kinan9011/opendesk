package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The phone connections of the model server (`ChannelsServer`), written from `internal/phone/api.go`: providers 89 (viewer: `{data: [{key, name, fields: [{name, label, secret}], manual_webhook,
 * insight_cards}]}`), list 114 (viewer; `webhook_url` only for an admin), create 131 (admin **user**: `provider`, optional `name` of 80, `credentials`; `cleanCredentials` 587: **every** field of the descriptor, trimmed,
 * at most 500 **bytes**, else `422 "Provide every required credential."`; the provider validates them: `422 phone_credentials_refused`; one connection per provider: `409`; defaults `reuse_days` 7,
 * `assign_answered` false, `insight_cards` the provider's), update 201 (`name`, `reuse_days` 0..90, `assign_answered`, `insight_cards`, replacement `credentials`: every field again), test 327, rotate webhook 346
 * (only for a provider whose webhook is added by hand), delete 389 (204), `webhookURL` 601 (a manual provider's URL **ends with the webhook secret**), `view` 627.
 * A credential is held in [stored] only, never in an answer.
 */
class PhoneServer(private val server: ChannelsServer) {
    private class Provider(val key: String, val name: String, val fields: List<Triple<String, String, Boolean>>, val manual: Boolean, val insight: Boolean)
    private val providers = listOf(
        Provider("callco", "CallCo", listOf(Triple("api_id", "API ID", false), Triple("api_token", "API token", true)), manual = false, insight = true),
        Provider("handco", "HandCo", listOf(Triple("api_key", "API key", true)), manual = true, insight = false),
    )
    val connections = LinkedHashMap<String, JsonObject>()
    /** What the server stores as credentials (id to the map): never in an answer. */
    val stored = HashMap<String, Map<String, String>>()
    private val webhookSecrets = HashMap<String, String>()
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    /** Credentials the provider refuses (a value equal to this in any field). */
    @Volatile var refusedValue = "bad-token"
    @Volatile var healthAfterTest = "healthy"
    /** Whether a replacement of a manual provider's credentials gives it a new webhook secret (a provider whose `Validate` returns no account id). */
    @Volatile var rotatesOnReplace = true
    private var next = 0

    init { server.phoneHook = { r -> handle(r) } }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun one(code: Int, o: JsonObject) = json(code, Json.encodeToString(JsonObject.serializer(), o))
    private fun parse(r: RecordedRequest): JsonObject = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private val admin get() = server.role == "admin"
    private val viewerUp get() = server.role in listOf("viewer", "agent", "admin")

    private fun webhookUrl(id: String, provider: String): String {
        val base = "https://api.test/v1/phone/hooks/$provider/$id"
        return if (providers.first { it.key == provider }.manual) base + "/" + webhookSecrets[id] else base
    }

    private fun view(c: JsonObject): JsonObject {
        val id = str(c, "id")!!
        return if (admin) JsonObject(c + ("webhook_url" to JsonPrimitive(webhookUrl(id, str(c, "provider")!!)))) else c
    }

    fun seed(id: String, provider: String = "callco", name: String = "Main line", credentials: Map<String, String> = mapOf("api_id" to "id1", "api_token" to "tok1")): JsonObject {
        val c = buildJsonObject {
            put("id", id); put("provider", provider); put("name", name); put("account_name", "Acme account"); put("status", "connected"); put("last_error", "")
            put("health_status", "healthy"); put("health_detail", "Calls are sent to opendesk."); put("health_code", "receiving"); put("health_checked_at", JsonNull)
            put("reuse_days", 7); put("assign_answered", false); put("insight_cards", providers.first { it.key == provider }.insight); put("last_event_at", JsonNull); put("created_at", "2026-01-01T00:00:00Z")
        }
        connections[id] = c; stored[id] = credentials; webhookSecrets[id] = "whsec_$id"
        return c
    }

    private fun cleanCredentials(p: Provider, raw: JsonObject?): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        for ((name, _, _) in p.fields) {
            val v = (raw?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (v.isEmpty() || v.toByteArray(Charsets.UTF_8).size > 500) return null
            out[name] = v
        }
        return out
    }

    private fun nameProblem(raw: String): String? {
        val s = raw.trim().replace(Regex("\\s+"), " ")
        if (s.isEmpty()) return "Name is required."
        if (s.codePointCount(0, s.length) > 64) return "Name must be 64 characters or less."
        if (s.any { it == '<' || it == '>' || it == '`' || it == '\\' || it.isISOControl() } || "@" in s) return "Name contains characters that are not allowed."
        return null
    }

    private val credsSchema = K.Any
    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts.firstOrNull() != "phone") return null
        return when {
            parts == listOf("phone", "providers") && r.method == "GET" -> if (!viewerUp) problem(403, "forbidden", "no") else one(200, buildJsonObject { put("data", JsonArray(providers.map { p -> buildJsonObject {
                put("key", p.key); put("name", p.name); put("manual_webhook", p.manual); put("insight_cards", p.insight)
                put("fields", JsonArray(p.fields.map { (n, l, s) -> buildJsonObject { put("name", n); put("label", l); put("secret", s) } }))
            } })) })
            parts == listOf("phone", "connections") && r.method == "GET" -> if (!viewerUp) problem(403, "forbidden", "no") else one(200, buildJsonObject { put("data", JsonArray(connections.values.map { view(it) })) })
            parts == listOf("phone", "connections") && r.method == "POST" -> create(parse(r))
            parts.size == 3 && parts[1] == "connections" && r.method == "PATCH" -> patch(parts[2], parse(r))
            parts.size == 3 && parts[1] == "connections" && r.method == "DELETE" -> delete(parts[2])
            parts.size == 4 && parts[3] == "test" && r.method == "POST" -> test(parts[2])
            parts.size == 4 && parts[3] == "rotate-webhook" && r.method == "POST" -> rotate(parts[2])
            else -> null
        }
    }

    private fun create(body: JsonObject): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        Huma.problem(body, mapOf("provider" to K.Str(), "name" to K.Opt(K.Str(max = 80)), "credentials" to credsSchema))?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val p = providers.firstOrNull { it.key == str(body, "provider")?.trim() } ?: return invalid("Unknown phone provider.")
        val creds = cleanCredentials(p, body["credentials"] as? JsonObject) ?: return invalid("Provide every required credential.")
        if (creds.values.any { it == refusedValue }) return problem(422, "phone_credentials_refused", "The provider refused these credentials.")
        val name = str(body, "name")?.trim().orEmpty().let { if (it.isEmpty()) "Acme account" else { nameProblem(it)?.let { m -> return invalid(m) }; it.replace(Regex("\\s+"), " ") } }
        if (connections.values.any { str(it, "provider") == p.key }) return problem(409, "conflict", "This workspace is already connected to that provider.")
        val id = "pc${++next + 100}"
        seed(id, p.key, name, creds)
        writes += "POST connections ${Json.encodeToString(JsonObject.serializer(), JsonObject(body - "credentials"))}"
        return one(201, view(connections[id]!!))
    }

    private fun patch(id: String, body: JsonObject): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        Huma.problem(body, mapOf("name" to K.Opt(K.Str(max = 80)), "reuse_days" to K.Opt(K.Num(0, 90)), "assign_answered" to K.Opt(K.Bool), "insight_cards" to K.Opt(K.Bool), "credentials" to credsSchema))?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val cur = connections[id] ?: return problem(404, "not_found", "Phone connection not found")
        val m = cur.toMutableMap()
        str(body, "name")?.let { n -> nameProblem(n)?.let { return invalid(it) }; m["name"] = JsonPrimitive(n.trim().replace(Regex("\\s+"), " ")) }
        (body["reuse_days"] as? JsonPrimitive)?.let { m["reuse_days"] = it }
        (body["assign_answered"] as? JsonPrimitive)?.let { m["assign_answered"] = it }
        (body["insight_cards"] as? JsonPrimitive)?.let { m["insight_cards"] = it }
        (body["credentials"] as? JsonObject)?.let { c ->
            val p = providers.first { it.key == str(cur, "provider") }
            val creds = cleanCredentials(p, c) ?: return invalid("Provide every required credential.")
            if (creds.values.any { it == refusedValue }) return problem(422, "phone_credentials_refused", "The provider refused these credentials.")
            stored[id] = creds
            // `phone/api.go` 283-290: a provider whose webhook is added by hand keeps its address only when a stable account id confirms the same account; these providers (Placetel's `Validate`
            // returns none) give a new webhook secret on every replacement, and the address added at the provider stops accepting events.
            if (p.manual && rotatesOnReplace) webhookSecrets[id] = "whsec_replaced_${++next}"
        }
        connections[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), JsonObject((body - "credentials") + (if ("credentials" in body) mapOf("credentials" to JsonPrimitive("replaced")) else emptyMap())))}"
        return one(200, view(connections[id]!!))
    }

    private fun test(id: String): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        val cur = connections[id] ?: return problem(404, "not_found", "Phone connection not found")
        connections[id] = JsonObject(cur + ("health_status" to JsonPrimitive(healthAfterTest)) + ("health_code" to JsonPrimitive(if (healthAfterTest == "healthy") "receiving" else "credentials_refused")))
        writes += "POST $id test"
        return one(200, view(connections[id]!!))
    }

    private fun rotate(id: String): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        val cur = connections[id] ?: return problem(404, "not_found", "Phone connection not found")
        if (!providers.first { it.key == str(cur, "provider") }.manual) return invalid("opendesk registers this provider's webhook itself. Test the connection to repair it.")
        webhookSecrets[id] = "whsec_rotated_${++next}"
        writes += "POST $id rotate-webhook"
        return one(200, view(cur))
    }

    private fun delete(id: String): MockResponse {
        if (!admin) return problem(403, "forbidden", "no")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        if (connections.remove(id) == null) return problem(404, "not_found", "Phone connection not found")
        stored.remove(id); writes += "DELETE $id"
        return json(204, "")
    }

    fun bodyOf(prefix: String): JsonObject = Json.parseToJsonElement(writes.last { it.startsWith(prefix) }.substringAfter(' ').substringAfter(' ')).jsonObject
    fun urlOf(id: String) = webhookUrl(id, str(connections[id]!!, "provider")!!)
}
