package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import de.swovo.opendesk.ui.components.Hairline
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlarmAdd
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Undo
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxFilters
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketSort
import de.swovo.opendesk.core.model.TicketSortKey
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.realtime.PresenceViewer
import de.swovo.opendesk.core.stores.InboxState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.GlassCircleButton
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.HeaderPrimaryButton
import de.swovo.opendesk.ui.components.HideTabBar
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.LocalOpenScope
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.LocalToaster
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.OdVisible
import de.swovo.opendesk.ui.theme.Edge
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.odItemPlacement
import de.swovo.opendesk.ui.theme.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the list can ask of its store; the screen holds no store itself. */
class InboxCallbacks(
    val onSearch: (String) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onTeamTab: (TeamTab) -> Unit = {},
    val onMailboxFolder: (Folder) -> Unit = {},
    val onNewTicket: () -> Unit = {},
)

/**
 * What a swipe or the long-press menu changes on one row. [patch] saves a change to a ticket (the store shows it at once and takes
 * it back if the server refuses) and answers a person-facing message when it failed, null when it worked.
 */
class InboxRowActions(val patch: suspend (Ticket, TicketPatch) -> String? = { _, _ -> null })

private val MAILBOX_FOLDERS = listOf(Folder.Unassigned, Folder.Mine, Folder.Open, Folder.Pending)

/**
 * The inbox's list (`InboxView.swift`): the header on the grey chrome and, on the white panel, the team or ticket-inbox tabs, the
 * summary strip, the filters in force and the rows. A row swipes (solve or reopen and snooze one way, assign to me the other) and
 * its long-press menu offers the same and more, so no action depends on a swipe. Pull to refresh; skeleton rows while it loads.
 */
