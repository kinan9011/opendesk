package de.swovo.opendesk.ui.inbox

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import de.swovo.opendesk.ui.shortcuts.trackTyping
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.stores.InboxState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** What the list can ask of its store; the screen holds no store itself. */
class InboxCallbacks(
    val onSearch: (String) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onTeamTab: (TeamTab) -> Unit = {},
    val onMailboxFolder: (Folder) -> Unit = {},
    val onNewTicket: () -> Unit = {},
)

private val MAILBOX_FOLDERS = listOf(Folder.Unassigned, Folder.Mine, Folder.Open, Folder.Pending)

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
) {
    val c = OpendeskTheme.colors
    val selecting = selection.isNotEmpty()
    Column(modifier.fillMaxSize().testTag("inbox-list")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(
                scopeTitle(state.scope, lookups),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).tap(onClick = onShowScopes).semantics { heading() }.testTag("scope-title"),
                maxLines = 1,
            )
            ActionChip(stringResource(R.string.action_new), callbacks.onNewTicket, tag = "open-new")
            Chip(if (state.filters.isEmpty) stringResource(R.string.inbox_filters) else stringResource(R.string.inbox_filters_count, state.filters.count), !state.filters.isEmpty, onShowFilters, tag = "open-filters")
            Chip(stringResource(R.string.inbox_sort), !state.sort.isDefault, onShowSort, tag = "open-sort")
        }
        banner()
        SearchField(state.search, callbacks.onSearch, searchFocus)
        when (val scope = state.scope) {
            is InboxScope.Team -> TabRow { for (tab in TeamTab.entries) Chip(tab.title, scope.tab == tab, { callbacks.onTeamTab(tab) }, tag = "tab-${tab.raw}") }
            is InboxScope.Mailbox -> TabRow { for (f in MAILBOX_FOLDERS) Chip(f.title, scope.folder == f, { callbacks.onMailboxFolder(f) }, tag = "tab-${f.raw}") }
            else -> Unit
        }
        state.summary?.let { s ->
            Text(
                stringResource(R.string.inbox_summary, s.total, s.awaiting),
                style = MaterialTheme.typography.labelSmall, color = c.fg3,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).testTag("summary"),
            )
        }
        if (notice != null) Text(notice, style = MaterialTheme.typography.labelMedium, color = c.dangerFg, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("inbox-notice"))
        HorizontalDivider(color = c.line)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !state.loadedOnce -> Box(Modifier.fillMaxSize().testTag("inbox-loading"), Alignment.Center) { de.swovo.opendesk.ui.components.Busy(color = c.fg3) }
                state.error != null && state.tickets.isEmpty() -> EmptyState(
                    stringResource(R.string.inbox_error_title), state.error,
                    action = { PrimaryButton(stringResource(R.string.action_try_again), callbacks.onRetry, tag = "inbox-retry") },
                )
                state.tickets.isEmpty() -> EmptyState(
                    stringResource(if (state.search.isNotEmpty() || !state.filters.isEmpty) R.string.inbox_nothing_matches else R.string.inbox_empty_title),
                    stringResource(if (state.search.isNotEmpty() || !state.filters.isEmpty) R.string.inbox_nothing_matches_body else R.string.inbox_empty_body),
                )
                else -> TicketColumn(state, selectedId, selection, nowMs, onOpen, onLongPress, callbacks.onLoadMore, selecting, cursorId)
            }
        }
        bottomBar()
    }
}

@Composable
private fun TicketColumn(
    state: InboxState, selectedId: String?, selection: Set<String>, nowMs: Long,
    onOpen: (String) -> Unit, onLongPress: (String) -> Unit, onLoadMore: () -> Unit, selecting: Boolean, cursorId: String?,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(cursorId) { cursorId?.let { id -> state.tickets.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { listState.animateScrollToItem(it) } } }
    val more by rememberUpdatedState(onLoadMore)
    val nearEnd by remember { derivedStateOf { val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0; last >= state.tickets.size - 6 } }
    LaunchedEffect(nearEnd, state.nextCursor, state.tickets.size) { if (nearEnd && state.nextCursor != null) more() }
    LazyColumn(Modifier.fillMaxSize().testTag("ticket-list"), listState) {
        items(state.tickets, key = { it.id }) { ticket ->
            TicketRow(
                ticket, selected = ticket.id == selectedId, cursor = ticket.id == cursorId, selecting = selecting, checked = ticket.id in selection, nowMs = nowMs,
                onClick = { onOpen(ticket.id) }, onLongClick = { onLongPress(ticket.id) },
            )
            HorizontalDivider(color = OpendeskTheme.colors.lineSoft)
        }
        if (state.loadingMore) item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { de.swovo.opendesk.ui.components.Busy(color = OpendeskTheme.colors.fg3) } }
    }
}

@Composable
private fun TabRow(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun SearchField(text: String, onSearch: (String) -> Unit, focus: FocusRequester) {
    var value by remember { mutableStateOf(text) }
    LaunchedEffect(text) { if (text.isEmpty()) value = "" }
    OutlinedTextField(
        value = value, onValueChange = { value = it; onSearch(it) }, singleLine = true,
        placeholder = { Text(stringResource(R.string.inbox_search_hint), color = OpendeskTheme.colors.fg3) },
        shape = RoundedCornerShape(Radius.Control),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
        colors = TextFieldDefaults.colors(focusedContainerColor = OpendeskTheme.colors.sunken, unfocusedContainerColor = OpendeskTheme.colors.sunken, focusedIndicatorColor = OpendeskTheme.colors.lineStrong, unfocusedIndicatorColor = OpendeskTheme.colors.line),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).focusRequester(focus).trackTyping().testTag("inbox-search"),
    )
}


