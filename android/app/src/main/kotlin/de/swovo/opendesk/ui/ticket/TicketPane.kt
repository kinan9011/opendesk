package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AlarmAdd
import androidx.compose.material.icons.outlined.CallMerge
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.Undo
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import dev.chrisbanes.haze.rememberHazeState
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.realtime.PresenceState
import de.swovo.opendesk.core.realtime.PresenceViewer
import de.swovo.opendesk.core.stores.TicketState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.GlassCircleButton
import de.swovo.opendesk.ui.components.HeaderPrimaryButton
import de.swovo.opendesk.ui.components.HideTabBar
import de.swovo.opendesk.ui.components.LocalShellInset
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.MenuTone
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.PresenceStack
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.inbox.DETAILS_PANE_DP
import de.swovo.opendesk.ui.inbox.InboxLayout
import de.swovo.opendesk.ui.inbox.SUPPORTING_PANE_MIN_DP
import de.swovo.opendesk.ui.inbox.supportingPaneVisible
import de.swovo.opendesk.ui.theme.EdgeFade
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.LocalHazeState
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.glassSource
import de.swovo.opendesk.ui.ticket.email.ImageMode

/**
 * One ticket (`TicketView.swift`): the thread on the grey chrome under a floating glass top bar, and the composer floating glass over
 * its foot. A ticket that is a 404 (hidden by a private team, deleted, never there) is shown as gone and nothing of it is kept. On a
 * wide ticket the details sit beside the thread; otherwise they are a page opened from the contact capsule. A phone hides the tab bar
 * while a ticket is open.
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
    viewers: List<PresenceViewer> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
    /** Copies the ticket's web address (the more menu's "Copy link"); null hides the item. */
    onCopyLink: (() -> Unit)? = null,
) {
    val c = OpendeskTheme.colors
    HideTabBar(layout == InboxLayout.Compact)
    val insets = if (LocalShellInset.current) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    Column(modifier.fillMaxSize().background(c.chrome).then(insets).testTag("ticket-pane")) {
        val ticket = state.ticket
        when {
            state.gone -> Gone(onClose, layout)
            state.removed -> EmptyState(stringResource(R.string.ticket_deleted_title), stringResource(R.string.ticket_deleted_body), action = { ActionChip(stringResource(R.string.action_close), onClose, tag = "ticket-close") })
            ticket == null && state.loading -> Column(Modifier.fillMaxSize().testTag("ticket-loading"), Arrangement.Center, Alignment.CenterHorizontally) { de.swovo.opendesk.ui.components.Busy(color = c.fg3) }
            ticket == null -> EmptyState(stringResource(R.string.ticket_error_title), state.error ?: "", action = { PrimaryButton(stringResource(R.string.action_try_again), onRetry, tag = "ticket-retry") })
            else -> {
                if (notice != null) Text(notice, color = c.dangerFg, style = OdType.text(13f, FontWeight.Medium), modifier = Modifier.fillMaxWidth().tap(onClick = onDismissNotice).background(c.sunken).padding(12.dp).testTag("ticket-notice"))
                Loaded(ticket, state, lookups, env, imageMode, layout, onClose, actions, onOpenTicket, onOpenThread, onNewThread, composer, viewers, nowMs, onCopyLink)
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
    viewers: List<PresenceViewer>, nowMs: Long, onCopyLink: (() -> Unit)?,
) {
    var detailsPage by rememberSaveable { mutableStateOf(false) }
    var sideOff by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val haze = rememberHazeState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        val beside = supportingPaneVisible(layout, widthDp, sideOff)
        val canSide = layout == InboxLayout.Expanded && widthDp >= SUPPORTING_PANE_MIN_DP
        val toggleDetails = { if (canSide) sideOff = !sideOff else detailsPage = !detailsPage }
        val main: @Composable () -> Unit = {
            CompositionLocalProvider(LocalHazeState provides haze) {
                var composerHeight by remember { mutableStateOf(0.dp) }
                val density = LocalDensity.current
                Box(Modifier.fillMaxSize()) {
                    if (detailsPage && !beside) {
                        DetailsPane(state, lookups, actions, Modifier.fillMaxSize().glassSource(haze).padding(top = TOP_BAR_DP.dp), onOpenTicket, onOpenThread, onNewThread)
                    } else {
                        Thread(
                            state.messages, state.activities, state.originals, imageMode, env, Modifier.glassSource(haze),
                            header = { ThreadHeader(ticket, lookups, actions, nowMs) },
                            contentPadding = PaddingValues(top = TOP_BAR_DP.dp, bottom = composerHeight + 12.dp),
                        )
                    }
                    EdgeFade(Modifier.align(Alignment.TopCenter), height = (TOP_BAR_DP + 14).dp)
                    TopBar(ticket, viewers, showBack = layout == InboxLayout.Compact, onBack = onClose, onDetails = toggleDetails, actions = actions, onMenu = { menu = true }, modifier = Modifier.align(Alignment.TopCenter))
                    if (!(detailsPage && !beside)) Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                            .onSizeChanged { composerHeight = with(density) { it.height.toDp() } },
                    ) { composer() }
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
        if (menu && actions != null) TicketMenu(ticket, actions, onNewThread, onCopyLink, onDetails = { menu = false; toggleDetails() }, onDismiss = { menu = false })
    }
}

/** How tall the floating top bar is, with its breathing room, in dp: the thread starts under it. */
private const val TOP_BAR_DP = 66

/** The subject under the bar, its fields as chips, and the banners that need a word (snoozed, spam, handed to the team by Ollie). */
@Composable
private fun ThreadHeader(ticket: Ticket, lookups: WorkspaceLookups, actions: TicketActions?, nowMs: Long) {
    val c = OpendeskTheme.colors
    val inset = Modifier.padding(horizontal = 16.dp)
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
        Text(ticket.displaySubject, style = OdType.title, color = c.fg, modifier = inset.semantics { heading() }.testTag("ticket-subject"))
        PropertyChips(ticket, lookups, actions, nowMs)
        if (ticket.isSnoozedNow(nowMs)) Notice(stringResource(R.string.tp_snoozed), inset, hue = Hue.Violet, icon = Icons.Outlined.AlarmAdd)
        if (ticket.spam) Notice(stringResource(R.string.tp_spam), inset, hue = Hue.Red, icon = Icons.Outlined.Report)
        if (ticket.aiHandedOff) Notice(stringResource(R.string.tp_handoff), inset, hue = Hue.Violet, icon = Icons.Outlined.Info)
    }
}

private fun Ticket.isSnoozedNow(nowMs: Long): Boolean = (de.swovo.opendesk.core.support.RelativeTime.parse(snoozedUntil) ?: return false) > nowMs

/**
 * The floating bar: a glass back circle (on a phone), the contact in a glass capsule that opens the details, who else is here, the
 * more menu and the ink Solve circle (Reopen once it is solved).
 */
@Composable
private fun TopBar(ticket: Ticket, viewers: List<PresenceViewer>, showBack: Boolean, onBack: () -> Unit, onDetails: () -> Unit, actions: TicketActions?, onMenu: () -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (showBack) GlassCircleButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back_to_list), onBack, tag = "ticket-back-icon")
        Row(
            Modifier.weight(1f).height(44.dp).glass(CircleShape).tap(onClick = onDetails).padding(start = 8.dp, end = 14.dp).testTag("ticket-details-toggle"),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Avatar(ticket.contactName, size = 28.dp)
            Column(Modifier.weight(1f)) {
                Text(ticket.contactName, style = OdType.text(14.5f, FontWeight.SemiBold), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("#${ticket.number} · ${ticket.channel.title}" + (ticket.contact?.email?.let { " $it" } ?: ""), style = OdType.text(11.5f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val here = viewers.filter { it.state != PresenceState.Idle }
            if (here.isNotEmpty()) PresenceStack(here.map { it.name to (if (it.state == PresenceState.Replying) Hue.Blue else Hue.Green) }, size = 20.dp, max = 2)
        }
        if (actions != null) {
            GlassCircleButton(Icons.Outlined.MoreHoriz, stringResource(R.string.tp_more), onMenu, tag = "ticket-menu")
            if (ticket.status.isDone) GlassCircleButton(Icons.Outlined.Undo, stringResource(R.string.action_reopen), { actions.quick(TicketActions.Quick.Reopen) }, tag = "ticket-reopen")
            else HeaderPrimaryButton(Icons.Outlined.Check, stringResource(R.string.action_solve), { actions.quick(TicketActions.Quick.Solve) }, tag = "ticket-solve")
        }
    }
}

/** The more menu, a sheet of the changes that are not on the bar: assign, snooze, status, a side conversation, merge, details, copy link, spam, delete. */
@Composable
private fun TicketMenu(ticket: Ticket, actions: TicketActions, onNewThread: (() -> Unit)?, onCopyLink: (() -> Unit)?, onDetails: () -> Unit, onDismiss: () -> Unit) {
    fun then(run: () -> Unit): () -> Unit = { onDismiss(); run() }
    OdSheet(onDismiss) {
        SheetHeader("#${ticket.number}", subtitle = ticket.displaySubject, onClose = onDismiss)
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag("ticket-menu-sheet"), Arrangement.spacedBy(16.dp)) {
            MenuGroup(null) {
                MenuRow(stringResource(R.string.bulk_assign_me), icon = Icons.Outlined.PersonAddAlt, tag = "menu-assign-me", onClick = then { actions.quick(TicketActions.Quick.AssignMe) })
                MenuRow(stringResource(R.string.action_snooze), icon = Icons.Outlined.AlarmAdd, tag = "menu-snooze", onClick = then { actions.quick(TicketActions.Quick.Snooze) })
                MenuRow(stringResource(R.string.details_status), icon = Icons.Outlined.RadioButtonUnchecked, trailing = ticket.status.title, chevron = true, tag = "menu-status", onClick = then { actions.pick(TicketActions.Field.Status) })
            }
            MenuGroup(null) {
                if (onNewThread != null) MenuRow(stringResource(R.string.thread_start), icon = Icons.Outlined.ChatBubbleOutline, tag = "menu-thread", onClick = then(onNewThread))
                MenuRow(stringResource(R.string.action_merge), icon = Icons.Outlined.CallMerge, tag = "menu-merge", onClick = then { actions.quick(TicketActions.Quick.Merge) })
                MenuRow(stringResource(R.string.ticket_details), icon = Icons.Outlined.Info, tag = "menu-details", onClick = onDetails)
                if (onCopyLink != null) MenuRow(stringResource(R.string.ticket_copy_link), icon = Icons.Outlined.Link, tag = "menu-copy-link", onClick = then(onCopyLink))
            }
            MenuGroup(null) {
                MenuRow(stringResource(if (ticket.spam) R.string.action_not_spam else R.string.bulk_spam), icon = Icons.Outlined.Report, tag = "menu-spam", onClick = then { actions.quick(if (ticket.spam) TicketActions.Quick.NotSpam else TicketActions.Quick.Spam) })
                MenuRow(stringResource(R.string.bulk_delete), icon = Icons.Outlined.DeleteOutline, tone = MenuTone.Danger, tag = "menu-delete", onClick = then { actions.quick(TicketActions.Quick.Delete) })
            }
        }
    }
}
