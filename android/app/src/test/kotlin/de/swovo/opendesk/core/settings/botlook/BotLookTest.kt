package de.swovo.opendesk.core.settings.botlook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The look's model: `bots/look.go` ParseLook 213 (messages and key order), IsEmoji 93, Ink 121, and `readLook` of `web/src/lib/botlook.ts` 296 (what is drawn for a look the server stored). */
class BotLookTest {
    private fun ollie(edit: (MutableMap<String, JsonElement>) -> Unit = {}): JsonObject {
        val m = BotLooks.OLLIE.toJson().toMutableMap()
        edit(m)
        return JsonObject(m)
    }
    private fun fill(type: String = "solid", color: String = "#000000", to: String = "#000000", extra: Pair<String, String>? = null) =
        buildJsonObject { put("type", type); put("color", color); put("to", to); extra?.let { put(it.first, it.second) } }

    @Test fun ollieParsesAndRoundTripsInTheServersKeyOrder() {
        assertEquals(BotLooks.OLLIE, BotLooks.parse(BotLooks.OLLIE.toJson()))
        assertEquals(listOf("kind", "shape", "fill", "eyes", "mouth", "accessory", "accent", "blush", "background", "emoji"), BotLooks.OLLIE.toJson().keys.toList())
        assertEquals(listOf("type", "color", "to"), (BotLooks.OLLIE.toJson()["fill"] as JsonObject).keys.toList())
        assertNull(BotLooks.problem(BotLooks.OLLIE.toJson()))
    }

    @Test fun parseLowercasesColours() {
        val look = BotLooks.parse(ollie { it["accent"] = JsonPrimitive("#ABCDEF"); it["fill"] = fill("solid", "#FFFFFF", "#CcCcCc") })!!
        assertEquals("#abcdef", look.accent)
        assertEquals("#ffffff", look.fill.color)
        assertEquals("#cccccc", look.fill.to)
    }

    @Test fun problemMessagesEqualParseLook() {
        val cases: List<Pair<JsonElement?, String>> = listOf(
            JsonArray(listOf(JsonPrimitive(1))) to "look must be an object",
            JsonNull to "look must be an object",
            null to "look must be an object",
            ollie { it["svg"] = JsonPrimitive("<svg/>") } to "look.svg is not a look setting",
            ollie { it["shape"] = JsonPrimitive("star") } to "look.shape is not a shape",
            ollie { it["accent"] = JsonPrimitive("red") } to "look.accent must be a #rrggbb colour",
            ollie { it["fill"] = fill(color = "url(#x)") } to "look.fill.color must be a #rrggbb colour",
            ollie { it["kind"] = JsonPrimitive("emoji"); it["emoji"] = JsonPrimitive("") } to "look.emoji is required for an emoji look",
            ollie { it.remove("blush") } to "look.blush is required",
            ollie { it["blush"] = JsonNull } to "look.blush must be true or false",
            ollie { it["blush"] = JsonPrimitive("true") } to "look.blush must be true or false",
            ollie { it["fill"] = fill(extra = "href" to "x") } to "look.fill.href is not a fill setting",
            ollie { it["fill"] = JsonPrimitive("#000000") } to "look.fill must be an object",
            ollie { it["fill"] = JsonNull } to "look.fill must be an object",
            ollie { it["kind"] = JsonPrimitive("emoji"); it["emoji"] = JsonPrimitive("<script>") } to "look.emoji must be one emoji",
            ollie { it["emoji"] = JsonPrimitive(1) } to "look.emoji must be one emoji",
            ollie { it["kind"] = JsonPrimitive("svg") } to "look.kind must be built, emoji or image",
            ollie { it["eyes"] = JsonPrimitive("x") } to "look.eyes is not an eye style",
            ollie { it["mouth"] = JsonPrimitive("x") } to "look.mouth is not a mouth style",
            ollie { it["accessory"] = JsonPrimitive("x") } to "look.accessory is not an accessory",
            ollie { it["background"] = JsonPrimitive("x") } to "look.background must be none, soft or ring",
            ollie { it["fill"] = fill(type = "radial") } to "look.fill.type must be solid or gradient",
            ollie { it["fill"] = fill(to = "#12") } to "look.fill.to must be a #rrggbb colour",
            ollie { it["shape"] = JsonPrimitive(1) } to "look.shape is not a shape",
            ollie { it["accent"] = JsonPrimitive("#12345g") } to "look.accent must be a #rrggbb colour",
        )
        for ((value, want) in cases) assertEquals(want, BotLooks.problem(value))
        assertEquals(25, cases.size)
        for ((value, _) in cases) assertNull(BotLooks.parse(value))
    }

    @Test fun theFirstUnknownKeyIsNamedInTheOrderJavaScriptReportsKeys() {
        // Object.keys lists the array-index keys first, ascending, then the others as written
        val o = JsonObject(mapOf("b" to JsonPrimitive(1), "a" to JsonPrimitive(1), "7" to JsonPrimitive(1)))
        assertEquals("look.7 is not a look setting", BotLooks.problem(o))
    }

    @Test fun anEmojiLookNeedsAnEmoji() {
        assertEquals("look.emoji is required for an emoji look", BotLooks.problem(ollie { it["kind"] = JsonPrimitive("emoji") }))
        val fox = BotLooks.parse(ollie { it["kind"] = JsonPrimitive("emoji"); it["emoji"] = JsonPrimitive("👩🏽‍🚀") })
        assertNotNull(fox)
        assertEquals("👩🏽‍🚀", fox!!.emoji)
    }

