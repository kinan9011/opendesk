package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.bodyText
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
import kotlinx.serialization.json.put
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest

/**
 * The bots of the model server, written from `internal/ai/bots/api.go` and `bots.go` and NOT from the app's own rules (every cleaner below is its own copy):
 * list 112 (viewer, `{data}` in position order, the default first among equals), create 151 / `create` 322 (admin; `BotInput` huma 55: name 200, role 400, language 40; then `cleanName` 460: the workspace name
 * rule and 40 characters, `plainText` 430 for the role (60), `cleanLanguage` 475, `lookFor` 80 over `ParseLook` look.go 213, `PersonalityPatch.Apply` 490; 50 bots at most: `422 limit_reached`), update 164 / 380 (name, role,
 * language, look replaced whole, personality keys merged), delete 184 / 460 (`409 bot_is_default`, `409 bot_in_use` with the names of what still answers in its detail, `204`), duplicate 200 / 521 ("<name> copy", right
 * after the original, never the default), default 217 / 569, reorder 234 / 606 (`ids` must be every bot once: "ids must list every bot of the workspace once").
 */
class BotsServer(desk: Desk) {
    @Volatile var role = "admin"
    val bots = LinkedHashMap<String, JsonObject>()
    val writes = mutableListOf<String>()
    @Volatile var failNext: Pair<Int, String>? = null
    /** How long a create or a duplicate takes (a second tap is looked at while the first is out). */
    @Volatile var delayMs = 0L
    /** What still answers as a bot (id to the names the server's detail lists): a delete is refused with `bot_in_use` and these words. */
    val inUse = HashMap<String, String>()
    private var next = 100

    init { desk.fallback { r -> handle(r) } }

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun rune(s: String) = s.codePointCount(0, s.length)
    private fun parse(r: RecordedRequest) = Answers.parse(r.bodyText)

    private val ollie = Json.parseToJsonElement("""{"kind":"built","shape":"blob","fill":{"type":"gradient","color":"#c9bcff","to":"#4a2bc4"},"eyes":"pills","mouth":"none","accessory":"none","accent":"#f59e0b","blush":false,"background":"none","emoji":""}""").let { it as JsonObject }
    private val defaultPersonality = Json.parseToJsonElement("""{"tone":"friendly","custom_tone":"","instructions":"","reply_length":"short","emoji":"none","greeting":"","handoff_message":"","blocked_topics":[],"sign_off":""}""") as JsonObject

    fun seed(id: String, name: String, isDefault: Boolean = false, look: JsonObject = ollie, personality: JsonObject = defaultPersonality, role: String = "", language: String = "", usage: JsonObject = emptyUsage(), hasImage: Boolean = false): JsonObject {
        val b = buildJsonObject {
            put("id", id); put("name", name); put("role", role); put("language", language); put("look", look); put("image_url", if (hasImage) JsonPrimitive("https://api.example/v1/public/bots/$id/image.png") else JsonNull); put("avatar_url", "https://api.example/v1/public/bots/$id/avatar.png?v=00000000")
            put("personality", personality); put("is_default", isDefault); put("position", bots.size); put("usage", usage); put("created_at", "2026-01-01T00:00:00Z"); put("updated_at", "2026-01-01T00:00:00Z")
        }
        bots[id] = b
        return b
    }

    fun emptyUsage() = buildJsonObject { put("widgets", JsonArray(emptyList())); put("mailboxes", JsonArray(emptyList())); put("api_keys", JsonArray(emptyList())) }

    private fun ordered(): List<JsonObject> = bots.values.sortedWith(compareBy<JsonObject> { (it["position"] as JsonPrimitive).content.toInt() }.thenByDescending { (it["is_default"] as JsonPrimitive).booleanOrNull == true })

