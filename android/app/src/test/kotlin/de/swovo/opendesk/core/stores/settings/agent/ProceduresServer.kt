package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.Huma
import de.swovo.opendesk.core.stores.settings.K
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The procedures of the model server, written from `internal/ai/procedures.go`: list 115 (admin for reads too, `{data}` oldest first, not paged), create 129 / `createProcedure` 119 (huma `ProcedureInput` 53: name 400,
 * when 1200, instructions 32000, enabled, channels <= 2, bot_ids <= 50; then `cleanProcedureName` 215 (controls and format characters become spaces, 1..80), `cleanProcedureWhen` 227 (one line, 3..300),
 * `cleanProcedureInstructions` 238 (tab and newline kept, 1..8000), `cleanProcedureChannels` 258 (chat and email once each, in that order; anything else `422`), `cleanProcedureBots` 272 (every id a bot of the
 * workspace; repeats dropped); `enabled` true, channels chat+email and bot_ids [] when left out; at most 50: `422 limit_reached`), update 160, delete 177 (204). The rules are this model's own copy.
 */
class ProceduresServer(desk: Desk) {
    @Volatile var role = "admin"
    val procedures = LinkedHashMap<String, JsonObject>()
    /** The ids of the workspace's bots (`GET /v1/bots` answers them for the store's own bots read). */
    val bots = linkedMapOf("b1" to "Ollie", "b2" to "Support")
    @Volatile var botsFail = false
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    @Volatile var delayMs = 0L
    private var next = 100

    init { desk.fallback { r -> handle(r) } }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun rune(s: String) = s.codePointCount(0, s.length)

