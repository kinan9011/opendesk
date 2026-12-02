package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.realtime.PresenceState
import de.swovo.opendesk.core.realtime.PresenceViewer
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.LabelChip
import de.swovo.opendesk.ui.components.LiveChatBadge
import de.swovo.opendesk.ui.components.OllieMark
import de.swovo.opendesk.ui.components.PriorityIcon
import de.swovo.opendesk.ui.components.SLAPill
import de.swovo.opendesk.ui.components.SeverityChip
import de.swovo.opendesk.ui.components.SlaState
import de.swovo.opendesk.ui.components.StatusIcon
import de.swovo.opendesk.ui.components.TicketNumber
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.components.WaitPill
import de.swovo.opendesk.ui.components.tapPressedOrHold
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.liveFlash
import de.swovo.opendesk.ui.theme.pressScale
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Ollie set the priority: its decision says it was applied, or the ticket was triaged at all (`ai_decisions`, `ai_triaged_at`). */
private fun Ticket.priorityByOllie(): Boolean {
    val applied = (((custom["ai_decisions"] as? JsonObject)?.get("fields") as? JsonObject)?.get("priority") as? JsonObject)?.get("applied") as? JsonPrimitive
    return applied?.content?.let { it == "true" } ?: (custom["ai_triaged_at"] != null)
}

