package de.swovo.opendesk.ui.notifications

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.model.NotificationKind
import de.swovo.opendesk.core.model.get
import de.swovo.opendesk.core.model.string
import de.swovo.opendesk.core.stores.NotificationsState
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.components.toneColor
import de.swovo.opendesk.ui.theme.OpendeskTheme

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
        NotificationKind.SlaBreached, NotificationKind.ScheduledReplyFailed, NotificationKind.AiBalanceOut, NotificationKind.AutoRechargeFailed,
        NotificationKind.AiKeyFailed, NotificationKind.SupportChannelUnhealthy -> Tone.Danger
        NotificationKind.AiHandoff, NotificationKind.AiCapReached -> Tone.Violet
        NotificationKind.AiBalanceLow, NotificationKind.WikiReminder -> Tone.Warn
        null -> Tone.Neutral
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
}

class NotificationCallbacks(
    val onOpen: (AppNotification) -> Unit = {},
    val onMarkAllRead: () -> Unit = {},
    val onUnreadOnly: (Boolean) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
fun NotificationsScreen(state: NotificationsState, callbacks: NotificationCallbacks, nowMs: Long, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxSize().testTag("notifications")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.nav_notifications), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            Chip(stringResource(R.string.notifications_unread), state.unreadOnly, { callbacks.onUnreadOnly(!state.unreadOnly) }, tag = "notifications-unread")
            if (state.unread > 0) ActionChip(stringResource(R.string.notifications_mark_all), callbacks.onMarkAllRead, tag = "notifications-mark-all")
        }
        HorizontalDivider(color = c.line)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !state.loadedOnce -> Box(Modifier.fillMaxSize().testTag("notifications-loading"), Alignment.Center) { de.swovo.opendesk.ui.components.Busy(color = c.fg3) }
                state.error != null && state.items.isEmpty() -> EmptyState(stringResource(R.string.notifications_error), state.error, action = { PrimaryButton(stringResource(R.string.action_try_again), callbacks.onRetry, tag = "notifications-retry") })
                state.items.isEmpty() -> EmptyState(stringResource(if (state.unreadOnly) R.string.notifications_none_unread else R.string.notifications_empty_title), stringResource(R.string.notifications_empty_body))
                else -> {
                    val list = rememberLazyListState()
                    val more by rememberUpdatedState(callbacks.onLoadMore)
                    val nearEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= state.items.size - 6 } }
                    LaunchedEffect(nearEnd, state.nextCursor, state.items.size) { if (nearEnd && state.nextCursor != null) more() }
                    LazyColumn(Modifier.fillMaxSize().testTag("notification-list"), list) {
                        items(state.items, key = { it.id }) { n ->
                            NotificationRow(n, nowMs) { callbacks.onOpen(n) }
                            HorizontalDivider(color = c.lineSoft)
                        }
                        if (state.loadingMore) item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { de.swovo.opendesk.ui.components.Busy(color = c.fg3) } }
                    }
                }
            }
        }
    }
}

@Composable
fun NotificationRow(n: AppNotification, nowMs: Long, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag("notification-${n.id}"), Arrangement.spacedBy(12.dp), Alignment.Top) {
        Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(if (n.isUnread) toneColor(NotificationStyle.tone(n)) else c.surface))
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(n.title, style = MaterialTheme.typography.bodyMedium, color = if (n.isUnread) c.fg else c.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            NotificationStyle.context(n)?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            n.preview?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Text(RelativeTime.ago(n.createdAt, nowMs), style = MaterialTheme.typography.labelSmall, color = c.fg3)
    }
}