@Composable
fun InboxList(
    state: InboxState,
    lookups: WorkspaceLookups,
    selectedId: String?,
    selection: Set<String>,
    nowMs: Long,
    callbacks: InboxCallbacks,
    onOpen: (String) -> Unit,
    onLongPress: (String) -> Unit,
    onShowScopes: () -> Unit,
    onShowFilters: () -> Unit,
    onShowSort: () -> Unit,
    modifier: Modifier = Modifier,
    cursorId: String? = null,
    searchFocus: FocusRequester = remember { FocusRequester() },
    notice: String? = null,
    banner: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    selecting: Boolean = selection.isNotEmpty(),
    onStartSelect: (String?) -> Unit = {},
    onEndSelect: () -> Unit = {},
    onSelectAll: () -> Unit = {},
    allSelected: Boolean = false,
    onFilters: (InboxFilters) -> Unit = {},
    onSort: (TicketSort) -> Unit = {},
    canWrite: Boolean = true,
    meId: String? = null,
    rowActions: InboxRowActions? = null,
    presence: Map<String, List<PresenceViewer>> = emptyMap(),
    searchRequest: Int = 0,
    /** The whole list is picked, past the rows loaded: the selection stands for every ticket the filters match. */
    allMatching: Boolean = false,
    onAllMatching: (Boolean) -> Unit = {},
    /** Opens the global search with what is typed in this list's search. */
    onSearchEverywhere: (String) -> Unit = {},
) {
    val c = OpendeskTheme.colors
    HideTabBar(selecting)
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(searchRequest) { if (searchRequest > 0) searching = true }
    val title = scopeTitle(state.scope, lookups)
    ChromeScreen(
        header = {
            when {
                selecting -> SelectHeader(onEndSelect, onSelectAll, allSelected)
                searching -> SearchHeader(state.search, callbacks.onSearch, searchFocus, stringResource(R.string.ip_search_in, title.lowercase())) { searching = false }
                else -> GlassHeaderBar(
                    title = title, subtitle = subtitleOf(state, lookups), onMenu = LocalOpenScope.current ?: onShowScopes,
                    trailing = {
                        GlassCircleButton(Icons.Outlined.Search, stringResource(R.string.ip_search), { searching = true }, tag = "inbox-search-open")
                        GlassCircleButton(Icons.Outlined.FilterList, stringResource(R.string.ip_filter_sort), onShowFilters, badge = state.filters.count + (if (state.sort.isDefault) 0 else 1) > 0, tag = "open-filters")
                        if (canWrite) HeaderPrimaryButton(Icons.Outlined.Add, stringResource(R.string.ip_new_ticket), callbacks.onNewTicket, tag = "open-new")
                    },
                )
            }
        },
        modifier = modifier.testTag("inbox-list"),
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                banner()
                if (!selecting) when (val scope = state.scope) {
                    is InboxScope.Team -> TeamTabs(scope, callbacks, lookups, countsOf = null)
                    is InboxScope.Mailbox -> GlideTabs(MAILBOX_FOLDERS.map { GlideTab(it.title, null, "tab-${it.raw}") }, MAILBOX_FOLDERS.indexOf(scope.folder).coerceAtLeast(0), { callbacks.onMailboxFolder(MAILBOX_FOLDERS[it]) })
                    else -> Unit
                }
                val urgentOnly = state.filters.priorities == setOf(de.swovo.opendesk.core.model.Priority.Urgent)
                val byDue = state.sort.key == TicketSortKey.Due
                if (state.loadedOnce && (state.tickets.isNotEmpty() || urgentOnly || byDue)) InboxSummaryStrip(
                    InboxSummary.of(state, nowMs), urgentOnly, byDue, canSelect = canWrite && !selecting && state.tickets.isNotEmpty(),
                    onUrgent = { onFilters(state.filters.copy(priorities = if (urgentOnly) emptySet() else setOf(de.swovo.opendesk.core.model.Priority.Urgent))) },
                    onDue = { onSort(if (byDue) TicketSort.Latest else TicketSort.DueSoonest) },
                    onSelect = { onStartSelect(null) },
                )
                InboxActiveFilters(state.scope, state.filters, lookups, onFilters)
                if (notice != null) Text(notice, style = OdType.text(12.5f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("inbox-notice"))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        !state.loadedOnce -> Box(Modifier.fillMaxSize().testTag("inbox-loading")) { SkeletonRows() }
                        state.error != null && state.tickets.isEmpty() -> EmptyState(
                            stringResource(R.string.inbox_error_title), state.error,
                            action = { InkButton(stringResource(R.string.action_try_again), callbacks.onRetry, fullWidth = false, height = 40.dp, tag = "inbox-retry") },
                        )
                        else -> TicketColumn(
                            state, lookups, selectedId, selection, nowMs, onOpen, onLongPress, callbacks, selecting, cursorId, canWrite, meId, rowActions, presence, onStartSelect, onFilters, allMatching, onAllMatching, onSearchEverywhere,
                        )
                    }
                }
            }
            OdVisible(selecting, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), from = Edge.Bottom) { bottomBar() }
        }
    }
}

/** "N tickets", with the team or ticket inbox it is in; null until the first answer. */
@Composable
private fun subtitleOf(state: InboxState, lookups: WorkspaceLookups): String? {
    if (!state.loadedOnce) return null
    val shown = state.tickets.size
    val total = state.summary?.total
    val count = when {
        shown == 0 -> null
        total != null && total >= shown -> pluralTickets(total)
        else -> pluralTickets(shown) + (if (state.nextCursor == null) "" else "+")
    }
    val scope = state.scope
    return when {
        scope is InboxScope.Team -> listOfNotNull(stringResource(R.string.ip_team_inbox), count).joinToString(" · ")
        scope is InboxScope.Mailbox -> listOfNotNull(lookups.mailboxes.firstOrNull { it.id == scope.id }?.email?.ifEmpty { null } ?: stringResource(R.string.ip_ticket_inbox), count).joinToString(" · ")
        else -> count
    }
}

private fun pluralTickets(n: Int) = if (n == 1) "1 ticket" else "$n tickets"

