package de.swovo.opendesk.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** What a header's menu button does on a phone: opens the scope sheet (the iPhone's ☰). Null where the window has a rail or drawer. */
val LocalOpenScope = staticCompositionLocalOf<(() -> Unit)?> { null }

/** How far the floating tab bar reaches up from the bottom of the window, so a list can leave room for its last rows (zero while the bar is hidden or the window has no bar). */
val LocalTabBarInset = compositionLocalOf { 0.dp }

/** True where the content sits in the inset panel beside a rail or drawer: it needs no panel of its own. */
val LocalShellInset = staticCompositionLocalOf { false }

/** Screens ask the floating tab bar to step away (an open ticket, a bulk selection, a settings save bar); it returns when none does. */
@Stable
class TabBarHider {
    var hiders by mutableIntStateOf(0)
    val hidden: Boolean get() = hiders > 0
}

val LocalTabBarHider = staticCompositionLocalOf { TabBarHider() }

/** Hides the tab bar for as long as this is in the composition with [hide] true. */
@Composable
fun HideTabBar(hide: Boolean = true) {
    val hider = LocalTabBarHider.current
    DisposableEffect(hide) {
        if (hide) hider.hiders++
        onDispose { if (hide) hider.hiders-- }
    }
}

/** The white panel of a screen: rounded 14 at the top, square at the bottom where it runs under the tab bar, with a hairline round its top. */
@Composable
fun PanelSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(topStart = OdRadius.Card, topEnd = OdRadius.Card)
    Column(modifier.fillMaxSize().clip(shape).background(c.surface).border(BorderStroke(1.dp, c.line), shape).testTag("panel-surface")) { content() }
}

/**
 * A screen in the iPhone's layers: a header on the grey chrome, and below it the white panel the screen's content scrolls in.
 * Beside a rail or drawer the shell's inset panel is already white, so the header and the content just stack.
 */
@Composable
fun ChromeScreen(header: @Composable () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (LocalShellInset.current) {
        Column(modifier.fillMaxSize()) { header(); content() }
    } else {
        Column(modifier.fillMaxSize().background(OpendeskTheme.colors.chrome).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
            header()
            PanelSurface(Modifier.weight(1f)) { content() }
        }
    }
}


/**
 * The Account tab's frame (`AccountView`): its menu sits straight on the grey chrome, and a page opened from it is the white panel
 * ([panel] true). One frame that only changes its look, so the move from the menu to a page keeps what is inside. Clear of the tab
 * bar either way. Beside a rail or drawer the shell's inset panel is already there, so this adds nothing.
 */
@Composable
fun ChromeMenuScreen(panel: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (LocalShellInset.current) {
        Box(modifier.fillMaxSize()) { content() }
        return
    }
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(topStart = OdRadius.Card, topEnd = OdRadius.Card)
    Box(
        modifier.fillMaxSize().background(c.chrome).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .then(if (panel) Modifier.clip(shape).background(c.surface).border(BorderStroke(1.dp, c.line), shape).testTag("panel-surface") else Modifier)
            .padding(bottom = LocalTabBarInset.current),
    ) { content() }
}
