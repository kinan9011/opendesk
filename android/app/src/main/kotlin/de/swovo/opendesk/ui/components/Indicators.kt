package de.swovo.opendesk.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Severity
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.hue
import de.swovo.opendesk.ui.theme.rememberPing

/*
 * The iPhone's indicators (`Indicators.swift`): tinted pills, the status and priority marks drawn on a 16-unit grid, the
 * severity, SLA, label and live-chat badges. Colour is semantic and soft; a mark never relies on colour alone (each is a
 * different shape or carries its word).
 */

/** A tinted pill: 20 tall, the hue's wash behind its text, with an optional leading mark. */
@Composable
fun TonePill(text: String, hue: Hue, modifier: Modifier = Modifier, icon: ImageVector? = null, mark: (@Composable () -> Unit)? = null) {
    Row(
        modifier.height(20.dp).clip(RoundedCornerShape(OdRadius.Pill)).background(hue.soft).padding(start = if (icon != null || mark != null) 5.dp else 7.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = hue.text, modifier = Modifier.size(12.dp))
        mark?.invoke()
        Text(text, style = OdType.caption, color = hue.text, maxLines = 1)
    }
}

/** The status mark on a 16-unit grid: a ring and a dot (open), a half-filled ring (pending), a dashed ring and a pause (on hold), a disc with a tick (solved, closed). */
@Composable
fun StatusIcon(status: TicketStatus, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val color = status.hue.solid
    val cut = OpendeskTheme.colors.surface
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 16f
        val ring = Stroke(width = 1.5f * u)
        val mid = Offset(8f * u, 8f * u)
        when (status) {
            TicketStatus.Open -> { drawCircle(color, 5.75f * u, mid, style = ring); drawCircle(color, 2.25f * u, mid) }
            TicketStatus.Pending -> {
                drawCircle(color, 5.75f * u, mid, style = ring)
                val half = Path().apply { moveTo(8f * u, 4.25f * u); arcTo(androidx.compose.ui.geometry.Rect(mid, 3.75f * u), -90f, 180f, false); close() }
                drawPath(half, color)
            }
            TicketStatus.OnHold -> {
                drawCircle(color, 5.75f * u, mid, style = Stroke(width = 1.5f * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.4f * u, 1.9f * u))))
                drawRoundRect(color, Offset(6.2f * u, 5.8f * u), Size(1.3f * u, 4.4f * u), CornerRadius(0.6f * u))
                drawRoundRect(color, Offset(8.5f * u, 5.8f * u), Size(1.3f * u, 4.4f * u), CornerRadius(0.6f * u))
            }
            TicketStatus.Solved, TicketStatus.Closed -> {
                drawCircle(color, 6.5f * u, mid)
                val tick = Path().apply { moveTo(5.2f * u, 8.2f * u); lineTo(7.2f * u, 10.2f * u); lineTo(10.9f * u, 6f * u) }
                drawPath(tick, cut, style = Stroke(width = 1.5f * u, cap = StrokeCap.Round))
            }
        }
    }
}

/** The priority mark: three rising bars filled up to the level (low 1, normal 2, high 3), or a red square with an exclamation mark (urgent). */
@Composable
fun PriorityIcon(priority: Priority, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val color = priority.hue.solid
    val empty = OpendeskTheme.colors.lineStrong
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 16f
        if (priority == Priority.Urgent) {
            drawRoundRect(color, Offset(1.5f * u, 1.5f * u), Size(13f * u, 13f * u), CornerRadius(3f * u))
            drawLine(OdWhite, Offset(8f * u, 4.4f * u), Offset(8f * u, 8.6f * u), strokeWidth = 1.6f * u, cap = StrokeCap.Round)
            drawCircle(OdWhite, 0.95f * u, Offset(8f * u, 11.2f * u))
        } else {
            val level = when (priority) { Priority.Low -> 1; Priority.Normal -> 2; else -> 3 }
            val heights = floatArrayOf(4f, 7.5f, 11f)
            for (i in 0 until 3) {
                val h = heights[i] * u
                drawRoundRect(if (i < level) color else empty, Offset((2.25f + i * 4.25f) * u, 14f * u - h), Size(3f * u, h), CornerRadius(0.9f * u))
            }
        }
    }
}

@Composable
fun StatusPill(status: TicketStatus, modifier: Modifier = Modifier) =
    TonePill(status.title, status.hue, modifier, mark = { StatusIcon(status, size = 12.dp) })