@Composable
private fun TeamTabs(scope: InboxScope.Team, callbacks: InboxCallbacks, lookups: WorkspaceLookups, countsOf: ((TeamTab) -> Int?)?) {
    GlideTabs(TeamTab.entries.map { GlideTab(it.title, countsOf?.invoke(it), "tab-${it.raw}") }, TeamTab.entries.indexOf(scope.tab), { callbacks.onTeamTab(TeamTab.entries[it]) })
}

/** While tickets are picked: a close circle, the words, and select all (`InboxSelectHeader`). */
@Composable
private fun SelectHeader(onClose: () -> Unit, onAll: () -> Unit, allSelected: Boolean) {
    val c = OpendeskTheme.colors
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassCircleButton(Icons.Outlined.Close, stringResource(R.string.ip_done_selecting), onClose, tag = "select-close")
        Text(stringResource(R.string.ip_select_tickets), style = OdType.text(19f, FontWeight.SemiBold, -0.02f), color = c.fg, modifier = Modifier.weight(1f))
        Box(Modifier.height(44.dp).glass(androidx.compose.foundation.shape.RoundedCornerShape(50)).tap(onClick = onAll).testTag("select-all"), contentAlignment = Alignment.Center) {
            Text(stringResource(if (allSelected) R.string.ip_deselect_all else R.string.ip_select_all), style = OdType.text(14.5f, FontWeight.Medium), color = c.fg, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

/** The header's search: a 44 tall glass capsule and a close circle (the header bar's own search, with the focus the keyboard shortcut asks for). */
@Composable
private fun SearchHeader(query: String, onQuery: (String) -> Unit, focus: FocusRequester, placeholder: String, onClose: () -> Unit) {
    val c = OpendeskTheme.colors
    LaunchedEffect(Unit) { delay(120); runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).height(44.dp).glass(CircleShape).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = c.fg2, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(placeholder, style = OdType.text(16f), color = c.fg3, maxLines = 1)
                BasicTextField(
                    query, onQuery, singleLine = true, textStyle = OdType.text(16f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false), keyboardActions = KeyboardActions(onSearch = {}),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = placeholder }.trackTyping().testTag("inbox-search"),
                )
            }
            if (query.isNotEmpty()) Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ip_clear), tint = c.fg3, modifier = Modifier.size(18.dp).tap { onQuery("") })
        }
        GlassCircleButton(Icons.Outlined.Close, stringResource(R.string.ip_close_search), { onQuery(""); onClose() }, tag = "inbox-search-close")
    }
}

