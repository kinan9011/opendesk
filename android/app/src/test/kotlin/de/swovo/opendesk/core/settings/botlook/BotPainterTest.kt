package de.swovo.opendesk.core.settings.botlook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is drawn, in what order, with what transform: the scene is walked by a painter, so the drawing is tested on the JVM through a recording one (`render.go` `RenderSVG` 169 is the order). */
class BotPainterTest {
    private class Recorder : BotPainter {
        val calls = mutableListOf<String>()
        override fun path(part: String, paint: BotPaint, opacity: Float) {
            val p = when (paint) { is BotPaint.Solid -> paint.hex; is BotPaint.Radial -> "radial(${paint.from},${paint.to})" }
            calls += "path:$part:$p:$opacity"
        }
        override fun emoji(text: String) { calls += "emoji:$text" }
        override fun face(a: Float, e: Float, f: Float, block: () -> Unit) { calls += "face($a,$e,$f){"; block(); calls += "}" }
    }
    private fun draw(look: BotLook) = Recorder().also { BotScenes.paint(BotScenes.of(look), it) }.calls

    @Test fun ollieIsABodyAShineAndTwoPillEyes() {
        assertEquals(listOf("path:blob:radial(#c9bcff,#4a2bc4):1.0", "path:shine_default:#fff:0.45", "path:eye_pills:#ffffff:1.0"), draw(BotLooks.OLLIE))
    }

    @Test fun aBackgroundIsDrawnOutsideTheFaceTransformAndTheAccessoryMakesRoom() {
        val look = BotLooks.OLLIE.copy(shape = "cloud", fill = BotFill("solid", "#ffffff", "#ffffff"), eyes = "dots", mouth = "tongue", accessory = "antenna", blush = true, background = "soft")
        assertEquals(
            listOf(
                "path:bg_soft:#ffffff:0.16", "face(0.72,8.96,11.68){", "path:cloud:#ffffff:1.0", "path:shine_cloud:#fff:0.45", "path:blush:#ff7a9a:0.5",
                "path:eye_dots:#2a2838:1.0", "path:eye_dots_hi:#fff:1.0", "path:mouth_tongue:#2a2838:1.0", "path:mouth_tongue_t:#ff7a93:1.0",
                "path:acc_antenna_stick:#3f3a55:1.0", "path:acc_antenna_ball:#f59e0b:1.0", "path:acc_antenna_hi:#fff:0.6", "}",
            ),
            draw(look),
        )
    }

    @Test fun anEmojiLookDrawsTheShapeAndTheEmojiAndNoFeaturesOrAccessory() {
        val look = BotLooks.OLLIE.copy(kind = "emoji", emoji = "🦊", shape = "circle", background = "ring", accessory = "crown", blush = true)
        assertEquals(listOf("path:bg_ring:#4a2bc4:1.0", "face(0.78,7.04,7.04){", "path:circle:radial(#c9bcff,#4a2bc4):1.0", "emoji:🦊", "}"), draw(look))
    }

    @Test fun anEmojiLookWithNoEmojiDrawsAsBuilt() {
        assertEquals(draw(BotLooks.OLLIE.copy(kind = "built")), draw(BotLooks.OLLIE.copy(kind = "emoji", emoji = "")))
    }

    @Test fun anImageLookDrawsAsBuiltAndLoadsNothing() {
        // even with an emoji written in it, an image look is the built look: the emoji is for an emoji look only, and a picture is never loaded
        val built = BotLooks.OLLIE.copy(kind = "built", emoji = "\uD83E\uDD8A")
        assertEquals(BotScenes.of(built), BotScenes.of(built.copy(kind = "image")))
        assertEquals(draw(built), draw(built.copy(kind = "image")))
        assertTrue(draw(built.copy(kind = "image")).none { it.startsWith("emoji:") })
    }

    @Test fun everyLayerOfTheSceneIsPainted() {
        for (shape in BotLooks.SHAPES) for (acc in BotLooks.ACCESSORIES) for (bg in BotLooks.BACKGROUNDS) {
            val look = BotLooks.OLLIE.copy(shape = shape, accessory = acc, background = bg, mouth = "tongue", blush = true, eyes = "wink", fill = BotFill("solid", "#ffffff", "#ffffff"))
            val scene = BotScenes.of(look)
            val layers = (if (scene.background != null) 1 else 0) + 1 + scene.features.size + scene.eyes.size + scene.mouth.size + scene.accessory.size
            assertEquals("$shape $acc $bg", layers, draw(look).count { it.startsWith("path:") })
        }
    }

    @Test fun theFaceTransformIsTheOneOfTheBackgroundAndTheAccessory() {
        val plain = mapOf("none" to "", "soft" to "face(0.8,6.4,6.4){", "ring" to "face(0.78,7.04,7.04){")
        val roomy = mapOf("none" to "face(0.9,3.2,6.6){", "soft" to "face(0.72,8.96,11.68){", "ring" to "face(0.702,9.536,12.188){")
        for (bg in BotLooks.BACKGROUNDS) {
            val a = draw(BotLooks.OLLIE.copy(background = bg)).firstOrNull { it.startsWith("face(") } ?: ""
            val b = draw(BotLooks.OLLIE.copy(background = bg, accessory = "halo")).first { it.startsWith("face(") }
            assertEquals(plain.getValue(bg), a)
            assertEquals(roomy.getValue(bg), b)
        }
    }
}
