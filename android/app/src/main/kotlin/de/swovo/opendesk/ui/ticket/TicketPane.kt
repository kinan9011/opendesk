package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffold
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.ui.inbox.SUPPORTING_PANE_MIN_DP
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.stores.TicketState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.inbox.DETAILS_PANE_DP
import de.swovo.opendesk.ui.inbox.InboxLayout
import de.swovo.opendesk.ui.inbox.priorityTone
import de.swovo.opendesk.ui.inbox.statusTone
import de.swovo.opendesk.ui.inbox.supportingPaneVisible
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.ImageMode

/**
 * One ticket: a header, the thread, the reply bar pinned under it, and its details. A ticket that is a 404 (hidden by a
 * private team, deleted, never there) is shown as gone and nothing of it is kept. On a wide ticket the details sit
 * beside the thread; otherwise they are a page opened from the header.
 */
@Composable
fun TicketPane(
    state: TicketState,
    lookups: WorkspaceLookups,
    env: MessageEnv,
    imageMode: (String) -> ImageMode,
    layout: InboxLayout,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    actions: TicketActions? = null,
    onOpenTicket: (String) -> Unit = {},
    onOpenThread: (de.swovo.opendesk.core.model.SideThread) -> Unit = {},
    onNewThread: (() -> Unit)? = null,
    notice: String? = null,
    onDismissNotice: () -> Unit = {},
    composer: @Composable () -> Unit = {},
) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxSize().background(c.surface).testTag("ticket-pane")) {
        val ticket = state.ticket
        when {
            state.gone -> Gone(onClose, layout)
            state.removed -> EmptyState(stringResource(R.string.ticket_deleted_title), stringResource(R.string.ticket_deleted_body), action = { ActionChip(stringResource(R.string.action_close), onClose, tag = "ticket-close") })
            ticket == null && state.loading -> Column(Modifier.fillMaxSize().testTag("ticket-loading"), Arrangement.Center, Alignment.CenterHorizontally) { de.swovo.opendesk.ui.components.Busy(color = c.fg3) }
            ticket == null -> EmptyState(stringResource(R.string.ticket_error_title), state.error ?: "", action = { PrimaryButton(stringResource(R.string.action_try_again), onRetry, tag = "ticket-retry") })
            else -> {
                if (notice != null) androidx.compose.material3.Text(notice, color = c.dangerFg, style = MaterialTheme.typography.labelMedium, modifier = Modifier.fillMaxWidth().tap(onClick = onDismissNotice).background(c.sunken).padding(12.dp).testTag("ticket-notice"))
                Loaded(ticket, state, lookups, env, imageMode, layout, onClose, actions, onOpenTicket, onOpenThread, onNewThread, composer)
            }
        }
    }
}

@Composable
private fun Gone(onClose: () -> Unit, layout: InboxLayout) {
    EmptyState(
        stringResource(R.string.ticket_gone_title), stringResource(R.string.ticket_gone_body),
        modifier = Modifier.testTag("ticket-gone"),
        action = { if (layout == InboxLayout.Compact) PrimaryButton(stringResource(R.string.action_back_to_list), onClose, tag = "ticket-back") },
    )
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun Loaded(
    ticket: Ticket, state: TicketState, lookups: WorkspaceLookups, env: MessageEnv, imageMode: (String) -> ImageMode,
    layout: InboxLayout, onClose: () -> Unit, actions: TicketActions?, onOpenTicket: (String) -> Unit,
    onOpenThread: (de.swovo.opendesk.core.model.SideThread) -> Unit, onNewThread: (() -> Unit)?, composer: @Composable () -> Unit,
) {
    var detailsPage by rememberSaveable { mutableStateOf(false) }
    var sideOff by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        val beside = supportingPaneVisible(layout, widthDp, sideOff)
        val canSide = layout == InboxLayout.Expanded && widthDp >= SUPPORTING_PANE_MIN_DP
        val main: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                Header(ticket, showBack = layout == InboxLayout.Compact, onBack = onClose, sideShown = beside, canToggleSide = canSide,
                    onDetails = { if (canSide) sideOff = !sideOff else detailsPage = !detailsPage })
                HorizontalDivider(color = OpendeskTheme.colors.line)
                if (detailsPage && !beside) {
                    DetailsPane(state, lookups, actions, Modifier.weight(1f), onOpenTicket, onOpenThread, onNewThread)
                } else {
                    Thread(state.messages, state.activities, state.originals, imageMode, env, Modifier.weight(1f))
                    HorizontalDivider(color = OpendeskTheme.colors.line)
                    composer()
                }
            }
        }
        if (beside) {
            // The scaffold is told the ticket's own width, not the window's: it sits in a pane beside the list.
            val info = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(widthDp, heightDp), Posture())
            val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(info)
            val value = calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, SupportingPaneScaffoldDefaults.adaptStrategies(), ThreePaneScaffoldDestinationItem<Nothing>(SupportingPaneScaffoldRole.Main))
            SupportingPaneScaffold(
                directive = directive, value = value, modifier = Modifier.fillMaxSize().testTag("supporting-scaffold"),
                mainPane = { AnimatedPane { main() } },
                supportingPane = { AnimatedPane(Modifier.preferredWidth(DETAILS_PANE_DP.dp)) { DetailsPane(state, lookups, actions, Modifier.fillMaxHeight(), onOpenTicket, onOpenThread, onNewThread) } },
            )
        } else {
            main()
        }
    }
}

@Composable
private fun Header(ticket: Ticket, showBack: Boolean, onBack: () -> Unit, sideShown: Boolean, canToggleSide: Boolean, onDetails: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (showBack) androidx.compose.material3.IconButton(onClick = onBack, modifier = Modifier.testTag("ticket-back-icon")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back_to_list)) }
        Column(Modifier.weight(1f).padding(start = if (showBack) 0.dp else 8.dp), Arrangement.spacedBy(2.dp)) {
            Text(ticket.displaySubject, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }.testTag("ticket-subject"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("#${ticket.number} · ${ticket.channel.title}", style = MaterialTheme.typography.labelSmall, color = c.fg3)
                Pill(ticket.status.title, statusTone(ticket.status))
                priorityTone(ticket.priority)?.let { Pill(ticket.priority.title, it) }
            }
        }
        Chip(stringResource(if (sideShown) R.string.ticket_hide_details else R.string.ticket_details), sideShown, onDetails, tag = "ticket-details-toggle")
    }
}