@Composable
private fun TicketColumn(
    state: InboxState, lookups: WorkspaceLookups, selectedId: String?, selection: Set<String>, nowMs: Long,
    onOpen: (String) -> Unit, onLongPress: (String) -> Unit, callbacks: InboxCallbacks, selecting: Boolean, cursorId: String?,
    canWrite: Boolean, meId: String?, rowActions: InboxRowActions?, presence: Map<String, List<PresenceViewer>>,
    onStartSelect: (String?) -> Unit, onFilters: (InboxFilters) -> Unit,
    allMatching: Boolean, onAllMatching: (Boolean) -> Unit, onSearchEverywhere: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val haptics = rememberHaptics()
    val listState = rememberLazyListState()
    val waiting = remember(state.tickets, nowMs) { state.tickets.filter { chatWaitOf(it, nowMs)?.urgent == true && it.assignee == null } }
    // In Unassigned's own order, chats waiting for a person come first.
    val rows = remember(state.tickets, state.scope, state.sort, state.search, waiting) {
        val folder = (state.scope as? InboxScope.FolderOf)?.folder
        if (folder == Folder.Unassigned && state.sort.isDefault && state.search.isEmpty() && waiting.isNotEmpty()) {
            val ids = waiting.map { it.id }.toSet()
            state.tickets.filter { it.id in ids } + state.tickets.filter { it.id !in ids }
        } else state.tickets
    }
    LaunchedEffect(cursorId) { cursorId?.let { id -> rows.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { listState.animateScrollToItem(it) } } }
    val more by rememberUpdatedState(callbacks.onLoadMore)
    val nearEnd by remember { derivedStateOf { val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0; last >= rows.size - 6 } }
    LaunchedEffect(nearEnd, state.nextCursor, rows.size) { if (nearEnd && state.nextCursor != null) more() }
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(state.loading) { if (!state.loading) pulled = false }

    var menuFor by remember { mutableStateOf<Ticket?>(null) }
    var picking by remember { mutableStateOf<Pair<Ticket, RowPicker>?>(null) }
    val actions = rowActions.takeIf { canWrite }

    fun apply(ticket: Ticket, change: TicketPatch, done: String?, undo: TicketPatch? = null) {
        scope.launch {
            val problem = actions?.patch?.invoke(ticket, change)
            if (problem != null) { haptics.error(); toaster.show(problem, error = true) }
            else { if (undo != null) haptics.success() else haptics.tap(); done?.let { text -> toaster.show(text, action = undo?.let { u -> "Undo" to { apply(ticket, u, null) } }) } }
        }
    }
    fun assignMe(t: Ticket) { meId?.let { apply(t, TicketPatch.assign(it), "Assigned #${t.number} to you") } }

    PullToRefreshBox(isRefreshing = pulled, onRefresh = { pulled = true; callbacks.onRetry() }, modifier = Modifier.fillMaxSize()) {
        val inset = LocalTabBarInset.current
        LazyColumn(Modifier.fillMaxSize().testTag("ticket-list"), listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = inset + (if (selecting) 150.dp else 12.dp))) {
            if (selecting && (allMatching || (state.nextCursor != null && rows.isNotEmpty() && selection.size == rows.size))) item(key = "all-matching") {
                AllMatchingRow(allMatching, rows.size) { haptics.selection(); onAllMatching(!allMatching) }
            }
            if (state.search.isNotEmpty() && !selecting) item(key = "search-everywhere") {
                SearchEverywhereRow(state.search) { onSearchEverywhere(state.search) }
            }
            if (waiting.isNotEmpty() && state.search.isEmpty() && !selecting) item(key = "waiting") {
                val longest = waiting.minByOrNull { chatWaitOf(it, nowMs)?.sinceMs ?: Long.MAX_VALUE } ?: waiting.first()
                WaitingBanner(waiting.size, onOpen = { onOpen(longest.id) })
            }
            items(rows, key = { it.id }) { ticket ->
                val checked = ticket.id in selection
                SwipeRow(
                    ticket, enabled = actions != null && !selecting, meId = meId,
                    onSolve = { if (ticket.status.isDone) apply(ticket, TicketPatch(status = TicketStatus.Open), "Reopened #${ticket.number}") else apply(ticket, TicketPatch(status = TicketStatus.Solved), "Solved #${ticket.number}", undo = TicketPatch(status = ticket.status)) },
                    onAssignMe = { if (ticket.assignee?.id != meId) assignMe(ticket) else picking = ticket to RowPicker.Assignee },
                    modifier = odItemPlacement(),
                ) {
                    TicketRow(
                        ticket, selected = ticket.id == selectedId, cursor = ticket.id == cursorId, selecting = selecting, checked = checked, nowMs = nowMs,
                        onClick = { onOpen(ticket.id) },
                        onLongClick = { if (actions != null && !selecting) { haptics.tap(); menuFor = ticket } else onLongPress(ticket.id) },
                        viewers = presence[ticket.id].orEmpty().filter { it.userId != meId },
                        hideAssignee = (state.scope as? InboxScope.FolderOf)?.folder == Folder.Mine,
                    )
                }
            }
            if (state.loadingMore) item(key = "more") { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { de.swovo.opendesk.ui.components.Busy(color = OpendeskTheme.colors.fg3) } }
            if (rows.isEmpty()) item(key = "empty") {
                EmptyForList(state, lookups, callbacks, onFilters, onSearchEverywhere)
            }
        }
    }

    menuFor?.let { ticket ->
        RowMenu(
            ticket, meId,
            onSelect = { menuFor = null; onStartSelect(ticket.id) },
            onAssignMe = { menuFor = null; assignMe(ticket) },
            onPick = { which -> menuFor = null; picking = ticket to which },
            onSpam = { menuFor = null; apply(ticket, TicketPatch(spam = !ticket.spam), if (ticket.spam) "Moved out of spam" else "Marked as spam") },
            onDismiss = { menuFor = null },
        )
    }
    picking?.let { (ticket, which) ->
        RowPickers(
            ticket, which, lookups, onDismiss = { picking = null },
            onPatch = { change, done -> picking = null; apply(ticket, change, done) },
        )
    }
}

