package de.swovo.opendesk.ui.inbox

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Api
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.components.SlaState
import de.swovo.opendesk.ui.theme.Hue
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * What a row says about a ticket beyond its fields: the iPhone's `Ticket.awaitingReply`, `SLAState` and `ChatWait`
 * (`Models.swift`, `Formatting.swift`), as plain functions so they are tested without a screen.
 */

/** The customer wrote last and nobody has answered yet. */
fun Ticket.awaitingReply(): Boolean {
    if (status != TicketStatus.Open && status != TicketStatus.Pending) return false
    val last = RelativeTime.parse(lastCustomerMessageAt) ?: return false
    val any = RelativeTime.parse(lastMessageAt) ?: 0L
    return last >= any - 1000
}

fun Ticket.isSnoozed(nowMs: Long): Boolean = (RelativeTime.parse(snoozedUntil) ?: return false) > nowMs

/** 135 becomes "2h 15m", 2880 becomes "2d". */
fun minutesText(value: Double): String {
    val total = abs(value).roundToInt()
    if (total < 60) return "${total}m"
    val hours = total / 60
    val rest = total % 60
    if (hours < 24) return if (rest > 0) "${hours}h ${rest}m" else "${hours}h"
    val days = hours / 24
    val restHours = hours % 24
    return if (restHours > 0) "${days}d ${restHours}h" else "${days}d"
}

/** The SLA clock of a ticket: breached (red), due within the hour (amber) or on track. */
class SlaClock(val state: SlaState, val dueMs: Long, val firstResponse: Boolean) {
    fun label(nowMs: Long): String {
        val left = (dueMs - nowMs) / 60000.0
        return if (left < 0) minutesText(-left) + " over" else minutesText(left)
    }
}

fun slaOf(ticket: Ticket, nowMs: Long): SlaClock? {
    val sla = ticket.sla ?: return null
    if (ticket.status.isDone) return null
    val firstResponse = ticket.firstRespondedAt == null && sla.firstResponseDueAt != null
    val due = RelativeTime.parse(if (firstResponse) sla.firstResponseDueAt else sla.resolutionDueAt) ?: return null
    val left = due - nowMs
    val state = if (sla.breached || left < 0) SlaState.Breached else if (left < 3_600_000) SlaState.DueSoon else SlaState.OnTrack
    return SlaClock(state, due, firstResponse)
}

/** A live chat visitor waiting for a reply: calm while Ollie is on it, urgent once a person must answer. */
class ChatWaitInfo(val sinceMs: Long, val urgent: Boolean)

private const val OLLIE_GRACE_MS = 60_000L

fun chatWaitOf(ticket: Ticket, nowMs: Long, agentOn: Boolean = false): ChatWaitInfo? {
    if (ticket.channel != Channel.Chat || ticket.spam || (ticket.status != TicketStatus.Open && ticket.status != TicketStatus.Pending)) return null
    val handedOff = ticket.aiHandedOff
    val handoffAt = RelativeTime.parse((ticket.custom["ai_handoff_at"] as? JsonPrimitive)?.content)
    var since = RelativeTime.parse(ticket.waitingSince)
    if (since == null && handedOff && handoffAt != null) {
        val teamReplied = RelativeTime.parse(ticket.firstRespondedAt)?.let { it >= handoffAt } ?: false
        if (!teamReplied) since = handoffAt
    }
    since ?: return null
    val ollieOn = agentOn && !handedOff && ticket.assignee == null
    return ChatWaitInfo(since, urgent = !(ollieOn && nowMs - since < OLLIE_GRACE_MS))
}

/** 45s, 3m 12s, 1h 04m, 2d 3h. */
fun waitText(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    if (s < 60) return "${s}s"
    val m = s / 60
    if (m < 60) return "${m}m " + "%02d".format(s % 60) + "s"
    val h = m / 60
    if (h < 24) return "${h}h " + "%02d".format(m % 60) + "m"
    return "${h / 24}d ${h % 24}h"
}

fun firstName(name: String): String = name.trim().split(Regex("\\s+")).firstOrNull().orEmpty().ifEmpty { name }

/** A label colour name from the API (`LabelColor`), gray when unknown. */
fun labelHue(color: String?): Hue = Hue.entries.firstOrNull { it.name.equals(color, ignoreCase = true) } ?: Hue.Gray

/** The small mark for a channel the row names (email needs none, chat has its own badge). */
fun channelIcon(channel: Channel): ImageVector = when (channel) {
    Channel.Email -> Icons.Outlined.Mail
    Channel.Chat -> Icons.Outlined.ChatBubbleOutline
    Channel.Api -> Icons.Outlined.Api
    Channel.Portal -> Icons.Outlined.Language
    Channel.Phone -> Icons.Outlined.Call
    Channel.Whatsapp -> Icons.Outlined.ChatBubbleOutline
}
