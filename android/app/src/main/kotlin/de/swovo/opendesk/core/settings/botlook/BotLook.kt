package de.swovo.opendesk.core.settings.botlook

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The body colour: a solid colour, or a gradient from [color] (top left) to [to]. */
data class BotFill(val type: String, val color: String, val to: String)

/** How a bot is drawn (`contracts/bots.md` "The look"): every value is from an allow-list or a `#rrggbb` colour, nothing else is ever accepted or drawn. */
data class BotLook(
    val kind: String, val shape: String, val fill: BotFill, val eyes: String, val mouth: String, val accessory: String, val accent: String,
    val blush: Boolean, val background: String, val emoji: String,
) {
    /** The look as the server takes it: every key, in the server's order. */
    fun toJson(): JsonObject = buildJsonObject {
        put("kind", kind); put("shape", shape)
        put("fill", buildJsonObject { put("type", fill.type); put("color", fill.color); put("to", fill.to) })
        put("eyes", eyes); put("mouth", mouth); put("accessory", accessory); put("accent", accent); put("blush", blush); put("background", background); put("emoji", emoji)
    }
}

/** A colour family of the editor: a base for solid fills and accents, a light and a deep stop for gradients (`BOT_PALETTE` of `web/src/lib/botlook.ts`). */
data class BotColour(val name: String, val base: String, val light: String, val deep: String)

/**
 * The look's rules: the twin of `internal/ai/bots/look.go` (`ParseLook`, `IsEmoji`, `Ink`) and `web/src/lib/botlook.ts` (`lookProblem`, `readLook`). [problem] and [parse] are the strict
 * reading a form uses before it sends (the server's own messages); [read] is the lenient one for a look the server stored (an unknown or hostile value takes Ollie's, it never throws).
 */
object BotLooks {
    val KINDS = listOf("built", "emoji", "image")
    val SHAPES = listOf("blob", "circle", "rounded", "squircle", "hexagon", "cloud")
    val EYES = listOf("dots", "ovals", "pills", "happy", "sleepy", "sparkle", "wink", "glasses", "star")
    val MOUTHS = listOf("none", "smile", "grin", "open", "cat", "flat", "tongue", "smirk", "tiny")
    val ACCESSORIES = listOf("none", "antenna", "headphones", "bow", "cap", "halo", "sprout", "crown")
    val BACKGROUNDS = listOf("none", "soft", "ring")

    val PALETTE = listOf(
        BotColour("violet", "#7c5cf2", "#c9bcff", "#4a2bc4"), BotColour("indigo", "#5b6cf0", "#c0c8ff", "#3341b8"), BotColour("blue", "#2f8cf0", "#a9d4ff", "#1c5fc0"),
        BotColour("sky", "#22b5e3", "#a5ecff", "#0b7fae"), BotColour("teal", "#14b8a6", "#9ff0e3", "#0b7f73"), BotColour("green", "#22b35e", "#b3f0c8", "#127a3d"),
        BotColour("lime", "#8cc63f", "#dcf5b4", "#5a8f1f"), BotColour("amber", "#f5a524", "#ffe2a6", "#c46f06"), BotColour("orange", "#f97316", "#ffcfa8", "#c2410c"),
        BotColour("coral", "#f2645a", "#ffc4bd", "#c23a32"), BotColour("rose", "#ec4899", "#ffc2e1", "#b8226c"), BotColour("plum", "#a855f7", "#e4c8ff", "#7228c7"),
        BotColour("slate", "#64748b", "#cfd8e3", "#3b4659"), BotColour("ink", "#2b2a35", "#6b6880", "#16151c"),
    )

    private val KEYS = listOf("kind", "shape", "fill", "eyes", "mouth", "accessory", "accent", "blush", "background", "emoji")
    private val FILL_KEYS = listOf("type", "color", "to")

    /** The violet blob with two pill eyes: the default bot's look and what a new bot starts from. */
    val OLLIE = BotLook("built", "blob", BotFill("gradient", "#c9bcff", "#4a2bc4"), "pills", "none", "none", "#f59e0b", false, "none", "")

    fun isHex(s: String?): Boolean = s != null && s.length == 7 && s[0] == '#' && (1..6).all { s[it] in '0'..'9' || s[it] in 'a'..'f' || s[it] in 'A'..'F' }

    /** What a box for an emoji keeps of what was typed: at most 10 code points and 32 bytes (the server's own bounds), cut between code points, never inside a surrogate pair. */
    fun capEmoji(s: String): String {
        var end = 0
        var points = 0
        var bytes = 0
        while (end < s.length) {
            val c = s.codePointAt(end)
            val size = String(Character.toChars(c)).toByteArray(Charsets.UTF_8).size
            if (points + 1 > 10 || bytes + size > 32) break
            points++; bytes += size; end += Character.charCount(c)
        }
        return s.substring(0, end)
    }

    /** One emoji: a short run of pictographs, modifiers and joiners (at most 10 code points and 32 bytes), with at least one pictograph or keycap. */
    fun isEmoji(s: String?): Boolean {
        if (s.isNullOrEmpty() || s.toByteArray(Charsets.UTF_8).size > 32 || s.codePointCount(0, s.length) > 10) return false
        var pict = false
        var i = 0
        while (i < s.length) {
            val c = s.codePointAt(i)
            i += Character.charCount(c)
            val p = (c in 0x1f000..0x1faff) || (c in 0x2600..0x27bf) || (c in 0x2300..0x23ff) || (c in 0x2b00..0x2bff) || (c in 0x2190..0x21ff) || (c in 0x25a0..0x25ff) ||
                c == 0x3030 || c == 0x303d || c == 0x3297 || c == 0x3299 || c == 0xa9 || c == 0xae || c == 0x203c || c == 0x2049 || c == 0x2122 || c == 0x2139 || c == 0x24c2
            val mod = c == 0x200d || c == 0xfe0f || c == 0x20e3 || (c in 0xe0020..0xe007f) || (c in 0x30..0x39) || c == 0x23 || c == 0x2a
            if (!p && !mod) return false
            pict = pict || p || c == 0x20e3
        }
        return pict
    }

