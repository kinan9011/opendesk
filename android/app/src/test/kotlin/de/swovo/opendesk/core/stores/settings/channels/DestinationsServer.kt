package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.Huma
import de.swovo.opendesk.core.stores.settings.K
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The support channel destinations of the model server, written from the Go and NOT from the app's own rules: `internal/supportchannels/api.go` discovery 288 (admin USER, `502 support_channel_discovery_failed`,
 * `{data:[{id,name,kind?,available}]}`), list 368 (viewer), create 533 (`team_id` must be a PUBLIC team of the workspace: `404 Team`, `422 "Private teams cannot be mirrored to external channels."`; priority one of four;
 * `external_channel_id` trimmed and not empty; defaults `mode route, conditions [], mirror [customer_replies, agent_replies], ollie_summary true, ollie_warnings true, ollie_length standard, min_role agent, allowed [],
 * message_limit 3500, include_notes false`; `409 conflict` "That provider channel already has a destination." and, for a route, "Another route on this connection already has that team, priority and conditions." (`routing.go`
 * `checkRouteUnique` 155); a connection that is not the workspace's is `404 Support channel`), delete 630 (204, `404 Support channel destination`), change `ollie.go` 219 (`include_notes`, `mode`, `conditions` REPLACED whole,
 * `mirror` <= 5 of the five names in the option order with repeats dropped, `min_role`, `allowed_user_ids` <= 100 of agents, admins and owners (a NEW id that is not one is `422 "Everyone allowed must be an agent or admin of this
 * workspace."`; a listed id that no longer qualifies is dropped and an empty result is `422 "No one chosen is still an agent or admin of this workspace. Choose someone else."`), the Ollie keys with `cleanPersonality`
 * (controls but a newline dropped, no `<` `>`, <= 500 runes); after both: `min_role admin` with a non-empty STORED list is `422 "Choose admins only or a list of people, not both."`; no `message_limit`, `enabled`, team or priority).
 * It also answers the members and teams the pickers read. Every refusal of huma's schema is `422 validation_failed`.
 */
class DestinationsServer(desk: Desk) {
    @Volatile var role = "admin"
    /** An API key or an AI client's grant: `requireAdminUser` refuses it (`api.go` 704). */
    @Volatile var asKey = false
    val connections = mutableSetOf("c1", "c2")
    val found = mutableMapOf("c1" to mutableListOf(Triple("C100", "general", true), Triple("C200", "escalations", true)), "c2" to mutableListOf(Triple("C300", "ops", true)))
    @Volatile var discoveryFails = false
    /** A hostile or sloppy provider answer: rows that are not available and rows without an id (the real server filters them, `onboarding.go` 237). */
    @Volatile var hostileDiscovery = false
    @Volatile var failNext: Pair<Int, String>? = null
    val destinations = LinkedHashMap<String, JsonObject>()
    val members = LinkedHashMap<String, String>().apply { put("u1", "owner"); put("u2", "admin"); put("u3", "agent"); put("u4", "viewer") }
    val teams = LinkedHashMap<String, Boolean>().apply { put("t1", false); put("t2", false); put("t3", true) }
    /** `METHOD path body` of every write, in order. */
    val writes = mutableListOf<String>()
    private var next = 0

    init { desk.fallback { r -> handle(r) } }

    private fun problem(code: Int, kind: String, detail: String) = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    private fun invalid(detail: String) = problem(422, "validation_failed", detail)
    private fun one(code: Int, o: JsonObject) = json(code, Json.encodeToString(JsonObject.serializer(), o))
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private val adminUser get() = role == "admin" && !asKey

