package de.swovo.opendesk.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** Whether the theme in force is the dark one (the palette itself does not say). */
val LocalDarkTheme = staticCompositionLocalOf { false }

/**
 * The iPhone app's tone palette (`ios/Opendesk/DesignSystem/Theme.swift`): fifteen hues, each a solid for marks and dots, a 10%
 * wash, an 18% line, and a text colour that is the solid pulled toward the ink. Colour is semantic and soft: status, priority,
 * severity, labels, sentiment, AI (violet).
 *
 * The text colour is the iPhone's 18% pull toward the ink, taken further in light mode for the hues whose solid is too light to
 * read on its own wash (`ContrastTest` computes 4.5:1 for every hue over every ground a pill sits on).
 */
enum class Hue(private val light: Long, private val dark: Long, private val lightTextPull: Float) {
    Gray(0xFF737373, 0xFFA3A3A3, 0.18f),
    Red(0xFFE03131, 0xFFFF6B6B, 0.20f),
    Orange(0xFFE8590C, 0xFFFF8A4C, 0.28f),
    Amber(0xFFD48806, 0xFFF5B53D, 0.36f),
    Yellow(0xFFD9A404, 0xFFFFD43B, 0.44f),
    Lime(0xFF5C940D, 0xFFA9E34B, 0.28f),
    Green(0xFF12A150, 0xFF3DD68C, 0.32f),
    Teal(0xFF0C9488, 0xFF2DD4BF, 0.26f),
    Cyan(0xFF0C8599, 0xFF66D9E8, 0.20f),
    Blue(0xFF2B6CF0, 0xFF6B9BFF, 0.18f),
    Indigo(0xFF4C5FD5, 0xFF91A7FF, 0.18f),
    Violet(0xFF7048E8, 0xFF9D85FF, 0.18f),
    Purple(0xFF9C36B5, 0xFFDA77F2, 0.18f),
    Pink(0xFFD6336C, 0xFFF472B6, 0.18f),
    Rose(0xFFE64980, 0xFFFF8FAB, 0.28f);

    fun solid(dark: Boolean): Color = Color(if (dark) this.dark else light)
    fun soft(dark: Boolean): Color = solid(dark).copy(alpha = SOFT)
    fun line(dark: Boolean): Color = solid(dark).copy(alpha = LINE)

    /** The colour for text on [soft]. */
    fun text(dark: Boolean): Color = lerp(solid(dark), if (dark) OdColors.Dark.fg else OdColors.Light.fg, if (dark) 0.18f else lightTextPull)

    val solid: Color @Composable @ReadOnlyComposable get() = solid(LocalDarkTheme.current)
    val soft: Color @Composable @ReadOnlyComposable get() = soft(LocalDarkTheme.current)
    val line: Color @Composable @ReadOnlyComposable get() = line(LocalDarkTheme.current)
    val text: Color @Composable @ReadOnlyComposable get() = text(LocalDarkTheme.current)

    companion object {
        const val SOFT = 0.10f
        const val LINE = 0.18f
    }
}

/** The colours of the iPhone's message cards, floating glass and mascot, which the web palette has no name for. */
@Immutable
class OdExtras(
    /** A team reply's card and its border. */
    val reply: Color,
    val replyLine: Color,
    /** An internal note's card and its dashed border. */
    val note: Color,
    val noteLine: Color,
    /** The tint of floating glass bars. */
    val glassTint: Color,
)

object OdExtraColors {
    val Light = OdExtras(
        reply = Color(0xFFF4F8FF), replyLine = Color(0xFFBED5FF),
        note = Color(0xFFFBF3EA), noteLine = Color(0xFFE7B882),
        glassTint = Color(0xFFFFFFFF).copy(alpha = 0.55f),
    )
    val Dark = OdExtras(
        reply = Color(0xFF222630), replyLine = Color(0xFF364565),
        note = Color(0xFF2F2B26), noteLine = Color(0xFF7F6437),
        glassTint = Color(0xFF191919).copy(alpha = 0.55f),
    )
}

val LocalOdExtras = staticCompositionLocalOf { OdExtraColors.Light }

/** The three colours of Ollie's blob in a mood (`Brand.swift`): a light stop, the body and a deep stop. */
@Immutable
class OllieColors(val a: Color, val b: Color, val c: Color)

object OllieMoods {
    fun idle(dark: Boolean) = if (dark) OllieColors(Color(0xFFDDD3FF), Color(0xFF8B6CF6), Color(0xFF5131D0)) else OllieColors(Color(0xFFC9BCFF), Color(0xFF7048E8), Color(0xFF3F22A6))
    val Attention = OllieColors(Color(0xFFFDE68A), Color(0xFFF59E0B), Color(0xFFC2410C))
    val Done = OllieColors(Color(0xFFA7F3D0), Color(0xFF10B981), Color(0xFF047857))
    fun muted(dark: Boolean) = if (dark) OllieColors(Color(0xFF6B6680), Color(0xFF464157), Color(0xFF2F2B3C)) else OllieColors(Color(0xFFE7E3F3), Color(0xFFA8A1BD), Color(0xFF7D7792))
}

/** The sky colours of the sign-in painting and the gradient laid over it (`AuthScene.swift`). */
object AuthSky {
    val Roadside = Color(0xFF13348C)
    val Meadow = Color(0xFF2C5FA8)
    val BigCloud = Color(0xFF3466B0)
    val SkyFields = Color(0xFF2F63B4)
    val Plains = Color(0xFF2251D0)
    val Ink = Color(0xFF102E74)
    val Night = Color(0xFF000000).copy(alpha = 0.26f)
}

/** White, for what is drawn on a solid tone or on Ollie's body (a count on a blue badge, the pale eyes); text on a surface never uses it. */
val OdWhite: Color = Color.White
