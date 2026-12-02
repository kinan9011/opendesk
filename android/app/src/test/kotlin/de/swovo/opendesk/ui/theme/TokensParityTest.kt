package de.swovo.opendesk.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Android palette is the web's: these colours are read from `brand/tokens.css` and
 * `web/src/styles/app.css` (the `:root` light block and the `.dark` block), so a change on
 * the web fails here until the app follows.
 */
class TokensParityTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "brand/tokens.css").exists() }

    private fun block(css: String, selector: String): String {
        val start = css.indexOf("\n$selector {")
        assertTrue("$selector block not found", start >= 0)
        return css.substring(start, css.indexOf("\n}", start))
    }

    private fun vars(block: String): Map<String, String> =
        Regex("""--([a-z0-9-]+):\s*(#[0-9a-fA-F]{6})\s*;""").findAll(block).associate { it.groupValues[1] to it.groupValues[2].uppercase() }

    private fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)

    private val web = File(root, "web/src/styles/app.css").readText()

    private fun palette(label: String, vars: Map<String, String>, p: OdPalette) {
        val expected = mapOf(
            "chrome" to p.chrome, "canvas" to p.canvas, "surface" to p.surface, "raised" to p.raised, "sunken" to p.sunken,
            "hover" to p.hover, "active" to p.active, "line" to p.line, "line-soft" to p.lineSoft, "line-strong" to p.lineStrong,
            "fg" to p.fg, "fg-2" to p.fg2, "fg-3" to p.fg3, "fg-4" to p.fg4, "inverse" to p.inverse, "inverse-hover" to p.inverseHover,
            "inverse-fg" to p.inverseFg, "ok" to p.ok, "warn" to p.warn, "danger" to p.danger, "danger-fg" to p.dangerFg, "info" to p.info,
            "tone-violet-solid" to p.violet,
        )
        for ((name, color) in expected) {
            assertEquals("$label --$name", vars.getValue(name), hex(color))
        }
    }

    @Test
    fun lightMatchesTheWebRootBlock() = palette("light", vars(block(web, ":root")), OdColors.Light)

    @Test
    fun darkMatchesTheWebDarkBlockOverTheRootDefaults() {
        val dark = vars(block(web, ".dark"))
        // A token the dark block does not set keeps its :root value, as on the web.
        palette("dark", vars(block(web, ":root")) + dark, OdColors.Dark)
    }

    @Test
    fun brandGreysMatchTheBrandTokens() {
        val brand = vars(File(root, "brand/tokens.css").readText().replace("--od-", "--"))
        val expected = mapOf(
            "ink" to Brand.Ink, "coal" to Brand.Coal, "charcoal" to Brand.Charcoal, "graphite" to Brand.Graphite,
            "steel" to Brand.Steel, "smoke" to Brand.Smoke, "ash" to Brand.Ash, "mist" to Brand.Mist, "paper" to Brand.Paper,
        )
        for ((name, color) in expected) assertEquals("--od-$name", brand.getValue(name), hex(color))
    }

    @Test
    fun navPaneIsFifteenRem() {
        // The web's --pane-nav default is 15rem (var(--pane-nav, 15rem) in web/src/app/AppLayout.tsx).
        assertTrue(File(root, "web/src/app/AppLayout.tsx").readText().contains("var(--pane-nav,15rem)"))
        assertEquals(15 * 16f, Pane.Nav.value, 0f)
    }

    /**
     * The Android palettes differ from the web's in exactly these tokens, for contrast (`ContrastTest`); `contracts/native.md`
     * lists them. The web is not changed. Any other difference fails here.
     */
    @Test
    fun theAndroidOnlyDeviationsAreExactlyTheListedOnes() {
        fun diff(web: OdPalette, android: OdPalette): Set<String> {
            val pairs = mapOf(
                "chrome" to (web.chrome to android.chrome), "canvas" to (web.canvas to android.canvas), "surface" to (web.surface to android.surface), "raised" to (web.raised to android.raised),
                "sunken" to (web.sunken to android.sunken), "hover" to (web.hover to android.hover), "active" to (web.active to android.active), "line" to (web.line to android.line),
                "lineSoft" to (web.lineSoft to android.lineSoft), "lineStrong" to (web.lineStrong to android.lineStrong), "fg" to (web.fg to android.fg), "fg2" to (web.fg2 to android.fg2),
                "fg3" to (web.fg3 to android.fg3), "fg4" to (web.fg4 to android.fg4), "inverse" to (web.inverse to android.inverse), "inverseHover" to (web.inverseHover to android.inverseHover),
                "inverseFg" to (web.inverseFg to android.inverseFg), "ok" to (web.ok to android.ok), "warn" to (web.warn to android.warn), "danger" to (web.danger to android.danger),
                "dangerFg" to (web.dangerFg to android.dangerFg), "info" to (web.info to android.info), "violet" to (web.violet to android.violet),
                "okText" to (web.okText to android.okText), "warnText" to (web.warnText to android.warnText),
            )
            return pairs.filter { it.value.first != it.value.second }.keys
        }
        assertEquals(setOf("fg3", "okText", "warnText", "violet"), diff(OdColors.Light, OdColors.LightAccessible))
        assertEquals(setOf("fg3", "violet"), diff(OdColors.Dark, OdColors.DarkAccessible))
    }
}