    private val createSchema = mapOf(
        "connection_id" to K.Str(), "team_id" to K.Str(), "priority" to K.Str(enum = listOf("low", "normal", "high", "urgent")), "external_channel_id" to K.Str(max = 200), "external_channel_name" to K.Str(max = 100),
        "include_notes" to K.Bool, "message_limit" to K.Num(500, 3500),
    ) + shared()
    private val patchSchema = mapOf("include_notes" to K.Bool) + shared()
    private fun shared(): Map<String, K> = mapOf(
        "mode" to K.Str(enum = listOf("route", "copy")), "conditions" to K.Arr(max = 10, of = K.Any), "mirror" to K.Arr(max = 5, of = K.Str()),
        "min_role" to K.Str(enum = listOf("agent", "admin")), "allowed_user_ids" to K.Arr(max = 100, of = K.Str()),
        "ollie_summary" to K.Bool, "ollie_warnings" to K.Bool, "ollie_personality" to K.Str(max = 500), "ollie_length" to K.Str(enum = listOf("brief", "standard", "detailed")),
    )
    private val mirrorOptions = listOf("customer_replies", "agent_replies", "status_changes", "assignee_changes", "priority_changes")

    private fun strings(a: JsonElement?): List<String> = (a as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }
    private fun flag(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.booleanOrNull

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        return when {
            parts == listOf("members") && r.method == "GET" -> one(200, buildJsonObject { put("data", JsonArray(members.map { (id, rl) -> buildJsonObject { put("user", buildJsonObject { put("id", id); put("name", "Person $id"); put("email", "$id@acme.test") }); put("role", rl) } })); put("next_cursor", JsonNull) })
            parts == listOf("teams") && r.method == "GET" -> one(200, buildJsonObject { put("data", JsonArray(teams.map { (id, priv) -> buildJsonObject { put("id", id); put("name", "Team $id"); put("private", priv); put("member_ids", JsonArray(emptyList())) } })); put("next_cursor", JsonNull) })
            parts.firstOrNull() != "support-channels" -> null
            parts.size == 4 && parts[1] == "connections" && parts[3] == "destinations" && r.method == "GET" -> discover(parts[2])
            parts == listOf("support-channels", "destinations") && r.method == "GET" -> if (role == "viewer" || role == "agent" || role == "admin") one(200, buildJsonObject { put("data", JsonArray(destinations.values.toList())) }) else problem(403, "forbidden", "no")
            parts == listOf("support-channels", "destinations") && r.method == "POST" -> create(r)
            parts.size == 3 && parts[1] == "destinations" && r.method == "PATCH" -> patch(parts[2], r)
            parts.size == 3 && parts[1] == "destinations" && r.method == "DELETE" -> delete(parts[2], r)
            else -> null
        }
    }

    private fun discover(id: String): MockResponse {
        if (!adminUser) return problem(403, "forbidden", "no")
        if (id !in connections) return problem(404, "not_found", "Support channel not found")
        if (discoveryFails) return problem(502, "support_channel_discovery_failed", "Couldn't load channels from the provider.")
        val rows = found[id].orEmpty().map { (cid, name, ok) -> buildJsonObject { put("id", cid); put("name", name); put("kind", "channel"); put("available", ok) } }.toMutableList()
        if (hostileDiscovery) { rows += buildJsonObject { put("id", "CGONE"); put("name", "archived"); put("available", false) }; rows += buildJsonObject { put("id", ""); put("name", "no id"); put("available", true) } }
        return one(200, buildJsonObject { put("data", JsonArray(rows)) })
    }

