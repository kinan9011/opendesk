package de.swovo.opendesk.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/**
 * The iPhone's floating glass (header buttons, the tab bar, the composer, toasts): a blurred, tinted pane over whatever scrolls
 * behind it. The shell marks the scrolling content with [glassSource]; a bar draws [glass] over it. Where the platform cannot
 * blur (before Android 12) Haze draws the same tint opaque enough to read, and a screen with no source (a preview, a test)
 * gets the translucent tint alone.
 */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

fun Modifier.glassSource(state: HazeState): Modifier = hazeSource(state)

@Composable
fun Modifier.glass(shape: Shape, tinted: Boolean = true, blur: Dp = 24.dp, state: HazeState? = LocalHazeState.current): Modifier {
    val c = OpendeskTheme.colors
    val tint = if (tinted) OpendeskTheme.extras.glassTint else Color.Transparent
    val base = this.clip(shape)
    val pane = if (state != null) {
        base.hazeEffect(state, HazeStyle(backgroundColor = c.surface, tint = HazeTint(tint), blurRadius = blur, noiseFactor = 0f, fallbackTint = HazeTint(c.surface.copy(alpha = 0.9f))))
    } else {
        base.background(c.surface.copy(alpha = 0.88f)).background(tint)
    }
    return pane.border(1.dp, Color.White.copy(alpha = if (OpendeskTheme.dark) 0.08f else 0.5f), shape)
}

/**
 * The fade behind a floating bar: the chrome grey solid at the bar, 85% over the first half and clear at the far edge, so a list
 * scrolls out from under the bar instead of being cut (`TicketView.swift:513`).
 */
@Composable
fun EdgeFade(modifier: Modifier = Modifier, height: Dp = 64.dp, fromTop: Boolean = true) {
    val chrome = OpendeskTheme.colors.chrome
    val stops = arrayOf(0f to chrome, 0.55f to chrome.copy(alpha = 0.85f), 1f to chrome.copy(alpha = 0f))
    Box(modifier.fillMaxWidth().height(height).background(if (fromTop) Brush.verticalGradient(*stops) else Brush.verticalGradient(*stops.map { (p, c) -> (1f - p) to c }.reversed().toTypedArray())))
}