    @Test fun emojiLimitsAreTenCodePointsAnd32Bytes() {
        val yes = listOf("🦊", "👩🏽‍🚀", "1️⃣", "❤️")
        val no = listOf("", "hi", "<b>", "1", "🦊".repeat(11), "🦊".repeat(9) + "a")
        for (s in yes) assertTrue(s, BotLooks.isEmoji(s))
        for (s in no) assertFalse(s, BotLooks.isEmoji(s))
        // ten code points, but 40 bytes: the byte bound refuses it
        assertFalse(BotLooks.isEmoji("🦊".repeat(10)))
        assertTrue(BotLooks.isEmoji("🦊".repeat(8)))
        assertFalse(BotLooks.isEmoji(null))
    }

    @Test fun hexIsSixDigitsWithAHashInEitherCase() {
        for (s in listOf("#000000", "#ABCDEF", "#abcdef", "#0a1B2c")) assertTrue(s, BotLooks.isHex(s))
        for (s in listOf("", "000000", "#00000", "#0000000", "#gggggg", "url(#x)", "#12345 ", null)) assertFalse(s.toString(), BotLooks.isHex(s))
    }

    @Test fun inkFollowsTheFillBrightness() {
        assertEquals("#2a2838", BotLooks.ink(BotFill("solid", "#ffffff", "#ffffff")))
        assertEquals("#ffffff", BotLooks.ink(BotFill("solid", "#2b2a35", "#2b2a35")))
        assertEquals("#ffffff", BotLooks.ink(BotLooks.OLLIE.fill))
        // a gradient is judged by the mean of its two stops, not by its first colour
        assertEquals("#ffffff", BotLooks.ink(BotFill("gradient", "#ffffff", "#000000")))
        assertEquals("#2a2838", BotLooks.ink(BotFill("solid", "#ffffff", "#000000")))
    }

    @Test fun readFallsBackOnHostileValuesAndNeverThrows() {
        val hostile = ollie {
            it["kind"] = JsonPrimitive("svg"); it["shape"] = JsonPrimitive("<svg onload=x>"); it["eyes"] = JsonPrimitive(7); it["mouth"] = JsonNull; it["accessory"] = JsonPrimitive("url(javascript:1)")
            it["accent"] = JsonPrimitive("red"); it["blush"] = JsonPrimitive("yes"); it["background"] = JsonPrimitive("x"); it["emoji"] = JsonPrimitive("<script>")
            it["fill"] = fill(type = "radial", color = "url(#x)", to = "#12")
        }
        assertEquals(BotLooks.OLLIE, BotLooks.read(hostile))
        assertEquals(BotLooks.OLLIE, BotLooks.read(null))
        assertEquals(BotLooks.OLLIE, BotLooks.read(JsonNull))
        assertEquals(BotLooks.OLLIE, BotLooks.read(JsonPrimitive("x")))
        assertEquals(BotLooks.OLLIE, BotLooks.read(JsonArray(emptyList())))
        // a valid value of one key survives next to a hostile one
        val partly = BotLooks.read(ollie { it["shape"] = JsonPrimitive("cloud"); it["eyes"] = JsonPrimitive("bad"); it["accent"] = JsonPrimitive("#ABCDEF") })
        assertEquals("cloud", partly.shape)
        assertEquals(BotLooks.OLLIE.eyes, partly.eyes)
        assertEquals("#abcdef", partly.accent)
    }

    @Test fun anEmojiThatIsNotOneIsDroppedWhenRead() {
        assertEquals("", BotLooks.read(ollie { it["kind"] = JsonPrimitive("emoji"); it["emoji"] = JsonPrimitive("<b>x</b>") }).emoji)
        assertEquals("🦊", BotLooks.read(ollie { it["kind"] = JsonPrimitive("emoji"); it["emoji"] = JsonPrimitive("🦊") }).emoji)
    }

    @Test fun theAllowListsAreTheServersInTheServersOrder() {
        assertEquals(listOf("built", "emoji", "image"), BotLooks.KINDS)
        assertEquals(listOf("blob", "circle", "rounded", "squircle", "hexagon", "cloud"), BotLooks.SHAPES)
        assertEquals(listOf("dots", "ovals", "pills", "happy", "sleepy", "sparkle", "wink", "glasses", "star"), BotLooks.EYES)
        assertEquals(listOf("none", "smile", "grin", "open", "cat", "flat", "tongue", "smirk", "tiny"), BotLooks.MOUTHS)
        assertEquals(listOf("none", "antenna", "headphones", "bow", "cap", "halo", "sprout", "crown"), BotLooks.ACCESSORIES)
        assertEquals(listOf("none", "soft", "ring"), BotLooks.BACKGROUNDS)
        assertEquals(Json.parseToJsonElement("""{"kind":"built","shape":"blob","fill":{"type":"gradient","color":"#c9bcff","to":"#4a2bc4"},"eyes":"pills","mouth":"none","accessory":"none","accent":"#f59e0b","blush":false,"background":"none","emoji":""}"""), BotLooks.OLLIE.toJson())
    }

    @Test fun anEmojiBoxKeepsAtMostTenCodePointsAnd32BytesAndNeverHalfAPair() {
        val fox = "\uD83E\uDD8A"
        assertEquals(fox.repeat(8), BotLooks.capEmoji(fox.repeat(12)))
        assertEquals("1\uFE0F\u20E3".repeat(3) + "1", BotLooks.capEmoji("1\uFE0F\u20E3".repeat(4)))
        assertEquals("", BotLooks.capEmoji(""))
        assertEquals("a", BotLooks.capEmoji("a"))
        for (n in 0..14) assertTrue(BotLooks.capEmoji(fox.repeat(n) + "x").none { it.isHighSurrogate() } || BotLooks.capEmoji(fox.repeat(n)).let { it.length % 2 == 0 })
        assertTrue(BotLooks.isEmoji(BotLooks.capEmoji(fox.repeat(30))))
    }
}