    /** The Ollie, routing and access inputs, applied to [d] as `OllieInput.apply`, `RoutingInput.apply`, `AccessInput.apply` do; a refusal is the answer. */
    private fun apply(body: JsonObject, d: MutableMap<String, JsonElement>, creating: Boolean): MockResponse? {
        body["ollie_summary"]?.let { d["ollie_summary"] = it }
        body["ollie_warnings"]?.let { d["ollie_warnings"] = it }
        str(body, "ollie_personality")?.let { raw ->
            val s = raw.trim().filter { it == '\n' || !it.isISOControl() }
            if (s.any { it == '<' || it == '>' }) return invalid("The personality can't contain < or >.")
            if (s.codePointCount(0, s.length) > 500) return invalid("The personality must be 500 characters or less.")
            d["ollie_personality"] = JsonPrimitive(s)
        }
        body["ollie_length"]?.let { d["ollie_length"] = it }
        body["mode"]?.let { d["mode"] = it }
        body["conditions"]?.let { d["conditions"] = it }
        body["mirror"]?.let { m ->
            val given = strings(m)
            if (given.any { it !in mirrorOptions }) return invalid("mirror takes only ${mirrorOptions.joinToString(", ")}.")
            d["mirror"] = JsonArray(mirrorOptions.filter { it in given }.map { JsonPrimitive(it) })
        }
        val previous = strings(d["allowed_user_ids"])
        body["min_role"]?.let { d["min_role"] = it }
        body["allowed_user_ids"]?.let { a ->
            val list = strings(a).distinct()
            if (list.size > 100) return invalid("Choose at most 100 people.")
            var kept = list
            if (list.isNotEmpty()) {
                kept = list.filter { members[it] in listOf("owner", "admin", "agent") }
                val dropped = list - kept.toSet()
                // A listed id that no longer qualifies is dropped; a NEW one that does not is refused.
                if (dropped.any { it !in previous }) return invalid("Everyone allowed must be an agent or admin of this workspace.")
                if (kept.isEmpty()) return invalid("No one chosen is still an agent or admin of this workspace. Choose someone else.")
            }
            d["allowed_user_ids"] = JsonArray(kept.map { JsonPrimitive(it) })
        }
        if ((body.containsKey("min_role") || body.containsKey("allowed_user_ids")) && str(d.toMap().let { JsonObject(it) }, "min_role") == "admin" && strings(d["allowed_user_ids"]).isNotEmpty()) return invalid("Choose admins only or a list of people, not both.")
        return null
    }

    private fun routeConflict(d: Map<String, JsonElement>, exceptId: String?): MockResponse? {
        if ((d["mode"] as JsonPrimitive).content != "route") return null
        for ((id, o) in destinations) {
            if (id == exceptId || str(o, "connection_id") != (d["connection_id"] as JsonPrimitive).content || str(o, "mode") != "route") continue
            if (o["team_id"] == d["team_id"] && o["priority"] == d["priority"] && o["conditions"] == d["conditions"]) return problem(409, "conflict", "Another route on this connection already has that team, priority and conditions.")
        }
        return null
    }

    private fun create(r: RecordedRequest): MockResponse {
        if (!adminUser) return problem(403, "forbidden", "no")
        val body = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject
        Huma.problem(body, createSchema)?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val connection = str(body, "connection_id") ?: return invalid("expected required property connection_id")
        val team = str(body, "team_id")
        if (team != null) {
            val priv = teams[team] ?: return problem(404, "not_found", "Team not found")
            if (priv) return invalid("Private teams cannot be mirrored to external channels.")
        }
        val priority = str(body, "priority")
        val channel = str(body, "external_channel_id")?.trim().orEmpty()
        if (channel.isEmpty()) return invalid("Enter the provider channel ID.")
        val d = LinkedHashMap<String, JsonElement>()
        d["id"] = JsonPrimitive("d${++next}"); d["connection_id"] = JsonPrimitive(connection)
        d["team_id"] = team?.let { JsonPrimitive(it) } ?: JsonNull; d["priority"] = priority?.let { JsonPrimitive(it) } ?: JsonNull
        d["external_channel_id"] = JsonPrimitive(channel); d["external_channel_name"] = JsonPrimitive(str(body, "external_channel_name").orEmpty().trim())
        d["enabled"] = JsonPrimitive(true); d["include_notes"] = JsonPrimitive(flag(body, "include_notes") ?: false); d["message_limit"] = JsonPrimitive(3500)
        d["mode"] = JsonPrimitive("route"); d["conditions"] = JsonArray(emptyList()); d["mirror"] = JsonArray(listOf(JsonPrimitive("customer_replies"), JsonPrimitive("agent_replies")))
        d["ollie_summary"] = JsonPrimitive(true); d["ollie_warnings"] = JsonPrimitive(true); d["ollie_personality"] = JsonPrimitive(""); d["ollie_length"] = JsonPrimitive("standard")
        d["min_role"] = JsonPrimitive("agent"); d["allowed_user_ids"] = JsonArray(emptyList()); d["created_at"] = JsonPrimitive("2026-01-01T00:00:00Z")
        body["message_limit"]?.let { d["message_limit"] = it }
        apply(body, d, creating = true)?.let { return it }
        routeConflict(d, null)?.let { return it }
        if (destinations.values.any { str(it, "connection_id") == connection && str(it, "external_channel_id") == channel }) return problem(409, "conflict", "That provider channel already has a destination.")
        if (connection !in connections) return problem(404, "not_found", "Support channel not found")
        val out = JsonObject(d)
        destinations[(d["id"] as JsonPrimitive).content] = out
        writes += "POST destinations ${r.bodyText}"
        return one(201, out)
    }

