package de.swovo.opendesk.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalOdColors = staticCompositionLocalOf { OdColors.Light }

/** The opendesk palette of the current theme, beside `MaterialTheme.colorScheme`. */
object OpendeskTheme {
    val colors: OdPalette
        @Composable @ReadOnlyComposable get() = LocalOdColors.current
}

private fun scheme(p: OdPalette, dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p.inverse,
        onPrimary = p.inverseFg,
        primaryContainer = p.active,
        onPrimaryContainer = p.fg,
        secondary = p.fg2,
        onSecondary = p.inverseFg,
        secondaryContainer = p.active,
        onSecondaryContainer = p.fg,
        tertiary = p.violet,
        onTertiary = p.inverseFg,
        background = p.chrome,
        onBackground = p.fg,
        surface = p.surface,
        onSurface = p.fg,
        surfaceVariant = p.sunken,
        onSurfaceVariant = p.fg3,
        surfaceTint = p.inverse,
        surfaceContainerLowest = p.surface,
        surfaceContainerLow = p.chrome,
        surfaceContainer = p.chrome,
        surfaceContainerHigh = p.raised,
        surfaceContainerHighest = p.raised,
        outline = p.lineStrong,
        outlineVariant = p.line,
        error = p.danger,
        onError = p.inverseFg,
        scrim = p.fg,
    )
}

private val OpendeskShapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.Small),
    small = RoundedCornerShape(Radius.Small),
    medium = RoundedCornerShape(Radius.Control),
    large = RoundedCornerShape(Radius.Panel),
    extraLarge = RoundedCornerShape(Radius.Panel),
)

/** Light and dark follow the system; `dark` is injectable for tests and previews. */
@Composable
fun OpendeskTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) OdColors.Dark else OdColors.Light
    CompositionLocalProvider(LocalOdColors provides palette) {
        MaterialTheme(
            colorScheme = scheme(palette, dark),
            typography = OpendeskTypography,
            shapes = OpendeskShapes,
            content = content,
        )
    }
}
