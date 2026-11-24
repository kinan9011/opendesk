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

private fun geist(size: Int, weight: FontWeight, line: Int, tracking: Float = 0f) =
    TextStyle(fontFamily = GeistFamily, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.em)

/** Dense and calm: body text is 14 sp, headings track tighter like the web's display text. */
val OpendeskTypography = Typography(
    displayLarge = geist(48, FontWeight.SemiBold, 54, -0.04f),
    displayMedium = geist(40, FontWeight.SemiBold, 46, -0.04f),
    displaySmall = geist(32, FontWeight.SemiBold, 38, -0.04f),
    headlineLarge = geist(28, FontWeight.SemiBold, 34, -0.03f),
    headlineMedium = geist(24, FontWeight.SemiBold, 30, -0.03f),
    headlineSmall = geist(20, FontWeight.SemiBold, 26, -0.02f),
    titleLarge = geist(18, FontWeight.SemiBold, 24, -0.01f),
    titleMedium = geist(16, FontWeight.Medium, 22),
    titleSmall = geist(14, FontWeight.Medium, 20),
    bodyLarge = geist(15, FontWeight.Normal, 22),
    bodyMedium = geist(14, FontWeight.Normal, 20),
    bodySmall = geist(12, FontWeight.Normal, 16),
    labelLarge = geist(14, FontWeight.Medium, 20),
    labelMedium = geist(12, FontWeight.Medium, 16, 0.02f),
    labelSmall = geist(11, FontWeight.Medium, 16, 0.06f),
)
