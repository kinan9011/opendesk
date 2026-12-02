package de.swovo.opendesk.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import de.swovo.opendesk.R

/** Geist and Geist Mono (SIL OFL, `assets/licenses/Geist-OFL.txt`), the brand fonts. */
val GeistFamily = FontFamily(
    Font(R.font.geist_regular, FontWeight.Normal),
    Font(R.font.geist_medium, FontWeight.Medium),
    Font(R.font.geist_semibold, FontWeight.SemiBold),
    Font(R.font.geist_bold, FontWeight.Bold),
)

val GeistMonoFamily = FontFamily(
    Font(R.font.geist_mono_regular, FontWeight.Normal),
    Font(R.font.geist_mono_medium, FontWeight.Medium),
)

private fun geist(size: Float, weight: FontWeight, tracking: Float = 0f) =
    TextStyle(fontFamily = GeistFamily, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.4f).sp, letterSpacing = tracking.em)

/**
 * The iPhone app's type scale (`Typography.swift`): Geist throughout, headings tracked at -0.02 em, Geist Mono for ticket
 * numbers, times, counts and timers. Sizes are `sp`, so they follow the system font size like Dynamic Type.
 */
object OdType {
    val largeTitle = geist(28f, FontWeight.SemiBold, -0.02f)
    val title = geist(20f, FontWeight.SemiBold, -0.02f)
    val headline = geist(16f, FontWeight.SemiBold, -0.02f)
    val body = geist(15.5f, FontWeight.Normal)
    val bodyMedium = geist(15.5f, FontWeight.Medium)
    val callout = geist(14f, FontWeight.Normal)
    val subheadline = geist(13.5f, FontWeight.Normal)
    val footnote = geist(12.5f, FontWeight.Normal)
    val caption = geist(11.5f, FontWeight.Medium)

    /** Any size and weight, for the places the iPhone sets its own (a header title is 19 SemiBold, a pill 11.5 Medium). */
    fun text(size: Float, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) = geist(size, weight, tracking)

    /** Geist Mono with tabular figures: a column of times or counts does not jitter as the digits change. */
    fun mono(size: Float, weight: FontWeight = FontWeight.Normal) = TextStyle(
        fontFamily = GeistMonoFamily, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.35f).sp, fontFeatureSettings = "tnum",
    )
}

/** Every Material style is one of the iPhone's, so screens that still use `MaterialTheme.typography` read the same. */
val OpendeskTypography = Typography(
    displayLarge = geist(48f, FontWeight.SemiBold, -0.04f),
    displayMedium = geist(40f, FontWeight.SemiBold, -0.04f),
    displaySmall = geist(32f, FontWeight.SemiBold, -0.03f),
    headlineLarge = OdType.largeTitle,
    headlineMedium = geist(24f, FontWeight.SemiBold, -0.02f),
    headlineSmall = OdType.title,
    titleLarge = OdType.title,
    titleMedium = OdType.headline,
    titleSmall = geist(14f, FontWeight.Medium),
    bodyLarge = OdType.body,
    bodyMedium = OdType.callout,
    bodySmall = OdType.footnote,
    labelLarge = geist(14f, FontWeight.Medium),
    labelMedium = geist(12.5f, FontWeight.Medium),
    labelSmall = OdType.caption,
)