    fun seed(id: String, name: String, whenLine: String = "A customer asks for a refund", instructions: String = "Ask for the order number.", enabled: Boolean = true, channels: List<String> = listOf("chat", "email"), botIds: List<String> = emptyList()): JsonObject {
        val o = buildJsonObject {
            put("id", id); put("name", name); put("when", whenLine); put("instructions", instructions); put("enabled", enabled); put("channels", JsonArray(channels.map { JsonPrimitive(it) }))
            put("bot_ids", JsonArray(botIds.map { JsonPrimitive(it) })); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z"); put("updated_by", JsonNull)
        }
        procedures[id] = o
        return o
    }

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts == listOf("bots") && r.method == "GET") {
            if (botsFail) return Answers.problem(500, "internal", "boom")
            return Answers.one(200, buildJsonObject { put("data", JsonArray(bots.map { (id, name) -> buildJsonObject { put("id", id); put("name", name) } })) })
        }
        if (parts.size < 3 || parts[0] != "ai" || parts[1] != "procedures") return if (parts == listOf("ai", "procedures")) route(r, emptyList()) else null
        return route(r, parts.drop(2))
    }

    private fun route(r: RecordedRequest, tail: List<String>): MockResponse? {
        if (role != "admin") return Answers.forbidden()
        return when {
            tail.isEmpty() && r.method == "GET" -> Answers.one(200, buildJsonObject { put("data", JsonArray(procedures.values.toList())) })
            tail.isEmpty() && r.method == "POST" -> create(Answers.parse(r.bodyText))
            tail.size == 1 && r.method == "GET" -> procedures[tail[0]]?.let { Answers.one(200, it) } ?: Answers.notFound("Procedure")
            tail.size == 1 && r.method == "PATCH" -> update(tail[0], Answers.parse(r.bodyText))
            tail.size == 1 && r.method == "DELETE" -> delete(tail[0])
            else -> null
        }
    }

    private fun mapToSpace(s: String) = s.map { if (Character.getType(it) == Character.CONTROL.toInt() || Character.getType(it) == Character.FORMAT.toInt()) ' ' else it }.joinToString("")
    private fun name(raw: String): Pair<String?, String> { val n = mapToSpace(raw).split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" "); return if (n.isEmpty() || rune(n) > 80) null to "name must be 1 to 80 characters" else n to "" }
    private fun whenLine(raw: String): Pair<String?, String> {
        val n = raw.split(Regex("[\\s\\p{Cc}\\p{Cf}]+")).filter { it.isNotEmpty() }.joinToString(" ")
        return if (rune(n) < 3 || rune(n) > 300) null to "when must be 3 to 300 characters" else n to ""
    }
    private fun instructions(raw: String): Pair<String?, String> {
        val kept = raw.replace("\r\n", "\n").filter { it == '\n' || it == '\t' || (Character.getType(it) != Character.CONTROL.toInt() && (Character.getType(it) != Character.FORMAT.toInt() || it == '‍')) }.trim()
        return if (kept.isEmpty() || rune(kept) > 8000) null to "instructions must be 1 to 8000 characters" else kept to ""
    }
    private fun channels(raw: List<String>): Pair<List<String>?, String> {
        if (raw.any { it != "chat" && it != "email" }) return null to "channels may be chat and email"
        return listOf("chat", "email").filter { it in raw } to ""
    }
    private fun botIds(raw: List<String>): Pair<List<String>?, String> {
        val out = raw.distinct()
        return if (out.any { it !in bots }) null to "bot_ids must be bots of this workspace" else out to ""
    }

    private val schema = mapOf("name" to K.Str(max = 400), "when" to K.Str(max = 1200), "instructions" to K.Str(max = 32000), "enabled" to K.Opt(K.Bool), "channels" to K.Opt(K.Arr(2, K.Str())), "bot_ids" to K.Opt(K.Arr(50, K.Str())))
    private val patchSchema = schema.mapValues { (k, v) -> if (v is K.Opt) v else K.Opt(v) }

    private fun create(body: JsonObject): MockResponse {
        Huma.problem(body, schema)?.let { return Answers.invalid(it) }
        for (k in listOf("name", "when", "instructions")) if (k !in body) return Answers.invalid("expected required property $k to be present")
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val n = name(str(body, "name")!!).let { it.first ?: return Answers.invalid(it.second) }
        val w = whenLine(str(body, "when")!!).let { it.first ?: return Answers.invalid(it.second) }
        val i = instructions(str(body, "instructions")!!).let { it.first ?: return Answers.invalid(it.second) }
        val ch = (body["channels"] as? JsonArray)?.let { a -> channels(a.map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) } } ?: listOf("chat", "email")
        val bi = (body["bot_ids"] as? JsonArray)?.let { a -> botIds(a.map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) } } ?: emptyList()
        if (procedures.size >= 50) return Answers.problem(422, "limit_reached", "A workspace can have at most 50 procedures.")
        val id = "p${++next}"
        val enabled = (body["enabled"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull ?: true
        val o = seed(id, n, w, i, enabled, ch, bi)
        writes += "POST ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(201, o)
    }

    private fun update(id: String, body: JsonObject): MockResponse {
        Huma.problem(body, patchSchema)?.let { return Answers.invalid(it) }
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val cur = procedures[id] ?: return Answers.notFound("Procedure")
        val m = cur.toMutableMap()
        str(body, "name")?.let { m["name"] = JsonPrimitive(name(it).let { p -> p.first ?: return Answers.invalid(p.second) }) }
        str(body, "when")?.let { m["when"] = JsonPrimitive(whenLine(it).let { p -> p.first ?: return Answers.invalid(p.second) }) }
        str(body, "instructions")?.let { m["instructions"] = JsonPrimitive(instructions(it).let { p -> p.first ?: return Answers.invalid(p.second) }) }
        (body["enabled"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { m["enabled"] = it }
        (body["channels"] as? JsonArray)?.let { a -> m["channels"] = JsonArray(channels(a.map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) }.map { JsonPrimitive(it) }) }
        (body["bot_ids"] as? JsonArray)?.let { a -> m["bot_ids"] = JsonArray(botIds(a.map { (it as JsonPrimitive).content }).let { it.first ?: return Answers.invalid(it.second) }.map { JsonPrimitive(it) }) }
        procedures[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(200, procedures.getValue(id))
    }

    private fun delete(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (procedures.remove(id) == null) return Answers.notFound("Procedure")
        writes += "DELETE $id"
        return Answers.empty204()
    }

    fun bodyOf(prefix: String): JsonObject = Answers.parse(writes.last { it.startsWith(prefix) }.substringAfter(' ').let { if (prefix.startsWith("PATCH")) it.substringAfter(' ') else it })
}
