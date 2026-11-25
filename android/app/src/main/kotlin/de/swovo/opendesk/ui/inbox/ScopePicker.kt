package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.TeamTab
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** The list's name: a folder, a view, a team (or "My teams"), or a ticket inbox. */
fun scopeTitle(scope: InboxScope, lookups: WorkspaceLookups): String = when (scope) {
    is InboxScope.FolderOf -> scope.folder.title
    is InboxScope.View -> lookups.views.firstOrNull { it.id == scope.id }?.name ?: "View"
    is InboxScope.Team -> if (scope.id == InboxScope.MY_TEAMS) "My teams" else lookups.teams.firstOrNull { it.id == scope.id }?.name ?: "Team"
    is InboxScope.Mailbox -> lookups.mailboxes.firstOrNull { it.id == scope.id }?.label ?: "Inbox"
}

private sealed interface Entry {
    data class Header(val text: String) : Entry
    data class Item(val scope: InboxScope, val title: String, val count: Int?) : Entry
}

/** Folders, views, teams and ticket inboxes with their counts; a tap picks one. */
@Composable
fun ScopePickerContent(current: InboxScope, counts: TicketCounts?, lookups: WorkspaceLookups, onPick: (InboxScope) -> Unit) {
    val entries = buildList {
        add(Entry.Header(stringResource(R.string.inbox_folders)))
        for (folder in Folder.entries) add(Entry.Item(InboxScope.FolderOf(folder), folder.title, folder.count(counts)))
        if (lookups.views.isNotEmpty()) {
            add(Entry.Header(stringResource(R.string.inbox_views)))
            for (view in lookups.views) add(Entry.Item(InboxScope.View(view.id), view.name, counts?.views?.get(view.id)))
        }
        if (lookups.teams.isNotEmpty()) {
            add(Entry.Header(stringResource(R.string.inbox_teams)))
            add(Entry.Item(InboxScope.Team(InboxScope.MY_TEAMS, TeamTab.Unassigned), "My teams", counts?.myTeams?.unassigned))
            for (team in lookups.teams) add(Entry.Item(InboxScope.Team(team.id, TeamTab.Unassigned), team.name, counts?.teams?.get(team.id)?.unassigned))
        }
        if (lookups.mailboxes.isNotEmpty()) {
            add(Entry.Header(stringResource(R.string.inbox_inboxes)))
            for (box in lookups.mailboxes) add(Entry.Item(InboxScope.Mailbox(box.id, Folder.Unassigned), box.label, Folder.Unassigned.count(counts, box.id)))
        }
    }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("scope-picker")) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp).padding(vertical = 8.dp)) {
            items(entries) { entry ->
                when (entry) {
                    is Entry.Header -> Text(entry.text, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp))
                    is Entry.Item -> {
                        val here = sameList(entry.scope, current)
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(entry.scope) }.padding(horizontal = 20.dp, vertical = 12.dp).testTag("scope-${entry.scope.key}"),
                            Arrangement.SpaceBetween, Alignment.CenterVertically,
                        ) {
                            Text(entry.title, style = MaterialTheme.typography.bodyMedium, color = if (here) OpendeskTheme.colors.fg else OpendeskTheme.colors.fg2)
                            if (entry.count != null && entry.count > 0) Text(entry.count.toString(), style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
                        }
                    }
                }
            }
        }
    }
}

/** A team's tabs and a ticket inbox's folders count as one list when the picker marks the open one. */
internal fun sameList(a: InboxScope, b: InboxScope): Boolean = when {
    a is InboxScope.Team && b is InboxScope.Team -> a.id == b.id
    a is InboxScope.Mailbox && b is InboxScope.Mailbox -> a.id == b.id
    else -> a == b
}