/**
 * A row that swipes: left reveals Snooze and Solve (Reopen for a done ticket), right reveals Assign to me. The swipe is one more way in;
 * everything it does is also in the row's long-press menu. A swipe past the edge does its action and the row springs back.
 */
@Composable
private fun SwipeRow(ticket: Ticket, enabled: Boolean, meId: String?, onSolve: () -> Unit, onAssignMe: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (!enabled) { Box(modifier) { content() }; return }
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        when (value) {
            SwipeToDismissBoxValue.EndToStart -> onSolve()
            SwipeToDismissBoxValue.StartToEnd -> onAssignMe()
            SwipeToDismissBoxValue.Settled -> Unit
        }
        false
    })
    val done = ticket.status.isDone
    val mine = ticket.assignee?.id == meId
    SwipeToDismissBox(
        state, modifier = modifier,
        backgroundContent = {
            when (state.dismissDirection) {
                SwipeToDismissBoxValue.EndToStart -> Row(Modifier.fillMaxSize().background(if (done) Hue.Blue.solid else Hue.Green.solid), Arrangement.End) {
                    SwipeCell(Icons.Outlined.AlarmAdd, stringResource(R.string.action_snooze), Hue.Violet.solid)
                    SwipeCell(if (done) Icons.Outlined.Undo else Icons.Outlined.Check, stringResource(if (done) R.string.action_reopen else R.string.action_solve), if (done) Hue.Blue.solid else Hue.Green.solid)
                }
                SwipeToDismissBoxValue.StartToEnd -> Row(Modifier.fillMaxSize().background(OpendeskTheme.colors.inverse), Arrangement.Start) {
                    SwipeCell(Icons.Outlined.PersonAddAlt, stringResource(if (mine) R.string.ip_assign else R.string.bulk_assign_me), OpendeskTheme.colors.inverse, OpendeskTheme.colors.inverseFg)
                }
                SwipeToDismissBoxValue.Settled -> Unit
            }
        },
    ) { content() }
}

@Composable
private fun SwipeCell(icon: ImageVector, label: String, fill: androidx.compose.ui.graphics.Color, ink: androidx.compose.ui.graphics.Color = OdWhite) {
    Column(Modifier.width(84.dp).fillMaxSize().background(fill), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
        Text(label, style = OdType.text(11.5f, FontWeight.Medium), color = ink, maxLines = 1)
    }
}

/** Shown while every loaded row is picked and more are to come (`allMatchingRow`): one tap makes the pick every ticket the list matches. */
@Composable
private fun AllMatchingRow(allMatching: Boolean, loaded: Int, onToggle: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(Modifier.fillMaxWidth().background(c.sunken).padding(horizontal = 16.dp, vertical = 10.dp).testTag("all-matching-row"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(if (allMatching) R.string.bulk_matching_selected else R.string.bulk_loaded_selected, loaded), style = OdType.text(13f), color = c.fg2, modifier = Modifier.weight(1f))
        Text(stringResource(if (allMatching) R.string.bulk_clear else R.string.bulk_select_matching), style = OdType.text(13f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.tap(onClick = onToggle).testTag("all-matching-toggle"))
    }
}

/** "Search everywhere for …": the list's own search stays on this list; this opens the global one (`searchEverywhereRow`). */
@Composable
private fun SearchEverywhereRow(query: String, onOpen: () -> Unit) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().tap(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen).testTag("search-everywhere")) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Search, contentDescription = null, tint = c.fg3, modifier = Modifier.size(15.dp))
            Text(stringResource(R.string.inbox_search_everywhere_for, query), style = OdType.text(13.5f), color = c.fg2, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = c.fg4, modifier = Modifier.size(13.dp))
        }
        Hairline()
    }
}