    private fun rgb(hex: String): Triple<Int, Int, Int> {
        val n = hex.substring(1).toIntOrNull(16) ?: return Triple(0, 0, 0)
        return Triple((n shr 16) and 255, (n shr 8) and 255, n and 255)
    }

    /** The colour of the eyes and mouth: ink on a light fill, white on a dark one (the brightness of the fill, or of the mean of a gradient's two stops). */
    fun ink(fill: BotFill): String {
        var (r, g, b) = rgb(fill.color)
        if (fill.type == "gradient") {
            val (r2, g2, b2) = rgb(fill.to)
            r = (r + r2) / 2; g = (g + g2) / 2; b = (b + b2) / 2
        }
        return if (299 * r + 587 * g + 114 * b >= 165000) "#2a2838" else "#ffffff"
    }

    private fun string(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The keys of an object in the order JavaScript's `Object.keys` gives them: array-index keys ascending, then the others as written. */
    private fun jsKeyOrder(keys: Collection<String>): List<String> {
        fun index(k: String) = k.isNotEmpty() && k.length <= 10 && (k.length == 1 || k[0] != '0') && k.all { it in '0'..'9' } && k.toLong() < (1L shl 32) - 1
        val (numeric, rest) = keys.partition(::index)
        return numeric.sortedBy { it.toLong() } + rest
    }

    /** What is wrong with a look, in the server's words (`ParseLook`), or null when it is valid. */
    fun problem(json: JsonElement?): String? {
        val o = json as? JsonObject ?: return "look must be an object"
        for (k in jsKeyOrder(o.keys)) if (k !in KEYS) return "look.$k is not a look setting"
        for (k in KEYS) if (k !in o) return "look.$k is required"
        fun oneOf(key: String, list: List<String>, msg: String): String? = if (string(o[key]) in list) null else msg
        oneOf("kind", KINDS, "look.kind must be built, emoji or image")?.let { return it }
        oneOf("shape", SHAPES, "look.shape is not a shape")?.let { return it }
        oneOf("eyes", EYES, "look.eyes is not an eye style")?.let { return it }
        oneOf("mouth", MOUTHS, "look.mouth is not a mouth style")?.let { return it }
        oneOf("accessory", ACCESSORIES, "look.accessory is not an accessory")?.let { return it }
        oneOf("background", BACKGROUNDS, "look.background must be none, soft or ring")?.let { return it }
        if ((o["blush"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == null) return "look.blush must be true or false"
        if (!isHex(string(o["accent"]))) return "look.accent must be a #rrggbb colour"
        val f = o["fill"] as? JsonObject ?: return "look.fill must be an object"
        for (k in jsKeyOrder(f.keys)) if (k !in FILL_KEYS) return "look.fill.$k is not a fill setting"
        val type = string(f["type"])
        if (type != "solid" && type != "gradient") return "look.fill.type must be solid or gradient"
        if (!isHex(string(f["color"]))) return "look.fill.color must be a #rrggbb colour"
        if (!isHex(string(f["to"]))) return "look.fill.to must be a #rrggbb colour"
        val emoji = string(o["emoji"])
        if (emoji == null || (emoji != "" && !isEmoji(emoji))) return "look.emoji must be one emoji"
        if (string(o["kind"]) == "emoji" && emoji == "") return "look.emoji is required for an emoji look"
        return null
    }

    /** A valid look, its colours lower-cased as the server stores them, or null. */
    fun parse(json: JsonElement?): BotLook? {
        if (problem(json) != null) return null
        val o = json as JsonObject
        val f = o["fill"] as JsonObject
        return BotLook(
            string(o["kind"])!!, string(o["shape"])!!, BotFill(string(f["type"])!!, string(f["color"])!!.lowercase(), string(f["to"])!!.lowercase()), string(o["eyes"])!!, string(o["mouth"])!!,
            string(o["accessory"])!!, string(o["accent"])!!.lowercase(), (o["blush"] as JsonPrimitive).booleanOrNull!!, string(o["background"])!!, string(o["emoji"])!!,
        )
    }

    /** What is drawn for a look the server stored: every value that is not from its list is Ollie's, so a stored or hostile value can never reach the renderer. */
    fun read(json: JsonElement?): BotLook {
        val o = json as? JsonObject ?: JsonObject(emptyMap())
        val f = o["fill"] as? JsonObject ?: JsonObject(emptyMap())
        val d = OLLIE
        fun pick(key: String, list: List<String>, fallback: String) = string(o[key])?.takeIf { it in list } ?: fallback
        fun hex(e: JsonElement?, fallback: String) = string(e)?.takeIf(::isHex)?.lowercase() ?: fallback
        return BotLook(
            kind = pick("kind", KINDS, d.kind), shape = pick("shape", SHAPES, d.shape),
            fill = BotFill(string(f["type"])?.takeIf { it == "solid" || it == "gradient" } ?: d.fill.type, hex(f["color"], d.fill.color), hex(f["to"], d.fill.to)),
            eyes = pick("eyes", EYES, d.eyes), mouth = pick("mouth", MOUTHS, d.mouth), accessory = pick("accessory", ACCESSORIES, d.accessory), accent = hex(o["accent"], d.accent),
            blush = (o["blush"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: d.blush, background = pick("background", BACKGROUNDS, d.background),
            emoji = string(o["emoji"])?.takeIf(::isEmoji) ?: "",
        )
    }
}
