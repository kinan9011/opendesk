package de.swovo.opendesk.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.rememberPulse

/** A white card on the grey chrome: the iPhone's `Panel`, 14 rounded with a hairline, never a shadow. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(OdRadius.Card)
    Column(modifier.fillMaxWidth().clip(shape).background(OpendeskTheme.colors.surface).border(BorderStroke(1.dp, OpendeskTheme.colors.line), shape), content = content)
}

/** The small heading above a panel: 12.5 Medium grey, in sentence case, never capitals. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = OdType.text(12.5f, FontWeight.Medium), color = OpendeskTheme.colors.fg3, modifier = modifier.padding(start = 4.dp).semantics { heading() })
}

/** The line between two rows; [inset] is where it starts (under the text, past the icon). */
@Composable
fun Hairline(modifier: Modifier = Modifier, inset: Dp = 0.dp) {
    HorizontalDivider(modifier.padding(start = inset), thickness = 1.dp, color = OpendeskTheme.colors.lineSoft)
}

/** A short note: grey on a sunken card, or washed in a hue (a warning, a hint). */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier, hue: Hue = Hue.Gray, icon: ImageVector? = null) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Control)
    val gray = hue == Hue.Gray
    Row(
        modifier.fillMaxWidth().clip(shape).background(if (gray) c.sunken else hue.soft).border(BorderStroke(1.dp, if (gray) c.line else hue.line), shape).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = if (gray) c.fg3 else hue.text, modifier = Modifier.size(13.dp).padding(top = 2.dp))
        Text(text, style = OdType.footnote, color = if (gray) c.fg2 else hue.text)
    }
}

/**
 * The shared empty page: a tile with an icon, a title and a sentence (and the next step), never a lone icon.
 */
@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().padding(32.dp).testTag("empty-state"), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        if (icon != null) {
            val shape = RoundedCornerShape(16.dp)
            Box(Modifier.padding(bottom = 8.dp).size(56.dp).clip(shape).background(c.surface).border(BorderStroke(1.dp, c.line), shape), Alignment.Center) {
                Icon(icon, contentDescription = null, tint = c.fg3, modifier = Modifier.size(22.dp))
            }
        }
        Text(title, style = OdType.text(17f, FontWeight.SemiBold), textAlign = TextAlign.Center)
        Text(body, style = OdType.callout, color = c.fg3, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 300.dp))
        if (action != null) Box(Modifier.padding(top = 8.dp)) { action() }
    }
}

/** A failed load: the empty page with a way to try again. */
@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier, title: String = "Couldn't load this", retry: String = "Try again") {
    EmptyState(title, message, modifier, Icons.Outlined.WifiOff) { OutlineButton(retry, onRetry, fullWidth = false, height = 38.dp, tag = "retry") }
}

/** Rows that stand in for a list while it loads: a dot and two bars each, pulsing together. */
@Composable
fun SkeletonRows(modifier: Modifier = Modifier, rows: Int = 7) {
    val c = OpendeskTheme.colors
    val pulse = rememberPulse().value
    val first = listOf(120, 150, 96, 170)
    val gap = listOf(40, 80, 20, 60)
    Column(modifier.fillMaxWidth().alpha(pulse)) {
        for (i in 0 until rows) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 2.dp).size(14.dp).clip(RoundedCornerShape(50)).background(c.active))
                Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.height(11.dp).widthIn(max = first[i % 4].dp).fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(c.active))
                    Box(Modifier.height(11.dp).padding(end = gap[i % 4].dp).fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(c.hover))
                }
            }
            Hairline(inset = 42.dp)
        }
    }
}
