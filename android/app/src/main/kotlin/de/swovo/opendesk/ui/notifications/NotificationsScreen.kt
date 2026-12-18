package de.swovo.opendesk.ui.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.ForwardToInbox
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoveToInbox
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Reply
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.model.NotificationKind
import de.swovo.opendesk.core.model.get
import de.swovo.opendesk.core.model.string
import de.swovo.opendesk.core.stores.NotificationsState
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.GlassCircleButton
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Segment
import de.swovo.opendesk.ui.components.Segmented
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.hue
import de.swovo.opendesk.ui.theme.rememberHaptics
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Where a tap on a notification goes, as the web's `notificationPath`. */
sealed interface NotificationTarget {
    data class Ticket(val id: String) : NotificationTarget
    /** A wiki page (and the comment thread of the notification), by ids that passed the id check; null when the notification named none. */
    data class Wiki(val pageId: String?, val threadId: String?) : NotificationTarget
    data object Mail : NotificationTarget
    /** A page of the web app (settings), opened in a browser tab on the instance's own address. */
    data class Web(val path: String) : NotificationTarget
    data object None : NotificationTarget
}

object NotificationStyle {
    fun tone(n: AppNotification): Tone = when (n.kind) {
        NotificationKind.Assigned, NotificationKind.CollabAssigned -> Tone.Info
        NotificationKind.NewTicket -> Tone.Ok
        NotificationKind.ImportFinished -> when (n.data["status"].string) { "completed" -> Tone.Ok; "needs_credentials" -> Tone.Warn; else -> Tone.Danger }
        NotificationKind.Mentioned, NotificationKind.CollabMention, NotificationKind.WikiMention -> Tone.Violet
        NotificationKind.CustomerReplied, NotificationKind.WikiComment, NotificationKind.ThreadReplied, NotificationKind.TeamJoined -> Tone.Info
        NotificationKind.SlaBreached, NotificationKind.ScheduledReplyFailed, NotificationKind.ReplyNotDelivered, NotificationKind.AiBalanceOut, NotificationKind.AutoRechargeFailed,
        NotificationKind.AiKeyFailed, NotificationKind.SupportChannelUnhealthy -> Tone.Danger
        NotificationKind.AiHandoff, NotificationKind.AiCapReached -> Tone.Violet
        NotificationKind.AiBalanceLow, NotificationKind.WikiReminder -> Tone.Warn
        null -> Tone.Neutral
    }

    /** The hue of a kind (`NotificationKindStyle.swift`): an import is green when done, amber when it needs credentials, red when it stopped. */
    fun hue(n: AppNotification): Hue = when {
        n.kind == NotificationKind.ImportFinished -> when (n.data["status"].string) { "completed" -> Hue.Green; "needs_credentials" -> Hue.Amber; else -> Hue.Red }
        else -> n.kind?.hue ?: Hue.Gray
    }

    /** The symbol of a kind (`NotificationKind.symbol`, `Models.swift`), as a Material icon. */
    fun icon(n: AppNotification): ImageVector = when (n.kind) {
        NotificationKind.Assigned -> Icons.Outlined.PersonAdd
        NotificationKind.NewTicket -> Icons.Outlined.MoveToInbox
        NotificationKind.Mentioned, NotificationKind.CollabMention, NotificationKind.WikiMention -> Icons.Outlined.AlternateEmail
        NotificationKind.CustomerReplied -> Icons.Outlined.Reply
        NotificationKind.SlaBreached -> Icons.Outlined.AccessTime
        NotificationKind.ScheduledReplyFailed -> Icons.Outlined.History
        NotificationKind.ReplyNotDelivered -> Icons.Outlined.ErrorOutline
        NotificationKind.AiHandoff -> Icons.Outlined.PanTool
        NotificationKind.AiCapReached, NotificationKind.AiKeyFailed -> Icons.Outlined.AutoAwesome
        NotificationKind.AiBalanceLow, NotificationKind.AiBalanceOut, NotificationKind.AutoRechargeFailed -> Icons.Outlined.CreditCard
        NotificationKind.TeamJoined -> Icons.Outlined.Groups
        NotificationKind.ImportFinished -> Icons.Outlined.Download
        NotificationKind.SupportChannelUnhealthy -> Icons.Outlined.WarningAmber
        NotificationKind.ThreadReplied -> Icons.Outlined.Forum
        NotificationKind.CollabAssigned -> Icons.Outlined.ForwardToInbox
        NotificationKind.WikiComment -> Icons.Outlined.ChatBubbleOutline
        NotificationKind.WikiReminder -> Icons.Outlined.Alarm
        null -> Icons.Outlined.Notifications
    }

