package de.swovo.opendesk.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/** WCAG 2.x contrast of the token pairs the design system draws: 4.5:1 for text, 3:1 for controls and graphics, in both themes. */
class ContrastTest {
    private val PILL_TINT = 0.06f
    private fun lin(c: Float) = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun luminance(c: Color) = 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    private fun ratio(a: Color, b: Color): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    @Test fun theFunctionIsWcag() {
        assertEquals(21.0, ratio(Color.Black, Color.White), 0.01)
        assertEquals(1.0, ratio(Color.White, Color.White), 0.0001)
        assertEquals(4.48, ratio(Color(0xFF777777), Color.White), 0.01)
    }

    private val themes = mapOf("light" to OdColors.LightAccessible, "dark" to OdColors.DarkAccessible)

    /** The grounds text sits on. */
    private fun grounds(p: OdPalette) = mapOf("surface" to p.surface, "raised" to p.raised, "sunken" to p.sunken, "canvas" to p.canvas, "chrome" to p.chrome, "hover" to p.hover, "active" to p.active)

    /** The text roles of the design system: every colour a `Text` may be drawn in. */
    private fun textRoles(p: OdPalette) = mapOf("fg" to p.fg, "fg2" to p.fg2, "fg3" to p.fg3, "dangerFg" to p.dangerFg, "okText" to p.okText, "warnText" to p.warnText, "info" to p.info, "violet" to p.violet)

    @Test fun everyTextRoleHasFourAndAHalfOnEveryGround() {
        val misses = mutableListOf<String>()
        for ((theme, p) in themes) for ((role, fg) in textRoles(p)) for ((ground, bg) in grounds(p)) {
            val r = ratio(fg, bg)
            if (r < 4.5) misses += "%s %s on %s = %.2f".format(theme, role, ground, r)
        }
        assertEquals(emptyList<String>(), misses)
    }

    @Test fun textOnTheInkButtonAndOnTheDestructiveButtonHasFourAndAHalf() {
        for ((theme, p) in themes) {
            assertTrue("$theme inverseFg on inverse", ratio(p.inverseFg, p.inverse) >= 4.5)
            assertTrue("$theme inverseFg on inverseHover", ratio(p.inverseFg, p.inverseHover) >= 4.5)
            assertTrue("$theme inverseFg on danger", ratio(p.inverseFg, p.danger) >= 4.5)
        }
    }

    @Test fun controlsAndGraphicsHaveThreeToOne() {
        val misses = mutableListOf<String>()
        for ((theme, p) in themes) {
            // A field's outline and an outlined button's border (the scheme's outline is the muted text colour), the ink fill of a button, a switch and a checkbox mark.
            for ((ground, bg) in listOf("surface" to p.surface, "raised" to p.raised, "sunken" to p.sunken)) {
                for ((name, c) in listOf("outline(fg3)" to p.fg3, "inverse" to p.inverse, "info" to p.info, "violet" to p.violet)) if (ratio(c, bg) < 3.0) misses += "%s %s on %s = %.2f".format(theme, name, ground, ratio(c, bg))
                // Status marks and chart series drawn on a panel.
                for ((name, c) in listOf("ok" to p.ok, "warn" to p.warn, "danger" to p.danger)) if (ratio(c, bg) < 3.0) misses += "%s %s on %s = %.2f".format(theme, name, ground, ratio(c, bg))
            }
        }
        assertEquals(emptyList<String>(), misses)
    }

    @Test fun theSchemeOutlineIsTheThreeToOneColour() {
        assertEquals(OdColors.LightAccessible.fg3, outlineOf(OdColors.LightAccessible))
        assertEquals(OdColors.DarkAccessible.fg3, outlineOf(OdColors.DarkAccessible))
    }

    @Test fun theThemesAreTheAccessiblePalettesAndTheWebPaletteIsUntouched() {
        assertTrue(OpendeskPalettes.light === OdColors.LightAccessible && OpendeskPalettes.dark === OdColors.DarkAccessible)
        assertEquals(Color(0xFF737373), OdColors.Light.fg3)
    }

