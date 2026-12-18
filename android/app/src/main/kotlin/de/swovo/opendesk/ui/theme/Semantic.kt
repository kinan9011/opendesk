package de.swovo.opendesk.ui.theme

import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.NotificationKind
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.Severity
import de.swovo.opendesk.core.model.TicketStatus

/** Which hue means what, kept equal to the iPhone app (`Theme.swift` 157-231, `NotificationKindStyle.swift`). */

val TicketStatus.hue: Hue
    get() = when (this) {
        TicketStatus.Open -> Hue.Blue
        TicketStatus.Pending -> Hue.Amber
        TicketStatus.OnHold -> Hue.Violet
        TicketStatus.Solved -> Hue.Green
        TicketStatus.Closed -> Hue.Gray
    }

val Priority.hue: Hue
    get() = when (this) {
        Priority.Urgent -> Hue.Red
        Priority.High -> Hue.Orange
        Priority.Normal -> Hue.Blue
        Priority.Low -> Hue.Gray
    }

val Severity.hue: Hue
    get() = when (this) {
        Severity.Sev1 -> Hue.Red
        Severity.Sev2 -> Hue.Orange
        Severity.Sev3 -> Hue.Amber
        Severity.Sev4 -> Hue.Gray
    }

val Channel.hue: Hue
    get() = when (this) {
        Channel.Email -> Hue.Blue
        Channel.Chat -> Hue.Teal
        Channel.Api -> Hue.Violet
        Channel.Portal -> Hue.Indigo
        Channel.Phone -> Hue.Green
        Channel.Whatsapp -> Hue.Green
    }

val Role.hue: Hue
    get() = when (this) {
        Role.Owner -> Hue.Violet
        Role.Admin -> Hue.Indigo
        Role.Agent -> Hue.Blue
        Role.Viewer -> Hue.Gray
    }

val Availability.hue: Hue
    get() = when (this) {
        Availability.Online -> Hue.Green
        Availability.Away -> Hue.Amber
        Availability.Offline -> Hue.Gray
    }

val NotificationKind.hue: Hue
    get() = when (this) {
        NotificationKind.Assigned, NotificationKind.CollabAssigned -> Hue.Blue
        NotificationKind.NewTicket, NotificationKind.TeamJoined, NotificationKind.ImportFinished -> Hue.Green
        NotificationKind.Mentioned, NotificationKind.CollabMention, NotificationKind.WikiMention -> Hue.Indigo
        NotificationKind.CustomerReplied -> Hue.Teal
        NotificationKind.ThreadReplied -> Hue.Cyan
        NotificationKind.SlaBreached, NotificationKind.ScheduledReplyFailed, NotificationKind.ReplyNotDelivered, NotificationKind.AutoRechargeFailed,
        NotificationKind.AiKeyFailed, NotificationKind.AiBalanceOut, NotificationKind.SupportChannelUnhealthy -> Hue.Red
        NotificationKind.AiHandoff, NotificationKind.AiCapReached -> Hue.Violet
        NotificationKind.AiBalanceLow, NotificationKind.WikiReminder, NotificationKind.WikiComment -> Hue.Amber
    }

/** The hue of a person's or workspace's avatar: a djb2 hash of a stable seed, so it never changes between sessions or devices (`Theme.swift:94`). */
private val AvatarHues = listOf(Hue.Blue, Hue.Violet, Hue.Teal, Hue.Orange, Hue.Pink, Hue.Indigo, Hue.Green, Hue.Amber, Hue.Cyan, Hue.Rose)

fun avatarHue(seed: String): Hue {
    // 64-bit unsigned wrap-around, as the iPhone's `&*` and `&+` on a UInt64.
    var h = 5381L
    for (b in seed.toByteArray(Charsets.UTF_8)) h = h * 33 + (b.toLong() and 0xFF)
    return AvatarHues[java.lang.Long.remainderUnsigned(h, AvatarHues.size.toLong()).toInt()]
}