@Composable
fun PriorityPill(priority: Priority, modifier: Modifier = Modifier) =
    TonePill(priority.title, priority.hue, modifier, mark = { PriorityIcon(priority, size = 12.dp) })

/** "S1" to "S4": a small mono chip. */
@Composable
fun SeverityChip(severity: Severity, modifier: Modifier = Modifier) {
    val hue = severity.hue
    Box(modifier.defaultMinSize(22.dp, 16.dp).clip(RoundedCornerShape(4.dp)).background(hue.soft).padding(horizontal = 3.dp), contentAlignment = Alignment.Center) {
        Text(severity.short, style = OdType.mono(10f, FontWeight.SemiBold), color = hue.text)
    }
}

enum class SlaState { Breached, DueSoon, OnTrack }

/** The SLA timer: breached red, due soon amber; on track draws no wash, grey text and a green dot. */
@Composable
fun SLAPill(text: String, state: SlaState, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val hue = when (state) { SlaState.Breached -> Hue.Red; SlaState.DueSoon -> Hue.Amber; SlaState.OnTrack -> Hue.Green }
    Row(
        modifier.height(18.dp).clip(RoundedCornerShape(4.dp)).then(if (state == SlaState.OnTrack) Modifier else Modifier.background(hue.soft)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(hue.solid))
        Text(text, style = OdType.mono(10.5f), color = if (state == SlaState.OnTrack) c.fg3 else hue.text, maxLines = 1)
    }
}

/** A label: a coloured dot and its name on a white chip with a hairline. */
@Composable
fun LabelChip(name: String, hue: Hue, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Pill)
    Row(
        modifier.height(21.dp).clip(shape).background(c.surface).border(BorderStroke(1.dp, c.line), shape).padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(hue.solid))
        Text(name, style = OdType.caption, color = c.fg2, maxLines = 1)
    }
}

/** "Live chat": blue, or red when a customer is waiting. */
@Composable
fun LiveChatBadge(modifier: Modifier = Modifier, urgent: Boolean = false, label: String = "Live chat") {
    val hue = if (urgent) Hue.Red else Hue.Blue
    Row(
        modifier.height(18.dp).clip(RoundedCornerShape(OdRadius.Pill)).background(hue.soft).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Filled.ChatBubble, contentDescription = null, tint = hue.text, modifier = Modifier.size(9.dp))
        Text(label, style = OdType.text(10.5f, FontWeight.Medium), color = hue.text, maxLines = 1)
    }
}

/** A live dot with a ripple that spreads and fades behind it. */
@Composable
fun PingDot(color: Color, modifier: Modifier = Modifier, size: Dp = 6.dp) {
    val phase = rememberPing().value
    Box(modifier.size(size * 2.4f), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).graphicsLayer { val s = 1f + 1.4f * phase; scaleX = s; scaleY = s; alpha = 0.7f * (1f - phase) }.background(color, CircleShape))
        Box(Modifier.size(size).background(color, CircleShape))
    }
}

/** A person waiting or a bot answering: violet "X is replying", or solid red with the wait so far. */
@Composable
fun WaitPill(text: String, modifier: Modifier = Modifier, customerWaiting: Boolean = false) {
    val shape = RoundedCornerShape(50)
    val fill = if (customerWaiting) Hue.Red.solid else Hue.Violet.soft
    val ink = if (customerWaiting) OdWhite else Hue.Violet.text
    Row(modifier.height(20.dp).clip(shape).background(fill).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.size(10.dp), contentAlignment = Alignment.Center) { PingDot(if (customerWaiting) OdWhite else Hue.Violet.solid, size = 4.dp) }
        Text(text, style = if (customerWaiting) OdType.mono(11f) else OdType.text(11f, FontWeight.Medium), color = ink, maxLines = 1)
    }
}

/** "#1234". */
@Composable
fun TicketNumber(number: Int, modifier: Modifier = Modifier) =
    Text("#$number", style = OdType.mono(11.5f), color = OpendeskTheme.colors.fg3, modifier = modifier)

/** The small "AI" tag beside Ollie's name. */
@Composable
fun AITag(modifier: Modifier = Modifier) {
    Box(modifier.height(16.dp).clip(RoundedCornerShape(OdRadius.Pill)).background(Hue.Violet.soft).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
        Text("AI", style = OdType.text(10f, FontWeight.SemiBold), color = Hue.Violet.text)
    }
}