/** The empty list's words, per folder, view, team or ticket inbox (`InboxView.emptyState`). */
@Composable
private fun EmptyForList(state: InboxState, lookups: WorkspaceLookups, callbacks: InboxCallbacks, onFilters: (InboxFilters) -> Unit, onSearchEverywhere: (String) -> Unit) {
    val scope = state.scope
    val name = scopeTitle(scope, lookups)
    val (icon, title, body) = when {
        state.search.isNotEmpty() -> Triple(Icons.Outlined.Search, "No results for “${state.search}”", stringResource(R.string.ip_no_results_body))
        !state.filters.isEmpty -> Triple(Icons.Outlined.FilterList, stringResource(R.string.inbox_nothing_matches), stringResource(R.string.ip_no_match_body))
        else -> emptyWords(scope, name)
    }
    EmptyState(
        title, body, modifier = Modifier.padding(top = 24.dp), icon = icon,
        action = when {
            state.search.isNotEmpty() -> ({ OutlineButton(stringResource(R.string.inbox_search_everywhere), { onSearchEverywhere(state.search) }, fullWidth = false, height = 38.dp, tag = "empty-search-everywhere") })
            state.search.isEmpty() && !state.filters.isEmpty -> ({ OutlineButton(stringResource(R.string.ip_clear_filters), { onFilters(InboxFilters()) }, fullWidth = false, height = 38.dp, tag = "empty-clear-filters") })
            else -> null
        },
    )
}

@Composable
private fun emptyWords(scope: InboxScope, name: String): Triple<ImageVector, String, String> {
    val tray = folderIcon(Folder.Unassigned)
    return when (scope) {
        is InboxScope.FolderOf -> when (scope.folder) {
            Folder.Unassigned -> Triple(tray, "Inbox zero", "Every conversation has an owner. New ones land here until someone picks them up.")
            Folder.Mine -> Triple(folderIcon(Folder.Solved), "You’re all caught up", "Nothing assigned to you needs an answer. Tickets you own show up here.")
            Folder.Open -> Triple(tray, "Inbox zero", "No open conversations. When customers write in, they show up here.")
            Folder.Pending -> Triple(folderIcon(Folder.Pending), "Nothing pending", "Pending means you replied and are waiting on the customer. Their next message moves the ticket back to open.")
            Folder.Solved -> Triple(folderIcon(Folder.Solved), "No solved tickets yet", "Solved conversations stay here for reference. A reply from the customer reopens them.")
            Folder.Spam -> Triple(folderIcon(Folder.Spam), "No spam", "Messages marked as spam are kept here, out of the way.")
        }
        is InboxScope.View -> Triple(androidx.compose.material.icons.Icons.Outlined.Search, "Nothing matches this view", "No tickets match this view’s filters right now.")
        is InboxScope.Team -> Triple(
            androidx.compose.material.icons.Icons.Outlined.Search,
            when (scope.tab) { TeamTab.Unassigned -> "Nothing unassigned in $name"; TeamTab.Open -> "Nothing open in $name"; TeamTab.Pending -> "Nothing pending in $name"; TeamTab.All -> "No tickets in $name yet" },
            "New conversations land here when an address, a widget or a routing rule sends them to this team.",
        )
        is InboxScope.Mailbox -> Triple(
            folderIcon(scope.folder),
            when (scope.folder) {
                Folder.Unassigned -> "Nothing unassigned in $name"; Folder.Mine -> "Nothing of yours in $name"; Folder.Open -> "Nothing open in $name"
                Folder.Pending -> "Nothing pending in $name"; Folder.Solved -> "No solved tickets in $name yet"; Folder.Spam -> "No spam in $name"
            },
            "Mail written to this address becomes tickets here, and replies go out from it.",
        )
    }
}
