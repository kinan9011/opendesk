package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.stores.InboxStore
import de.swovo.opendesk.core.stores.TicketCountsStore
import de.swovo.opendesk.core.stores.WorkspaceLookupStore
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuItems
import de.swovo.opendesk.ui.components.MenuRow

/** The list's name: a folder, a view, a team (or "My teams"), or a ticket inbox. */
fun scopeTitle(scope: InboxScope, lookups: WorkspaceLookups): String = when (scope) {
    is InboxScope.FolderOf -> scope.folder.title
    is InboxScope.View -> lookups.views.firstOrNull { it.id == scope.id }?.name ?: "View"
    is InboxScope.Team -> if (scope.id == InboxScope.MY_TEAMS) "My teams" else lookups.teams.firstOrNull { it.id == scope.id }?.name ?: "Team"
    is InboxScope.Mailbox -> lookups.mailboxes.firstOrNull { it.id == scope.id }?.label ?: "Inbox"
}

/** The mark of a folder: the iPhone's own symbols, as the nearest outlined glyphs. */
fun folderIcon(folder: Folder): ImageVector = when (folder) {
    Folder.Unassigned -> Icons.Outlined.Inbox
    Folder.Mine -> Icons.Outlined.PersonOutline
    Folder.Open -> Icons.Outlined.FolderOpen
    Folder.Pending -> Icons.Outlined.Schedule
    Folder.Solved -> Icons.Outlined.CheckCircleOutline
    Folder.Spam -> Icons.Outlined.Report
}

/** Folders, views, teams and ticket inboxes with their counts, as menu groups; a tap picks one. Shared by the picker sheet and the phone's menu sheet. */
@Composable
fun ColumnScope.ScopeGroups(current: InboxScope, counts: TicketCounts?, lookups: WorkspaceLookups, onPick: (InboxScope) -> Unit) {
    MenuGroup(stringResource(R.string.inbox_folders)) {
        MenuItems(Folder.entries) { folder ->
            val scope = InboxScope.FolderOf(folder)
            MenuRow(folder.title, icon = folderIcon(folder), trailing = folder.count(counts)?.takeIf { it > 0 }?.toString(), selected = sameList(scope, current), tag = "scope-${scope.key}", onClick = { onPick(scope) })
        }
    }
    if (lookups.views.isNotEmpty()) MenuGroup(stringResource(R.string.inbox_views)) {
        MenuItems(lookups.views) { view ->
            val scope = InboxScope.View(view.id)
            MenuRow(view.name, icon = Icons.Outlined.Layers, trailing = counts?.views?.get(view.id)?.takeIf { it > 0 }?.toString(), selected = sameList(scope, current), tag = "scope-${scope.key}", onClick = { onPick(scope) })
        }
    }
    if (lookups.teams.isNotEmpty()) MenuGroup(stringResource(R.string.inbox_teams)) {
        val rows = listOf(InboxScope.MY_TEAMS to "My teams") + lookups.teams.map { it.id to it.name }
        MenuItems(rows) { (id, name) ->
            val scope = InboxScope.Team(id, TeamTab.Unassigned)
            val count = if (id == InboxScope.MY_TEAMS) counts?.myTeams?.unassigned else counts?.teams?.get(id)?.unassigned
            MenuRow(name, icon = Icons.Outlined.Groups, trailing = count?.takeIf { it > 0 }?.toString(), selected = sameList(scope, current), tag = "scope-${scope.key}", onClick = { onPick(scope) })
        }
    }
    if (lookups.mailboxes.isNotEmpty()) MenuGroup(stringResource(R.string.inbox_inboxes)) {
        MenuItems(lookups.mailboxes) { box ->
            val scope = InboxScope.Mailbox(box.id, Folder.Unassigned)
            MenuRow(box.label, icon = Icons.Outlined.AlternateEmail, trailing = Folder.Unassigned.count(counts, box.id)?.takeIf { it > 0 }?.toString(), selected = sameList(scope, current), tag = "scope-${scope.key}", onClick = { onPick(scope) })
        }
    }
}

/** The body of the scope sheet (the host puts it in an `OdSheet` under a header). */
@Composable
fun ScopePickerContent(current: InboxScope, counts: TicketCounts?, lookups: WorkspaceLookups, onPick: (InboxScope) -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp).testTag("scope-picker"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScopeGroups(current, counts, lookups, onPick)
    }
}

/**
 * What the phone's menu sheet (the header's menu button) adds above the workspace's areas: the inbox's folders, views, teams and
 * ticket inboxes. A pick opens that list in the Inbox and closes the sheet.
 */
@Composable
fun ColumnScope.InboxScopeExtra(inbox: InboxStore, counts: TicketCountsStore, lookups: WorkspaceLookupStore, onOpened: () -> Unit, close: () -> Unit) {
    val state by inbox.state.collectAsState()
    val countState by counts.state.collectAsState()
    val lookupState by lookups.state.collectAsState()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ScopeGroups(state.scope, countState.counts, lookupState) { inbox.setScope(it); onOpened(); close() }
    }
}

/** A team's tabs and a ticket inbox's folders count as one list when the picker marks the open one. */
internal fun sameList(a: InboxScope, b: InboxScope): Boolean = when {
    a is InboxScope.Team && b is InboxScope.Team -> a.id == b.id
    a is InboxScope.Mailbox && b is InboxScope.Mailbox -> a.id == b.id
    else -> a == b
}