    private fun handle(r: RecordedRequest): MockResponse? {
        val parts = r.url.encodedPath.removePrefix("/v1/").split('/')
        if (parts.firstOrNull() != "bots") return null
        if (r.method != "GET" && role != "admin") return Answers.forbidden()
        return when {
            parts.size == 1 && r.method == "GET" -> Answers.one(200, buildJsonObject { put("data", JsonArray(ordered())) })
            parts.size == 1 && r.method == "POST" -> create(parse(r))
            parts == listOf("bots", "reorder") && r.method == "POST" -> reorder(parse(r))
            parts.size == 2 && r.method == "GET" -> bots[parts[1]]?.let { Answers.one(200, it) } ?: Answers.notFound("Bot")
            parts.size == 2 && r.method == "PATCH" -> update(parts[1], parse(r))
            parts.size == 2 && r.method == "DELETE" -> delete(parts[1])
            parts.size == 3 && parts[2] == "duplicate" && r.method == "POST" -> duplicate(parts[1])
            parts.size == 3 && parts[2] == "default" && r.method == "POST" -> makeDefault(parts[1])
            else -> null
        }
    }

    // ---- the server's own rules (bots.go) ----

    private fun cleanName(s: String): Pair<String?, String?> {
        val n = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return when {
            n.isEmpty() -> null to "name is required"
            n.any { it == '<' || it == '>' || it == '`' || Character.getType(it) == Character.CONTROL.toInt() } -> null to "name contains characters that are not allowed"
            rune(n) > 40 -> null to "name must be 40 characters or less"
            else -> n to null
        }
    }

    private fun plainText(field: String, raw: String, max: Int, multiline: Boolean): Pair<String?, String?> {
        var s = raw.replace("\r\n", "\n")
        s = if (multiline) s.trim().split("\n").joinToString("\n") { it.trimEnd(' ', '\t') } else s.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (rune(s) > max) return null to "$field must be $max characters or less"
        if ('<' in s || '>' in s) return null to "$field cannot contain < or >"
        for (c in s.codePoints().toArray()) {
            val control = Character.getType(c) == Character.CONTROL.toInt() && !(multiline && c == 10)
            val format = Character.getType(c) == Character.FORMAT.toInt() && c != 0x200D
            if (control || format) return null to "$field contains characters that are not allowed"
        }
        return s to null
    }

    private fun instructions(raw: String): Pair<String?, String?> {
        val s = raw.replace("\r\n", "\n").trim()
        if (rune(s) > 4000) return null to "personality.instructions must be 4000 characters or less"
        for (c in s.codePoints().toArray()) {
            val control = Character.getType(c) == Character.CONTROL.toInt() && c != 10 && c != 9
            val format = Character.getType(c) == Character.FORMAT.toInt() && c != 0x200D
            if (control || format) return null to "personality.instructions contains characters that are not allowed"
        }
        return s to null
    }

    private val persSchema: Map<String, K> = mapOf(
        "tone" to K.Opt(K.Str(enum = listOf("friendly", "professional", "playful", "concise", "warm", "custom"))), "custom_tone" to K.Opt(K.Str(max = 1000)), "instructions" to K.Opt(K.Str(max = 8000)),
        "reply_length" to K.Opt(K.Str(enum = listOf("short", "medium", "detailed"))), "emoji" to K.Opt(K.Str(enum = listOf("none", "some", "lots"))), "greeting" to K.Opt(K.Str(max = 1000)),
        "handoff_message" to K.Opt(K.Str(max = 1000)), "blocked_topics" to K.Opt(K.Arr(40, K.Str())), "sign_off" to K.Opt(K.Str(max = 1000)),
    )