    /** The colour of `color` at `alpha` laid over `ground`, the way a Compose background blends it. */
    private fun over(color: Color, alpha: Float, ground: Color) = Color(color.red * alpha + ground.red * (1 - alpha), color.green * alpha + ground.green * (1 - alpha), color.blue * alpha + ground.blue * (1 - alpha))

    /** Where pills sit: on the panel, a raised card, a sunken field area, a hovered row and a selected row. */
    private fun pillGrounds(p: OdPalette) = mapOf("surface" to p.surface, "raised" to p.raised, "sunken" to p.sunken, "hover" to p.hover, "active" to p.active)

    /** A pill draws its tone's text colour on the same colour at 6% (`Pill` in Components.kt), over whatever ground it sits on. */
    @Test fun everyPillToneHasFourAndAHalfOnItsOwnTintOverEveryGround() {
        val misses = mutableListOf<String>()
        for ((theme, p) in themes) {
            val tones = mapOf("Neutral" to p.fg3, "Info" to p.info, "Ok" to p.okText, "Warn" to p.warnText, "Danger" to p.dangerFg, "Violet" to p.violet)
            for ((tone, fg) in tones) for ((ground, bg) in pillGrounds(p)) {
                val tint = over(fg, PILL_TINT, bg)
                val r = ratio(fg, tint)
                if (r < 4.5) misses += "%s %s pill on %s = %.2f".format(theme, tone, ground, r)
            }
        }
        assertEquals(emptyList<String>(), misses)
    }

    @Test fun theToneColoursTheTestChecksAreTheOnesThePillDraws() {
        val src = java.io.File("src/main/kotlin/de/swovo/opendesk/ui/components/Components.kt").takeIf { it.exists() } ?: java.io.File("app/src/main/kotlin/de/swovo/opendesk/ui/components/Components.kt")
        val text = src.readText()
        assertTrue("Neutral -> fg3; Info -> info; Ok -> okText; Warn -> warnText; Danger -> dangerFg; Violet -> violet" .split("; ").all { it.substringBefore(" ->").isNotBlank() })
        assertTrue("toneColor maps the six tones to these text colours", "Tone.Neutral -> c.fg3; Tone.Info -> c.info; Tone.Ok -> c.okText; Tone.Warn -> c.warnText; Tone.Danger -> c.dangerFg; Tone.Violet -> c.violet" in text)
        assertTrue("the pill's tint is 6% of its colour (what the contrast pairs above are computed with)", "background(color.copy(alpha = ${'$'}{PILL_TINT}f))" in text || "background(color.copy(alpha = 0.06f))" in text)
    }

    /** A hue's text colour on its own 10% wash, over every ground a pill, an avatar or a tile sits on, in both themes (the iPhone's palette, `Hues.kt`). */
    @Test fun everyHueHasFourAndAHalfOnItsOwnWashOverEveryGround() {
        val misses = mutableListOf<String>()
        for ((theme, p) in themes) {
            val dark = theme == "dark"
            for (hue in Hue.entries) for ((ground, bg) in pillGrounds(p)) {
                val fg = hue.text(dark)
                val r = ratio(fg, over(hue.solid(dark), Hue.SOFT, bg))
                if (r < 4.5) misses += "%s %s on %s = %.2f".format(theme, hue.name, ground, r)
            }
        }
        assertEquals(emptyList<String>(), misses)
    }

    @Test fun theAvatarHueIsTheIPhonesDjb2OfTheSeed() {
        // The iPhone: hash = 5381; hash = hash &* 33 &+ byte (64-bit, wrapping); the hue is the list's [hash % 10]. Reference values computed with the same loop.
        assertEquals(Hue.Violet, avatarHue(""))
        assertEquals(Hue.Blue, avatarHue("a"))
        assertEquals(Hue.Green, avatarHue("Ada Lovelace"))
        assertEquals(Hue.Teal, avatarHue("support@opendesk.sh"))
    }
}
