package de.swovo.opendesk.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.Edge
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.OdVisible
import de.swovo.opendesk.ui.theme.glass
import kotlinx.coroutines.delay

class ToastMessage(val text: String, val error: Boolean, val action: Pair<String, () -> Unit>?)

/** What the screens ask to say something short ("Ticket solved", "Couldn't send"): one message at a time, the newest replaces the last. */
@Stable
class Toaster {
    var current by mutableStateOf<ToastMessage?>(null)
        private set

    fun show(text: String, error: Boolean = false, action: Pair<String, () -> Unit>? = null) { current = ToastMessage(text, error, action) }
    fun dismiss() { current = null }
}

val LocalToaster = staticCompositionLocalOf { Toaster() }

/** Draws the toaster's message at the top as a glass card, for 3.2 seconds (4.5 for an error); a tap dismisses it. Announced politely. */
@Composable
fun ToastHost(toaster: Toaster, modifier: Modifier = Modifier) {
    val message = toaster.current
    // The last message stays drawn while the card leaves, so it does not blank mid-fade.
    var last by remember { mutableStateOf<ToastMessage?>(null) }
    if (message != null) last = message
    LaunchedEffect(message) { if (message != null) { delay(if (message.error) 4500 else 3200); if (toaster.current === message) toaster.dismiss() } }
    Box(modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 6.dp), Alignment.TopCenter) {
        OdVisible(message != null, from = Edge.Top) {
            last?.let { ToastCard(it) { toaster.dismiss() } }
        }
    }
}

@Composable
private fun ToastCard(m: ToastMessage, onDismiss: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).glass(RoundedCornerShape(16.dp)).tap(onClick = onDismiss).padding(horizontal = 16.dp).testTag("toast")
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (m.error) Icons.Filled.Error else Icons.Filled.CheckCircle, contentDescription = null, tint = if (m.error) Hue.Red.solid else Hue.Green.solid, modifier = Modifier.size(20.dp))
        Text(m.text, style = OdType.text(14f, FontWeight.Medium), color = c.fg, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (m.action != null) Text(m.action.first, style = OdType.text(14f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.tap { m.action.second(); onDismiss() })
    }
}