    private fun applyPersonality(cur: JsonObject, patch: JsonObject): Pair<JsonObject?, String?> {
        val m = cur.toMutableMap()
        for ((key, value) in patch) {
            if (value is JsonNull) continue
            when (key) {
                "tone", "reply_length", "emoji" -> m[key] = value
                "custom_tone" -> m[key] = JsonPrimitive(plainText("personality.custom_tone", (value as JsonPrimitive).content, 200, false).let { it.first ?: return null to it.second })
                "instructions" -> m[key] = JsonPrimitive(instructions((value as JsonPrimitive).content).let { it.first ?: return null to it.second })
                "greeting" -> m[key] = JsonPrimitive(plainText("personality.greeting", (value as JsonPrimitive).content, 300, true).let { it.first ?: return null to it.second })
                "handoff_message" -> m[key] = JsonPrimitive(plainText("personality.handoff_message", (value as JsonPrimitive).content, 300, true).let { it.first ?: return null to it.second })
                "sign_off" -> m[key] = JsonPrimitive(plainText("personality.sign_off", (value as JsonPrimitive).content, 200, true).let { it.first ?: return null to it.second })
                "blocked_topics" -> {
                    val out = mutableListOf<String>()
                    for (t in value as JsonArray) {
                        val c = plainText("personality.blocked_topics", (t as JsonPrimitive).content, 100, false).let { it.first ?: return null to it.second }
                        if (rune(c) < 2) return null to "each blocked topic must be 2 to 100 characters"
                        if (out.none { it.equals(c, ignoreCase = true) }) out += c
                    }
                    if (out.size > 20) return null to "at most 20 blocked topics"
                    m[key] = JsonArray(out.map { JsonPrimitive(it) })
                }
            }
        }
        if (str(JsonObject(m), "tone") == "custom" && str(JsonObject(m), "custom_tone").isNullOrEmpty()) return null to "personality.custom_tone is required when the tone is custom"
        return JsonObject(m) to null
    }

    private val kinds = listOf("built", "emoji", "image"); private val shapes = listOf("blob", "circle", "rounded", "squircle", "hexagon", "cloud")
    private val eyes = listOf("dots", "ovals", "pills", "happy", "sleepy", "sparkle", "wink", "glasses", "star"); private val mouths = listOf("none", "smile", "grin", "open", "cat", "flat", "tongue", "smirk", "tiny")
    private val accessories = listOf("none", "antenna", "headphones", "bow", "cap", "halo", "sprout", "crown"); private val backgrounds = listOf("none", "soft", "ring")
    private val hex = Regex("^#[0-9a-fA-F]{6}$")

    /** `ParseLook` look.go 213: exactly the ten keys, each from its list, colours `#rrggbb`; an image look needs a picture (none is ever uploaded here). */
    /** `IsEmoji` look.go 93: at most 32 bytes and 10 code points, every one a pictograph or a modifier (a joiner, a variation selector, a keycap, a tag, a digit, `#`, `*`), with at least one pictograph or a keycap. */
    private fun isEmoji(s: String): Boolean {
        if (s.isEmpty() || s.toByteArray(Charsets.UTF_8).size > 32 || s.codePointCount(0, s.length) > 10) return false
        var pict = false
        for (c in s.codePoints().toArray()) {
            val p = c in 0x1f000..0x1faff || c in 0x2600..0x27bf || c in 0x2300..0x23ff || c in 0x2b00..0x2bff || c in 0x2190..0x21ff || c in 0x25a0..0x25ff ||
                c == 0x3030 || c == 0x303d || c == 0x3297 || c == 0x3299 || c == 0xa9 || c == 0xae || c == 0x203c || c == 0x2049 || c == 0x2122 || c == 0x2139 || c == 0x24c2
            val mod = c == 0x200d || c == 0xfe0f || c == 0x20e3 || c in 0xe0020..0xe007f || c in 0x30..0x39 || c == 0x23 || c == 0x2a
            if (!p && !mod) return false
            pict = pict || p || c == 0x20e3
        }
        return pict
    }

