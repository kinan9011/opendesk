package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.SelectBox
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.theme.OpendeskTheme

fun statusTone(status: TicketStatus): Tone = when (status) {
    TicketStatus.Open -> Tone.Info
    TicketStatus.Pending -> Tone.Warn
    TicketStatus.OnHold -> Tone.Neutral
    TicketStatus.Solved -> Tone.Ok
    TicketStatus.Closed -> Tone.Neutral
}

fun priorityTone(priority: Priority): Tone? = when (priority) {
    Priority.Urgent -> Tone.Danger
    Priority.High -> Tone.Warn
    else -> null
}

/** One ticket in a list: who wrote, the subject, a line of the last message, tinted status and priority, and its age. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TicketRow(
    ticket: Ticket,
    selected: Boolean,
    cursor: Boolean = false,
    selecting: Boolean,
    checked: Boolean,
    nowMs: Long,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OpendeskTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .background(if (selected) c.active else if (cursor) c.hover else c.surface)
            .then(if (cursor) Modifier.border(1.dp, c.lineStrong) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = androidx.compose.ui.semantics.Role.Button)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("ticket-row-${ticket.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (selecting) SelectBox(checked, { onClick() }, ticket.displaySubject, Modifier.padding(top = 2.dp), tag = "ticket-check-${ticket.id}")
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (ticket.waitingSince != null) androidx.compose.foundation.layout.Box(Modifier.size(7.dp).clip(CircleShape).background(c.info))
                Text(ticket.contactName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(RelativeTime.ago(ticket.lastMessageAt, nowMs), style = MaterialTheme.typography.labelSmall, color = c.fg3)
            }
            Text(ticket.displaySubject, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ticket.lastMessagePreview.isNotEmpty()) {
                Text(ticket.lastMessagePreview, style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("#${ticket.number}", style = MaterialTheme.typography.labelSmall, color = c.fg3)
                Pill(ticket.status.title, statusTone(ticket.status))
                priorityTone(ticket.priority)?.let { Pill(ticket.priority.title, it) }
                if (ticket.sla?.breached == true) Pill("SLA", Tone.Danger)
                ticket.assignee?.let { Text(it.displayName, style = MaterialTheme.typography.labelSmall, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}
