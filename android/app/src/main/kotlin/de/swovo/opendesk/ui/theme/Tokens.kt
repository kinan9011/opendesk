package de.swovo.opendesk.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The opendesk palette. The brand greys are `brand/tokens.css`; the surfaces and semantic
 * colours are the web theme (`web/src/styles/app.css`, `:root` for light and `.dark`), which
 * `TokensParityTest` keeps identical.
 */
object Brand {
    val Ink = Color(0xFF0A0A0A)
    val Coal = Color(0xFF171717)
    val Charcoal = Color(0xFF262626)
    val Graphite = Color(0xFF525252)
    val Steel = Color(0xFF737373)
    val Smoke = Color(0xFF8A8A8A)
    val Ash = Color(0xFFE4E4E4)
    val Mist = Color(0xFFF4F4F4)
    val Paper = Color(0xFFFFFFFF)
}

@Immutable
class OdPalette(
    /** The frame behind the sidebar and header. */
    val chrome: Color,
    val canvas: Color,
    val surface: Color,
    val raised: Color,
    val sunken: Color,
    val hover: Color,
    val active: Color,
    val line: Color,
    val lineSoft: Color,
    val lineStrong: Color,
    val fg: Color,
    val fg2: Color,
    val fg3: Color,
    val fg4: Color,
    /** Ink primary buttons: the inverse of the text colour. */
    val inverse: Color,
    val inverseHover: Color,
    val inverseFg: Color,
    val ok: Color,
    val warn: Color,
    val danger: Color,
    val dangerFg: Color,
    val info: Color,
    /** AI (Ollie). */
    val violet: Color,
    /** The green and the amber as TEXT (the fills [ok] and [warn] are for marks, dots and series): the web's palette has no text tone for them, so the web values are the default. */
    val okText: Color = ok,
    val warnText: Color = warn,
) {
    /** The same palette with the tokens that must change to reach WCAG contrast (`ContrastTest`); everything else is the web's. */
    fun accessible(fg3: Color, okText: Color = this.okText, warnText: Color = this.warnText, violet: Color = this.violet) = OdPalette(
        chrome, canvas, surface, raised, sunken, hover, active, line, lineSoft, lineStrong, fg, fg2, fg3, fg4, inverse, inverseHover, inverseFg, ok, warn, danger, dangerFg, info, violet, okText, warnText,
    )
}

object OdColors {
    val Light = OdPalette(
        chrome = Color(0xFFF5F5F5),
        canvas = Color(0xFFF5F5F5),
        surface = Color(0xFFFFFFFF),
        raised = Color(0xFFFFFFFF),
        sunken = Color(0xFFFAFAFA),
        hover = Color(0xFFF4F4F4),
        active = Color(0xFFEDEDED),
        line = Color(0xFFE4E4E4),
        lineSoft = Color(0xFFF0F0F0),
        lineStrong = Color(0xFFD6D6D6),
        fg = Color(0xFF0A0A0A),
        fg2 = Color(0xFF4A4A4A),
        fg3 = Color(0xFF737373),
        fg4 = Color(0xFFA3A3A3),
        inverse = Color(0xFF0A0A0A),
        inverseHover = Color(0xFF262626),
        inverseFg = Color(0xFFFFFFFF),
        ok = Color(0xFF16A34A),
        warn = Color(0xFFD97706),
        danger = Color(0xFFDC2626),
        dangerFg = Color(0xFFB91C1C),
        info = Color(0xFF525252),
        violet = Color(0xFF7048E8),
    )

    val Dark = OdPalette(
        chrome = Color(0xFF141416),
        canvas = Color(0xFF141416),
        surface = Color(0xFF1B1C1F),
        raised = Color(0xFF232427),
        sunken = Color(0xFF17181A),
        hover = Color(0xFF232427),
        active = Color(0xFF2B2C30),
        line = Color(0xFF2E2F33),
        lineSoft = Color(0xFF252629),
        lineStrong = Color(0xFF3C3D42),
        fg = Color(0xFFF7F7F7),
        fg2 = Color(0xFFC4C4C4),
        fg3 = Color(0xFF8F8F8F),
        fg4 = Color(0xFF5F5F5F),
        inverse = Color(0xFFF7F7F7),
        inverseHover = Color(0xFFE4E4E4),
        inverseFg = Color(0xFF0A0A0A),
        ok = Color(0xFF22C55E),
        warn = Color(0xFFF59E0B),
        danger = Color(0xFFEF4444),
        dangerFg = Color(0xFFF87171),
        info = Color(0xFFA3A3A3),
        violet = Color(0xFF9D85FF),
    )

    /**
     * The palettes the app draws: the web's, with the Android-only changes that reach 4.5:1 for text and 3:1 for controls
     * (`ContrastTest`): the muted text grey is darker, and the green and amber have text tones. Listed in `contracts/native.md`;
     * `TokensParityTest` fails for any other difference from the web.
     */
    val LightAccessible = Light.accessible(fg3 = Color(0xFF606060), okText = Color(0xFF0F7636), warnText = Color(0xFF9A5404), violet = Color(0xFF6D46E1))
    val DarkAccessible = Dark.accessible(fg3 = Color(0xFFA0A0A0), violet = Color(0xFFA088FF))
}

/** Pane widths, the web's `--pane-*` tokens (rem at 16 px, so dp). */
object Pane {
    /** `--pane-nav` 15rem: the expanded sidebar, here the permanent drawer. */
    val Nav = 240.dp
}

/** `--od-radius` (brand/tokens.css): the corner of a panel; controls are squarer. */
object Radius {
    val Panel = 12.dp
    val Control = 8.dp
    val Small = 6.dp
}

/** The iPhone app's corners (`Theme.swift` 83-89): a pill 5, a chip 6, a control 10, a card 14, a sheet 22. */
object OdRadius {
    val Pill = 5.dp
    val Chip = 6.dp
    val Control = 10.dp
    val Card = 14.dp
    val Sheet = 22.dp
}