/**
 * One ticket in a list (`TicketRow.swift`): status over priority in a left column, then the contact and its age, the subject, the
 * last words, and a line of pills. A ticket waiting for an answer reads bolder (weight, not a dot); a chat that needs a person
 * washes red with a bar at its edge. Teammates on it right now show in green; who it is assigned to sits at the end of the first line.
 */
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
    viewers: List<PresenceViewer> = emptyList(),
    hideAssignee: Boolean = false,
    agentOn: Boolean = false,
) {
    val c = OpendeskTheme.colors
    val wait = chatWaitOf(ticket, nowMs, agentOn)
    val urgent = wait?.urgent == true && ticket.assignee == null
    val unread = ticket.awaitingReply() || wait != null
    val sla = slaOf(ticket, nowMs)
    val red = Hue.Red
    val redSolid = red.solid
    val redSoft = red.soft
    val flash = Hue.Blue.solid.copy(alpha = 0.16f)
    val source = remember { MutableInteractionSource() }
    val bar = with(androidx.compose.ui.platform.LocalDensity.current) { 2.5.dp.toPx() }
    val base = when {
        checked || selected -> c.hover
        cursor -> c.hover
        else -> c.surface
    }
    Box(
        modifier.fillMaxWidth().background(base)
            .then(if (urgent) Modifier.drawBehind { drawRect(redSoft); drawRect(redSolid, size = Size(bar, size.height)) } else Modifier)
            .then(if (cursor) Modifier.border(1.dp, c.lineStrong) else Modifier)
            .liveFlash(ticket.updatedAt, flash)
            .pressScale(source, 0.995f)
            .tapPressedOrHold(source, onLongClick = onLongClick, role = Role.Button, onClick = onClick)
            .testTag("ticket-row-${ticket.id}"),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.Top) {
            if (selecting) SelectMark(checked, ticket.displaySubject, onClick, Modifier.padding(top = 1.dp), "ticket-check-${ticket.id}")
            Column(Modifier.padding(top = 2.dp).semantics(mergeDescendants = true) { contentDescription = "${ticket.status.title}, ${ticket.priority.title.lowercase()} priority" }, verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                StatusIcon(ticket.status, size = 15.dp)
                Box {
                    PriorityIcon(ticket.priority, size = 15.dp)
                    if (ticket.priorityByOllie()) OllieMark(9.dp, Modifier.offset(x = 5.dp, y = (-5).dp).align(Alignment.TopEnd).semantics { contentDescription = "Set by Ollie" })
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ticket.contactName, style = OdType.text(14f, if (unread) FontWeight.SemiBold else FontWeight.Normal), color = if (unread) c.fg else c.fg2,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (ticket.channel == Channel.Chat) LiveChatBadge(urgent = urgent)
                    else if (ticket.channel != Channel.Email) Icon(channelIcon(ticket.channel), contentDescription = null, tint = c.fg3, modifier = Modifier.size(11.dp))
                    Spacer(Modifier.weight(1f))
                    if (!hideAssignee) ticket.assignee?.let { Avatar(it.displayName, size = 18.dp, seed = it.id, modifier = Modifier.semantics { contentDescription = "Assigned to ${it.displayName}" }) }
                    Text(RelativeTime.ago(ticket.lastMessageAt, nowMs), style = OdType.mono(11f), color = c.fg3, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ticket.severity?.let { SeverityChip(it) }
                    Text(ticket.displaySubject, style = OdType.text(14f, if (unread) FontWeight.Medium else FontWeight.Normal), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (ticket.lastMessagePreview.isNotEmpty()) Text(ticket.lastMessagePreview, style = OdType.text(13f), color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    TicketNumber(ticket.number)
                    if (viewers.isNotEmpty()) LiveViewersPill(viewers)
                    if (wait != null) ChatWaitPill(wait, nowMs)
                    if (sla != null && sla.state != SlaState.OnTrack) SLAPill(sla.label(nowMs), sla.state)
                    if (ticket.isSnoozed(nowMs)) RelativeTime.parse(ticket.snoozedUntil)?.let { until -> TonePill(snoozeText(until, nowMs), Hue.Violet, icon = Icons.Outlined.Alarm) }
                    for (tag in ticket.tags.take(2)) LabelChip(tag.name, labelHue(tag.color))
                    if (ticket.tags.size > 2) Text("+${ticket.tags.size - 2}", style = OdType.mono(10.5f), color = c.fg3)
                }
            }
        }
        Hairline(Modifier.align(Alignment.BottomStart), inset = 40.dp)
    }
}

/** "Until 14:30" today, else "Until Mar 4". */
private fun snoozeText(untilMs: Long, nowMs: Long): String {
    val zone = ZoneId.systemDefault()
    val until = Instant.ofEpochMilli(untilMs).atZone(zone)
    val today = until.toLocalDate() == Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return "Until " + if (today) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(until) else DateTimeFormatter.ofPattern("MMM d").format(until)
}

/** A waiting chat visitor: violet while Ollie is on it, then a red clock of how long a person has been missing. */
@Composable
private fun ChatWaitPill(wait: ChatWaitInfo, nowMs: Long) {
    if (!wait.urgent) {
        WaitPill("Ollie is replying", customerWaiting = false)
        return
    }
    var now by remember { mutableLongStateOf(maxOf(nowMs, 0L)) }
    LaunchedEffect(wait.sinceMs) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    WaitPill(waitText(now - wait.sinceMs), customerWaiting = true)
}

/** Teammates on the ticket right now, in a green pill: "Ana viewing", "Ana replying...", "2 viewing". */
@Composable
fun LiveViewersPill(viewers: List<PresenceViewer>, modifier: Modifier = Modifier) {
    val green = Hue.Green
    val replying = viewers.firstOrNull { it.state == PresenceState.Replying }
    val label = when {
        viewers.size == 1 -> firstName(viewers[0].name) + if (replying == null) " viewing" else " replying…"
        replying != null -> firstName(replying.name) + " replying… +${viewers.size - 1}"
        else -> "${viewers.size} viewing"
    }
    Row(
        modifier.height(20.dp).clip(RoundedCornerShape(50)).background(green.soft).padding(start = 3.dp, end = 7.dp)
            .semantics { contentDescription = viewers.joinToString(", ") { "${it.name} is ${if (it.state == PresenceState.Replying) "replying" else "viewing"}" } },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
            for (v in viewers.take(3)) Box(Modifier.size(15.dp).clip(CircleShape).background(green.solid).padding(1.dp)) { Avatar(v.name, size = 13.dp, seed = v.userId) }
        }
        Text(label, style = OdType.text(11f, FontWeight.Medium), color = green.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 132.dp))
    }
}

/** The round check a row shows while tickets are being chosen. */
@Composable
fun SelectMark(checked: Boolean, label: String, onToggle: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    val c = OpendeskTheme.colors
    Box(
        modifier.size(22.dp).clip(CircleShape).background(if (checked) c.inverse else c.surface).border(1.5.dp, if (checked) c.inverse else c.lineStrong, CircleShape)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .let { if (tag != null) it.testTag(tag) else it }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { if (checked) Icon(Icons.Filled.Check, contentDescription = null, tint = c.inverseFg, modifier = Modifier.size(13.dp)) }
}