    private fun lookProblem(e: JsonElement?, hasImage: Boolean): String? {
        val o = e as? JsonObject ?: return "look must be an object"
        val keys = listOf("kind", "shape", "fill", "eyes", "mouth", "accessory", "accent", "blush", "background", "emoji")
        o.keys.firstOrNull { it !in keys }?.let { return "look.$it is not a look setting" }
        keys.firstOrNull { it !in o }?.let { return "look.$it is required" }
        fun inList(k: String, l: List<String>) = str(o, k) in l
        if (!inList("kind", kinds)) return "look.kind must be built, emoji or image"
        if (!inList("shape", shapes)) return "look.shape is not a shape"
        if (!inList("eyes", eyes)) return "look.eyes is not an eye style"
        if (!inList("mouth", mouths)) return "look.mouth is not a mouth style"
        if (!inList("accessory", accessories)) return "look.accessory is not an accessory"
        if (!inList("background", backgrounds)) return "look.background must be none, soft or ring"
        if ((o["blush"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == null) return "look.blush must be true or false"
        if (str(o, "accent")?.matches(hex) != true) return "look.accent must be a #rrggbb colour"
        val f = o["fill"] as? JsonObject ?: return "look.fill must be an object"
        f.keys.firstOrNull { it !in listOf("type", "color", "to") }?.let { return "look.fill.$it is not a fill setting" }
        if (str(f, "type") != "solid" && str(f, "type") != "gradient") return "look.fill.type must be solid or gradient"
        if (str(f, "color")?.matches(hex) != true) return "look.fill.color must be a #rrggbb colour"
        if (str(f, "to")?.matches(hex) != true) return "look.fill.to must be a #rrggbb colour"
        val emoji = str(o, "emoji") ?: return "look.emoji must be one emoji"
        if (emoji != "" && !isEmoji(emoji)) return "look.emoji must be one emoji"
        if (str(o, "kind") == "emoji" && emoji == "") return "look.emoji is required for an emoji look"
        if (str(o, "kind") == "image" && !hasImage) return "look.kind image needs an uploaded picture: PUT /v1/bots/{id}/image"
        return null
    }

    private fun lowercased(look: JsonObject): JsonObject {
        val f = look["fill"] as JsonObject
        return JsonObject(look + mapOf("accent" to JsonPrimitive(str(look, "accent")!!.lowercase()), "fill" to JsonObject(f + mapOf("color" to JsonPrimitive(str(f, "color")!!.lowercase()), "to" to JsonPrimitive(str(f, "to")!!.lowercase())))))
    }

    // ---- routes ----

    private val inputSchema: Map<String, K> = mapOf("name" to K.Str(max = 200), "role" to K.Opt(K.Str(max = 400)), "language" to K.Opt(K.Str(max = 40)), "look" to K.Any, "personality" to K.Opt(K.Obj(persSchema)))
    private val patchSchema: Map<String, K> = inputSchema + mapOf("name" to K.Opt(K.Str(max = 200)))

    private fun create(body: JsonObject): MockResponse {
        Huma.problem(body, inputSchema)?.let { return Answers.invalid(it) }
        if ("name" !in body) return Answers.invalid("expected required property name to be present")
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val name = cleanName(str(body, "name")!!).let { it.first ?: return Answers.invalid(it.second!!) }
        val role = str(body, "role")?.let { plainText("role", it, 60, false).let { p -> p.first ?: return Answers.invalid(p.second!!) } } ?: ""
        val language = str(body, "language")?.let { l -> l.trim().also { if (it.isNotEmpty() && !it.matches(Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}$"))) return Answers.invalid("language must be a BCP 47 tag like en, de or pt-BR, or empty") } } ?: ""
        val look = if (body["look"] == null || body["look"] is JsonNull) ollie else { lookProblem(body["look"], hasImage = false)?.let { return Answers.invalid(it) }; lowercased(body["look"] as JsonObject) }
        val personality = (body["personality"] as? JsonObject)?.let { applyPersonality(defaultPersonality, it).let { p -> p.first ?: return Answers.invalid(p.second!!) } } ?: defaultPersonality
        if (bots.size >= 50) return Answers.problem(422, "limit_reached", "A workspace can have at most 50 bots.")
        val id = "b${++next}"
        val b = seed(id, name, false, look, personality, role, language)
        bots[id] = JsonObject(b + ("position" to JsonPrimitive((bots.values.maxOf { (it["position"] as JsonPrimitive).content.toInt() }) + 1)))
        writes += "POST /v1/bots ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(201, bots.getValue(id))
    }

    private fun update(id: String, body: JsonObject): MockResponse {
        Huma.problem(body, patchSchema)?.let { return Answers.invalid(it) }
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val cur = bots[id] ?: return Answers.notFound("Bot")
        val m = cur.toMutableMap()
        str(body, "name")?.let { n -> m["name"] = JsonPrimitive(cleanName(n).let { it.first ?: return Answers.invalid(it.second!!) }) }
        str(body, "role")?.let { n -> m["role"] = JsonPrimitive(plainText("role", n, 60, false).let { it.first ?: return Answers.invalid(it.second!!) }) }
        str(body, "language")?.let { l -> if (l.trim().isNotEmpty() && !l.trim().matches(Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}$"))) return Answers.invalid("language must be a BCP 47 tag like en, de or pt-BR, or empty"); m["language"] = JsonPrimitive(l.trim()) }
        body["look"]?.takeIf { it !is JsonNull }?.let { l -> lookProblem(l, hasImage = cur["image_url"] !is JsonNull)?.let { return Answers.invalid(it) }; m["look"] = lowercased(l as JsonObject) }
        (body["personality"] as? JsonObject)?.let { p -> m["personality"] = applyPersonality(cur["personality"] as JsonObject, p).let { it.first ?: return Answers.invalid(it.second!!) } }
        bots[id] = JsonObject(m)
        writes += "PATCH $id ${Json.encodeToString(JsonObject.serializer(), body)}"
        return Answers.one(200, bots.getValue(id))
    }

    private fun delete(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val b = bots[id] ?: return Answers.notFound("Bot")
        if ((b["is_default"] as JsonPrimitive).booleanOrNull == true) return Answers.problem(409, "bot_is_default", "The default bot cannot be deleted. Make another bot the default first.")
        inUse[id]?.let { return Answers.problem(409, "bot_in_use", "${str(b, "name")} still answers on $it. Pick another bot there first.") }
        bots.remove(id)
        writes += "DELETE $id"
        return Answers.empty204()
    }

    private fun duplicate(id: String): MockResponse {
        if (delayMs > 0) Thread.sleep(delayMs)
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val b = bots[id] ?: return Answers.notFound("Bot")
        if (bots.size >= 50) return Answers.problem(422, "limit_reached", "A workspace can have at most 50 bots.")
        val pos = (b["position"] as JsonPrimitive).content.toInt() + 1
        for ((k, v) in bots.entries.toList()) if ((v["position"] as JsonPrimitive).content.toInt() >= pos) bots[k] = JsonObject(v + ("position" to JsonPrimitive((v["position"] as JsonPrimitive).content.toInt() + 1)))
        val copyId = "b${++next}"
        bots[copyId] = JsonObject(b + mapOf("id" to JsonPrimitive(copyId), "name" to JsonPrimitive("${str(b, "name")} copy"), "is_default" to JsonPrimitive(false), "position" to JsonPrimitive(pos), "usage" to emptyUsage()))
        writes += "DUPLICATE $id"
        return Answers.one(201, bots.getValue(copyId))
    }

    private fun makeDefault(id: String): MockResponse {
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        if (id !in bots) return Answers.notFound("Bot")
        for ((k, v) in bots.entries.toList()) bots[k] = JsonObject(v + ("is_default" to JsonPrimitive(k == id)))
        writes += "DEFAULT $id"
        return Answers.one(200, bots.getValue(id))
    }

    private fun reorder(body: JsonObject): MockResponse {
        Huma.problem(body, mapOf("ids" to K.Arr(100, K.Str())))?.let { return Answers.invalid(it) }
        failNext?.let { failNext = null; return Answers.problem(it.first, it.second, "failed") }
        val ids = (body["ids"] as? JsonArray)?.map { (it as JsonPrimitive).content } ?: return Answers.invalid("expected required property ids to be present")
        if (ids.size != bots.size || ids.toSet().size != ids.size || ids.any { it !in bots }) return Answers.invalid("ids must list every bot of the workspace once")
        ids.forEachIndexed { i, id -> bots[id] = JsonObject(bots.getValue(id) + ("position" to JsonPrimitive(i))) }
        writes += "REORDER ${ids.joinToString(",")}"
        return Answers.one(200, buildJsonObject { put("data", JsonArray(ordered())) })
    }

    fun bodyOf(prefix: String): JsonObject = Answers.parse(writes.last { it.startsWith(prefix) }.substringAfter(' ').substringAfter(' '))
}
