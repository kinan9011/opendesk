package de.swovo.opendesk.core.settings.botlook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the screen draws: the scene's own short colours (`#fff`, `#000`) are the SVG's, and the screen must not drop them (they are the shine, the highlights and the shades). */
class BotColorsTest {
    private class Surface : BotSurface {
        val calls = mutableListOf<String>()
        val fills = mutableListOf<Pair<String, ResolvedFill>>()
        override fun path(part: String, fill: ResolvedFill, alpha: Float) { fills += part to fill; calls += "$part:" + when (fill) { is ResolvedFill.Solid -> "%08X".format(fill.argb); is ResolvedFill.Radial -> "%08X>%08X".format(fill.from, fill.to) } + ":$alpha" }
        override fun emoji(text: String) { calls += "emoji:$text" }
        override fun face(a: Float, e: Float, f: Float, block: () -> Unit) { block() }
    }
    private fun draw(look: BotLook) = Surface().also { BotScenes.paint(BotScenes.of(look), ResolvingPainter(it)) }

    @Test fun shortAndLongHexAreOpaqueAndAnythingElseIsNone() {
        assertEquals(0xFFFFFFFFL, BotColors.argb("#fff"))
        assertEquals(0xFF000000L, BotColors.argb("#000"))
        assertEquals(0xFFAABBCCL, BotColors.argb("#abc"))
        assertEquals(0xFFC9BCFFL, BotColors.argb("#c9bcff"))
        assertEquals(0xFF4A2BC4L, BotColors.argb("#4A2BC4"))
        for (bad in listOf("", "fff", "#", "#ff", "#ffff", "#fffff", "#fffffff", "#ggg", "#12345g", "rgb(1,2,3)", " #fff", "#fff ", "red")) assertEquals(bad, BotColors.NONE, BotColors.argb(bad))
        assertEquals(BotColors.NONE, BotColors.argb(null))
    }

    @Test fun ollieHasItsShineAndItsEyesInTheRightColourAndAlpha() {
        assertEquals(listOf("blob:FFC9BCFF>FF4A2BC4:1.0", "shine_default:FFFFFFFF:0.45", "eye_pills:FFFFFFFF:1.0"), draw(BotLooks.OLLIE).calls)
    }

    @Test fun anAntennaHighlightAndABlushAreDrawnInTheirOwnColours() {
        val calls = draw(BotLooks.OLLIE.copy(shape = "cloud", fill = BotFill("solid", "#ffffff", "#ffffff"), eyes = "dots", blush = true, accessory = "antenna")).calls
        assertTrue(calls.toString(), "acc_antenna_hi:FFFFFFFF:0.6" in calls)
        assertTrue("eye_dots_hi:FFFFFFFF:1.0" in calls)
        assertTrue("blush:FFFF7A9A:0.5" in calls)
    }

    @Test fun everySolidColourOfEveryFixtureSceneIsDrawnOpaque() {
        val fixtures = Json.parseToJsonElement(BotLookFixtureTest.file("web/src/lib/botlook.fixtures.json").readText()).jsonArray
        var checked = 0
        fixtures.forEachIndexed { i, f ->
            val look = BotLooks.parse(f.jsonObject["look"]) ?: error("fixture $i")
            for ((part, fill) in draw(look).fills) {
                val colours = when (fill) { is ResolvedFill.Solid -> listOf(fill.argb); is ResolvedFill.Radial -> listOf(fill.from, fill.to) }
                for (c in colours) { assertEquals("fixture $i $part is drawn transparent", 0xFF, (c ushr 24).toInt()); checked++ }
            }
        }
        assertTrue("many colours were checked ($checked)", checked > 200)
    }

    @Test fun everyLookOfTheAllowListsResolvesEveryColour() {
        for (shape in BotLooks.SHAPES) for (acc in BotLooks.ACCESSORIES) for (bg in BotLooks.BACKGROUNDS) for (mouth in BotLooks.MOUTHS) {
            val look = BotLooks.OLLIE.copy(shape = shape, accessory = acc, background = bg, mouth = mouth, eyes = "wink", blush = true)
            for ((part, fill) in draw(look).fills) {
                val c = when (fill) { is ResolvedFill.Solid -> listOf(fill.argb); is ResolvedFill.Radial -> listOf(fill.from, fill.to) }
                assertTrue("$shape $acc $bg $mouth $part", c.all { it != BotColors.NONE })
            }
        }
    }
}
