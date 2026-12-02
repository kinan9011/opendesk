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
 * The routing rules of the model server (`ChannelsServer`), written from `internal/helpdesk/routing/api.go`: `routingRuleBody` 25 (huma: unknown key, types, `match` enum, at most 20 conditions
 * and 200 skill ids), `apply` 36 (name `cleanName` rules.go 165: collapsed, 1 to **80** characters, no `<` `>` or control; `team_id` must be a team of the workspace; a PATCH without `conditions` keeps them,
 * and a rule with none is refused: "a routing rule needs at least one condition"), list 120 (admin, not paged: `{"data": [...]}`), update 197, delete 244 (204), reorder 280 / `reorder` 318
 * (`ids` must name **every** rule of the workspace once: "ids must be routing rule ids", "ids must not repeat", "ids must list every routing rule of the workspace once"; the answer is the rules in the new order).
 */
class RoutingServer(private val server: ChannelsServer) {
    val rules = LinkedHashMap<String, JsonObject>()
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null

    init { server.routingHook = { r -> handle(r) } }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun one(code: Int, o: JsonObject) = json(code, Json.encodeToString(JsonObject.serializer(), o))
    private fun parse(r: RecordedRequest): JsonObject = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun seed(id: String, name: String, team: String = "team1", enabled: Boolean = true, match: String = "all", conditions: String = """[{"field":"subject","op":"contains","value":"refund"}]"""): JsonObject {
        val r = buildJsonObject {
            put("id", id); put("name", name); put("enabled", enabled); put("position", rules.size); put("run_count", 4); put("match", match)
            put("conditions", Json.parseToJsonElement(conditions)); put("team_id", team); put("skill_ids", JsonArray(emptyList())); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        rules[id] = r
        return r
    }

    private val schema: Map<String, K> = mapOf(
        "name" to K.Opt(K.Str(max = 200)), "enabled" to K.Opt(K.Bool), "match" to K.Opt(K.Str(enum = listOf("all", "any"))), "conditions" to K.Opt(K.Arr(20, K.Any)),
        "team_id" to K.Opt(K.Str()), "skill_ids" to K.Opt(K.Arr(200, K.Str())),
    )

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts.firstOrNull() != "routing-rules") return null
        if (server.role != "admin") return problem(403, "forbidden", "You don't have access.")
        return when {
            parts.size == 1 && r.method == "GET" -> one(200, buildJsonObject { put("data", JsonArray(rules.values.toList())) })
            parts == listOf("routing-rules", "reorder") && r.method == "POST" -> reorder(parse(r))
            parts.size == 2 && r.method == "PATCH" -> patch(parts[1], parse(r))
            parts.size == 2 && r.method == "DELETE" -> delete(parts[1])
            else -> null
        }
    }

    private fun patch(id: String, body: JsonObject): MockResponse {
        Huma.problem(body, schema)?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val cur = rules[id] ?: return problem(404, "not_found", "Routing rule not found")
        val m = cur.toMutableMap()
        str(body, "name")?.let { v ->
            val s = v.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            if (s.isEmpty()) return invalid("name is required")
            if (s.codePointCount(0, s.length) > 80) return invalid("name must be 80 characters or less")
            if (s.any { it == '<' || it == '>' || it.isISOControl() }) return invalid("name contains characters that are not allowed")
            m["name"] = JsonPrimitive(s)
        }
        (body["enabled"] as? JsonPrimitive)?.let { m["enabled"] = it }
        str(body, "match")?.let { m["match"] = JsonPrimitive(it) }
        str(body, "team_id")?.let { t -> if (t !in server.teams) return invalid("team is not in this workspace"); m["team_id"] = JsonPrimitive(t) }
        if (body["conditions"] is JsonArray) { if ((body["conditions"] as JsonArray).isEmpty()) return invalid("a routing rule needs at least one condition"); m["conditions"] = body["conditions"]!! }
        rules[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return one(200, rules[id]!!)
    }

    private fun delete(id: String): MockResponse {
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        if (rules.remove(id) == null) return problem(404, "not_found", "Routing rule not found")
        writes += "DELETE $id"
        return json(204, "")
    }

    private fun reorder(body: JsonObject): MockResponse {
        Huma.problem(body, mapOf("ids" to K.Arr(200, K.Str())))?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val ids = (body["ids"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: return invalid("required property ids is missing")
        if (ids.any { it.isBlank() }) return invalid("ids must be routing rule ids")
        if (ids.toSet().size != ids.size) return invalid("ids must not repeat")
        if (ids.size != rules.size || ids.any { it !in rules }) return invalid("ids must list every routing rule of the workspace once")
        val ordered = ids.mapIndexed { i, id -> id to JsonObject(rules[id]!! + ("position" to JsonPrimitive(i))) }
        rules.clear(); ordered.forEach { (id, r) -> rules[id] = r }
        writes += "REORDER ${ids.joinToString(",")}"
        return one(200, buildJsonObject { put("data", JsonArray(rules.values.toList())); put("next_cursor", JsonNull) })
    }

    fun bodyOf(prefix: String): JsonObject = Json.parseToJsonElement(writes.last { it.startsWith(prefix) }.substringAfter(' ').substringAfter(' ')).jsonObject
}