    /** The person behind it, when there is one (for the avatar): id and name. */
    fun actor(n: AppNotification): Pair<String, String>? {
        for (key in listOf("actor", "contact", "user", "from")) {
            val name = n.data[key]["name"].string?.takeIf { it.isNotEmpty() } ?: continue
            return (n.data[key]["id"].string ?: name) to name
        }
        if (n.kind == NotificationKind.ThreadReplied) n.data["from"]["email"].string?.takeIf { it.isNotEmpty() }?.let { return it to it }
        return null
    }

    private fun segment(id: String) = java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")

    fun target(n: AppNotification): NotificationTarget = when (n.kind) {
        NotificationKind.CollabAssigned, NotificationKind.CollabMention -> NotificationTarget.Mail
        NotificationKind.AiCapReached -> NotificationTarget.Web("/settings/ai/behaviour")
        NotificationKind.AiKeyFailed -> NotificationTarget.Web("/settings/ai")
        NotificationKind.AiBalanceLow, NotificationKind.AiBalanceOut, NotificationKind.AutoRechargeFailed -> NotificationTarget.Web("/settings/billing")
        NotificationKind.TeamJoined -> (n.data["team"]["id"].string ?: n.data["team_id"].string)?.takeIf { it.isNotEmpty() }?.let { NotificationTarget.Web("/settings/teams/${segment(it)}") } ?: NotificationTarget.Web("/settings/teams")
        NotificationKind.ImportFinished -> n.data["import_id"].string?.takeIf { it.isNotEmpty() }?.let { NotificationTarget.Web("/settings/import?id=${segment(it)}") } ?: NotificationTarget.Web("/settings/import")
        NotificationKind.SupportChannelUnhealthy -> NotificationTarget.Web("/settings/support-channels")
        NotificationKind.WikiMention, NotificationKind.WikiComment, NotificationKind.WikiReminder ->
            NotificationTarget.Wiki(n.data["page_id"].string?.takeIf(de.swovo.opendesk.core.support.Ids::ok), n.data["thread_id"].string?.takeIf(de.swovo.opendesk.core.support.Ids::ok))
        else -> n.ticket?.id?.let { NotificationTarget.Ticket(it) } ?: NotificationTarget.None
    }

    /** The line under the title: the ticket it is about, or the subject or page. */
    fun context(n: AppNotification): String? =
        n.ticket?.let { "#${it.number} ${it.subject}" } ?: n.data["subject"].string?.takeIf { it.isNotEmpty() } ?: n.data["page_title"].string?.takeIf { it.isNotEmpty() }

    /** The day a notification belongs under: "Today", "Yesterday", "Monday, Oct 6" or "Oct 6, 2024" (`Format.dayLabel`). */
    fun dayKey(iso: String?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): DayKey {
        val at = RelativeTime.parse(iso) ?: return DayKey.Other("")
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when {
            day == today -> DayKey.Today
            day == today.minusDays(1) -> DayKey.Yesterday
            day.year == today.year -> DayKey.Other(DateTimeFormatter.ofPattern("EEEE, MMM d", java.util.Locale.getDefault()).format(day))
            else -> DayKey.Other(DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.getDefault()).format(day))
        }
    }

    sealed interface DayKey {
        data object Today : DayKey
        data object Yesterday : DayKey
        data class Other(val label: String) : DayKey
    }
}

class NotificationCallbacks(
    val onOpen: (AppNotification) -> Unit = {},
    val onMarkAllRead: () -> Unit = {},
    val onUnreadOnly: (Boolean) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
    /** One notification marked read without opening it (a swipe, or the row's accessibility action). */
    val onMarkRead: (AppNotification) -> Unit = {},
    /** Pull to refresh. */
    val onRefresh: () -> Unit = {},
    /** The notification settings (what reaches email, phone and desktop). */
    val onSettings: () -> Unit = {},
)