    private fun patch(id: String, r: RecordedRequest): MockResponse {
        if (!adminUser) return problem(403, "forbidden", "no")
        val body = Json.parseToJsonElement(r.bodyText.ifBlank { "{}" }).jsonObject
        Huma.problem(body, patchSchema)?.let { return invalid(it) }
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        val cur = destinations[id] ?: return problem(404, "not_found", "Support channel destination not found")
        val d = LinkedHashMap(cur)
        apply(body, d, creating = false)?.let { return it }
        body["include_notes"]?.let { d["include_notes"] = it }
        if (body.containsKey("mode") || body.containsKey("conditions")) routeConflict(d, id)?.let { return it }
        val out = JsonObject(d)
        destinations[id] = out
        writes += "PATCH destinations/$id ${r.bodyText}"
        return one(200, out)
    }

    private fun delete(id: String, r: RecordedRequest): MockResponse {
        if (!adminUser) return problem(403, "forbidden", "no")
        failNext?.let { failNext = null; return problem(it.first, it.second, "failed") }
        if (destinations.remove(id) == null) return problem(404, "not_found", "Support channel destination not found")
        writes += "DELETE destinations/$id"
        return json(204, "")
    }

    /** A destination stored by the test (the server's shape, the defaults of a create). */
    fun seed(id: String, connection: String = "c1", channel: String = "C100", name: String = "general", team: String? = null, priority: String? = null, conditions: Int = 0, minRole: String = "agent", allowed: List<String> = emptyList()): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("connection_id", connection); put("team_id", team?.let { JsonPrimitive(it) } ?: JsonNull); put("priority", priority?.let { JsonPrimitive(it) } ?: JsonNull)
            put("external_channel_id", channel); put("external_channel_name", name); put("enabled", true); put("include_notes", false); put("message_limit", 3500); put("mode", "route")
            put("conditions", JsonArray((1..conditions).map { i -> buildJsonObject { put("field", "tag"); put("op", "equals"); put("value", "t$i") } }))
            put("mirror", JsonArray(listOf(JsonPrimitive("customer_replies"), JsonPrimitive("agent_replies"))))
            put("ollie_summary", true); put("ollie_warnings", true); put("ollie_personality", ""); put("ollie_length", "standard"); put("min_role", minRole); put("allowed_user_ids", JsonArray(allowed.map { JsonPrimitive(it) }))
            put("created_at", "2026-01-01T00:00:00Z")
        }
        destinations[id] = o
        return o
    }

    fun bodyOf(prefix: String): JsonObject = Json.parseToJsonElement(writes.last { it.startsWith(prefix) }.substringAfter(' ').substringAfter(' ')).jsonObject
}
