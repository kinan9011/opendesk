package de.swovo.opendesk.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

/** The Notifications section: the list, marking read, and where a tap goes. */
@Composable
fun NotificationsSection(container: AppContainer, onTicket: (String) -> Unit, onSection: (de.swovo.opendesk.ui.shell.Section) -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val state by container.notifications.state.collectAsState()
    de.swovo.opendesk.ui.notifications.NotificationsScreen(
        state = state, nowMs = System.currentTimeMillis(), modifier = modifier,
        callbacks = de.swovo.opendesk.ui.notifications.NotificationCallbacks(
            onOpen = { n ->
                scope.launch { container.notifications.markRead(n) }
                when (val target = de.swovo.opendesk.ui.notifications.NotificationStyle.target(n)) {
                    is de.swovo.opendesk.ui.notifications.NotificationTarget.Ticket -> onTicket(target.id)
                    is de.swovo.opendesk.ui.notifications.NotificationTarget.Wiki -> {
                        // The page (and its comment thread) open once, for the open workspace; ids were checked when the target was read.
                        container.session.state.value.workspace?.id?.let { ws -> if (target.pageId != null) container.knowledgeRequest.value = de.swovo.opendesk.core.support.KnowledgeRequest(ws, de.swovo.opendesk.core.support.Destination.WikiPage(null, target.pageId, null, target.threadId)) }
                        onSection(de.swovo.opendesk.ui.shell.Section.Wiki)
                    }
                    // A mention or an assignment in Collab mail: the conversation, by a validated id; the mail section says so when it is gone.
                    de.swovo.opendesk.ui.notifications.NotificationTarget.Mail -> {
                        (n.data as? kotlinx.serialization.json.JsonObject)?.get("thread_id")?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.takeIf { it.isString }?.content?.takeIf(de.swovo.opendesk.core.support.Ids::ok)?.let { container.mailRequest.value = it }
                        onSection(de.swovo.opendesk.ui.shell.Section.Mail)
                    }
                    is de.swovo.opendesk.ui.notifications.NotificationTarget.Web ->
                        container.session.state.value.instance.appOrigin.newBuilder().encodedPath("/").build().resolve(target.path.removePrefix("/"))
                            ?.let { de.swovo.opendesk.ui.ticket.LinkLauncher.open(context, de.swovo.opendesk.ui.ticket.email.LinkAction.Tab(it)) }
                    else -> Unit
                }
            },
            onMarkAllRead = { scope.launch { container.notifications.markAllRead() } },
            onUnreadOnly = container.notifications::setUnreadOnly,
            onLoadMore = { scope.launch { container.notifications.loadMore() } },
            onRetry = { scope.launch { container.notifications.load() } },
            onMarkRead = { n -> scope.launch { container.notifications.markRead(n) } },
            onRefresh = { scope.launch { container.notifications.load(); container.notifications.refreshBadge() } },
            onSettings = {
                // The person's own notification settings: the settings section opens on that page.
                container.session.state.value.workspace?.id?.let { ws -> container.settingsRequest.value = de.swovo.opendesk.core.settings.SettingsRequest(ws, de.swovo.opendesk.core.settings.PersonalPage.Notifications.path, null) }
                onSection(de.swovo.opendesk.ui.shell.Section.Settings)
            },
        ),
    )
}