/** The Notifications tab (`NotificationsView.swift`): a glass header over the chrome, All and Unread, and everything that asked for you on the panel, grouped by day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(state: NotificationsState, callbacks: NotificationCallbacks, nowMs: Long, modifier: Modifier = Modifier, pushNotice: (@Composable () -> Unit)? = null) {
    val c = OpendeskTheme.colors
    val subtitle = when {
        state.unread > 0 -> stringResource(R.string.notifications_unread_count, state.unread)
        state.loadedOnce -> stringResource(R.string.notifications_all_caught_up)
        else -> null
    }
    val loading = stringResource(R.string.busy_loading)
    ChromeScreen(
        header = {
            Column {
                GlassHeaderBar(
                    stringResource(R.string.nav_notifications), subtitle = subtitle, onMenu = null,
                    trailing = {
                        if (state.unread > 0) GlassCircleButton(Icons.Outlined.DoneAll, stringResource(R.string.notifications_mark_all), callbacks.onMarkAllRead, tag = "notifications-mark-all")
                        GlassCircleButton(Icons.Outlined.Tune, stringResource(R.string.notifications_settings), callbacks.onSettings, tag = "notifications-settings")
                    },
                )
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 2.dp)) {
                    Segmented(
                        listOf(
                            Segment(stringResource(R.string.notifications_all), tag = "notifications-all"),
                            Segment(
                                if (state.unread > 0) stringResource(R.string.notifications_unread_with_count, state.unread) else stringResource(R.string.notifications_unread),
                                dot = if (state.unread > 0) Hue.Blue else null, tag = "notifications-unread",
                            ),
                        ),
                        if (state.unreadOnly) 1 else 0, { callbacks.onUnreadOnly(it == 1) },
                    )
                }
                if (pushNotice != null) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 4.dp)) { pushNotice() }
            }
        },
        modifier = modifier.testTag("notifications"),
    ) {
        Box(Modifier.fillMaxSize()) {
            when {
                !state.loadedOnce -> Box(Modifier.fillMaxSize().testTag("notifications-loading").semantics { contentDescription = loading; liveRegion = LiveRegionMode.Polite }) { SkeletonRows(rows = 8) }
                state.error != null && state.items.isEmpty() -> EmptyState(
                    stringResource(R.string.notifications_error), state.error, icon = Icons.Outlined.WifiOff,
                    action = { OutlineButton(stringResource(R.string.action_try_again), callbacks.onRetry, fullWidth = false, height = 38.dp, tag = "notifications-retry") },
                )
                else -> {
                    val list = rememberLazyListState()
                    val more by rememberUpdatedState(callbacks.onLoadMore)
                    val nearEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 6 } }
                    LaunchedEffect(nearEnd, state.nextCursor, state.items.size) { if (nearEnd && state.nextCursor != null) more() }
                    val days = remember(state.items, nowMs) { state.items.groupBy { NotificationStyle.dayKey(it.createdAt, nowMs) }.toList() }
                    PullToRefreshBox(state.loading && state.loadedOnce && state.items.isNotEmpty(), callbacks.onRefresh, Modifier.fillMaxSize()) {
                        LazyColumn(Modifier.fillMaxSize().testTag("notification-list"), list, contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
                            days.forEachIndexed { index, (day, rows) ->
                                item(key = "day:$index:$day") { DayHeader(day, first = index == 0) }
                                items(rows, key = { it.id }) { n -> NotificationRow(n, nowMs, { callbacks.onOpen(n) }, onMarkRead = { callbacks.onMarkRead(n) }) }
                            }
                            if (state.loadingMore) item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { de.swovo.opendesk.ui.components.Busy(color = c.fg3) } }
                            if (state.items.isEmpty()) item(key = "empty") {
                                if (state.unreadOnly) EmptyState(
                                    stringResource(R.string.notifications_none_unread), stringResource(R.string.notifications_empty_unread_body), Modifier.padding(top = 24.dp), icon = Icons.Outlined.CheckCircleOutline,
                                    action = { OutlineButton(stringResource(R.string.notifications_show_all), { callbacks.onUnreadOnly(false) }, fullWidth = false, height = 38.dp, tag = "notifications-show-all") },
                                ) else EmptyState(
                                    stringResource(R.string.notifications_empty_title), stringResource(R.string.notifications_empty_body), Modifier.padding(top = 24.dp), icon = Icons.Outlined.Notifications,
                                    action = { OutlineButton(stringResource(R.string.notifications_choose), callbacks.onSettings, fullWidth = false, height = 38.dp, tag = "notifications-choose") },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayHeader(day: NotificationStyle.DayKey, first: Boolean) {
    val label = when (day) {
        NotificationStyle.DayKey.Today -> stringResource(R.string.notifications_today)
        NotificationStyle.DayKey.Yesterday -> stringResource(R.string.notifications_yesterday)
        is NotificationStyle.DayKey.Other -> day.label
    }
    Text(
        label, style = OdType.text(12.5f, FontWeight.Medium), color = OpendeskTheme.colors.fg3,
        modifier = Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = if (first) 14.dp else 20.dp, bottom = 2.dp).semantics { heading() },
    )
}

/**
 * One notification (`NotificationRow.swift`): who or what it is about, the line the web shows, the ticket or conversation, and when.
 * Unread rows carry a blue dot and a blue time, and swipe either way to be marked read (also an action for a screen reader).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationRow(n: AppNotification, nowMs: Long, onClick: () -> Unit, modifier: Modifier = Modifier, onMarkRead: (() -> Unit)? = null) {
    val c = OpendeskTheme.colors
    val haptics = rememberHaptics()
    val markRead = stringResource(R.string.notifications_mark_read)
    val unread = n.isUnread
    val actions = if (unread && onMarkRead != null) listOf(CustomAccessibilityAction(markRead) { onMarkRead(); true }) else emptyList()
    val body: @Composable () -> Unit = {
        Box(
            Modifier.fillMaxWidth().background(c.surface).tap(onClick = onClick).semantics { customActions = actions; if (unread) stateDescription = "Unread" }
                .testTag("notification-${n.id}"),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.Top) {
                Leading(n)
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            n.title, style = OdType.text(15f, if (unread) FontWeight.SemiBold else FontWeight.Normal), color = if (unread) c.fg else c.fg2,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text(RelativeTime.ago(n.createdAt, nowMs), style = OdType.mono(12f), color = if (unread) Hue.Blue.text else c.fg3, maxLines = 1)
                    }
                    NotificationStyle.context(n)?.let { Text(it, style = OdType.text(13.5f, FontWeight.Medium), color = if (unread) c.fg2 else c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    n.preview?.let { Text(it, style = OdType.text(13.5f), color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                }
            }
            if (unread) Box(Modifier.padding(start = 8.dp, top = 25.dp).size(7.dp).clip(CircleShape).background(Hue.Blue.solid))
        }
    }
    Box(modifier) {
        if (!unread || onMarkRead == null) body() else {
            val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
                if (value != SwipeToDismissBoxValue.Settled) { haptics.tap(); onMarkRead() }
                // The row stays where it is: it turns read in place, as on the iPhone.
                false
            })
            SwipeToDismissBox(
                state,
                backgroundContent = {
                    val fromStart = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                    Box(Modifier.fillMaxSize().background(Hue.Blue.solid).padding(horizontal = 24.dp), contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd) {
                        Icon(if (fromStart) Icons.Outlined.DoneAll else Icons.Outlined.Done, contentDescription = null, tint = OdWhite, modifier = Modifier.size(22.dp))
                    }
                },
            ) { body() }
        }
    }
}

/** The actor's avatar with the kind as a small tinted badge, or the kind alone on a tile. */
@Composable
private fun Leading(n: AppNotification) {
    val hue = NotificationStyle.hue(n)
    val actor = NotificationStyle.actor(n)
    if (actor != null) {
        Box(Modifier.padding(bottom = 4.dp)) {
            de.swovo.opendesk.ui.components.Avatar(actor.second, size = 36.dp, seed = actor.first)
            Box(
                Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(17.dp).clip(CircleShape).background(hue.solid)
                    .border(2.dp, OpendeskTheme.colors.surface, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(NotificationStyle.icon(n), contentDescription = null, tint = OdWhite, modifier = Modifier.size(10.dp)) }
        }
    } else {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(hue.soft), contentAlignment = Alignment.Center) {
            Icon(NotificationStyle.icon(n), contentDescription = null, tint = hue.text, modifier = Modifier.size(18.dp))
        }
    }
}
