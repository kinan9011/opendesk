package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.PriorityIcon
import de.swovo.opendesk.ui.components.SLAPill
import de.swovo.opendesk.ui.components.SeverityChip
import de.swovo.opendesk.ui.components.StatusIcon
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.inbox.labelHue
import de.swovo.opendesk.ui.inbox.slaOf
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * A ticket field as a chip (`PropertyChip`): 26 tall, a mark and the value, tinted when the value carries meaning (a label's colour)
 * and white with a hairline otherwise. A tap opens that field's picker; with no [onClick] it only informs. [dashed] draws the
 * "add" chip with a broken edge.
 */
@Composable
fun PropertyChip(text: String?, modifier: Modifier = Modifier, hue: Hue? = null, dashed: Boolean = false, onClick: (() -> Unit)? = null, tag: String? = null, mark: (@Composable () -> Unit)? = null) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Chip)
    val fill = hue?.soft ?: c.surface
    val edge = hue?.line ?: c.line
    val ink = hue?.text ?: c.fg
    val edged = if (dashed) Modifier.drawBehind {
        drawRoundRect(c.lineStrong, cornerRadius = CornerRadius(6.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
    } else Modifier.border(1.dp, edge, shape)
    Row(
        modifier.defaultMinSize(minWidth = if (text == null) 48.dp else 0.dp, minHeight = 26.dp).height(26.dp).clip(shape).background(fill, shape).then(edged)
            .then(if (onClick != null) Modifier.tap(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        horizontalArrangement = if (text == null) Arrangement.Center else Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        mark?.invoke()
        if (text != null) Text(text, style = OdType.text(12.5f, FontWeight.Medium), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The ticket's fields under its subject: status, priority, severity, assignee, team, SLA, labels and a dashed add. Each opens its picker. */
@Composable
fun PropertyChips(ticket: Ticket, lookups: WorkspaceLookups, actions: TicketActions?, nowMs: Long, modifier: Modifier = Modifier) {
    val pick: (TicketActions.Field) -> (() -> Unit)? = { f -> actions?.let { a -> { a.pick(f) } } }
    // One scrolling line: a wrapped second row would put the 48 dp touch areas of two chips on top of each other.
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        PropertyChip(ticket.status.title, onClick = pick(TicketActions.Field.Status), tag = "chip-status", mark = { StatusIcon(ticket.status, size = 14.dp) })
        PropertyChip(ticket.priority.title, onClick = pick(TicketActions.Field.Priority), tag = "chip-priority", mark = { PriorityIcon(ticket.priority, size = 14.dp) })
        ticket.severity?.let { SeverityChip(it) }
        val assignee = ticket.assignee
        PropertyChip(assignee?.displayName ?: stringResource(R.string.details_unassigned), onClick = pick(TicketActions.Field.Assignee), tag = "chip-assignee", mark = assignee?.let { { Avatar(it.displayName, size = 16.dp) } })
        lookups.teams.firstOrNull { it.id == ticket.teamId }?.let { PropertyChip(it.name, onClick = pick(TicketActions.Field.Team), tag = "chip-team") }
        slaOf(ticket, nowMs)?.let { SLAPill(it.label(nowMs), it.state) }
        for (t in ticket.tags) PropertyChip(t.name, hue = labelHue(t.color), onClick = pick(TicketActions.Field.Labels))
        if (actions != null) PropertyChip(null, dashed = true, onClick = pick(TicketActions.Field.Labels), tag = "chip-add-label", mark = {
            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.tp_add_label), tint = OpendeskTheme.colors.fg3, modifier = Modifier.size(14.dp).padding(0.dp))
        })
    }
}
