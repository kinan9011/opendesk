package de.swovo.opendesk.ui.inbox

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.InboxFilters
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Severity
import de.swovo.opendesk.core.model.TicketSort
import de.swovo.opendesk.core.model.TicketSortKey
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

private fun <T> Set<T>.toggle(item: T): Set<T> = if (item in this) this - item else this + item

/** Filters on top of the open list. A team inbox already is one team and a ticket inbox one address, so those rows are left out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterContent(scope: InboxScope, filters: InboxFilters, lookups: WorkspaceLookups, onChange: (InboxFilters) -> Unit, onDone: () -> Unit) {
    val c = OpendeskTheme.colors
    Surface(shape = RoundedCornerShape(Radius.Panel), color = c.raised, modifier = Modifier.testTag("filters")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(stringResource(R.string.inbox_filters), style = MaterialTheme.typography.titleMedium)
                if (!filters.isEmpty) ActionChip(stringResource(R.string.inbox_filters_clear), { onChange(InboxFilters()) }, tag = "filters-clear")
            }
            Group(stringResource(R.string.filter_priority)) {
                for (p in Priority.entries) Chip(p.title, p in filters.priorities, { onChange(filters.copy(priorities = filters.priorities.toggle(p))) }, tag = "filter-priority-${p.name}")
            }
            Group(stringResource(R.string.filter_channel)) {
                for (ch in Channel.entries) Chip(ch.title, filters.channel == ch, { onChange(filters.copy(channel = if (filters.channel == ch) null else ch)) }, tag = "filter-channel-${ch.name}")
            }
            Group(stringResource(R.string.filter_severity)) {
                for (s in Severity.entries) Chip(s.title, s.name.lowercase() in filters.severities, { onChange(filters.copy(severities = filters.severities.toggle(s.name.lowercase()))) })
                Chip(stringResource(R.string.filter_none), InboxFilters.NO_SEVERITY in filters.severities, { onChange(filters.copy(severities = filters.severities.toggle(InboxFilters.NO_SEVERITY))) })
            }
            if (scope !is InboxScope.Team && lookups.teams.isNotEmpty()) Group(stringResource(R.string.filter_team)) {
                Chip(stringResource(R.string.filter_my_teams), InboxScope.MY_TEAMS in filters.teams, { onChange(filters.copy(teams = filters.teams.toggle(InboxScope.MY_TEAMS))) })
                for (t in lookups.teams) Chip(t.name, t.id in filters.teams, { onChange(filters.copy(teams = filters.teams.toggle(t.id))) })
                Chip(stringResource(R.string.filter_no_team), InboxFilters.NO_TEAM in filters.teams, { onChange(filters.copy(teams = filters.teams.toggle(InboxFilters.NO_TEAM))) })
            }
            if (lookups.tags.isNotEmpty()) Group(stringResource(R.string.filter_label)) {
                for (t in lookups.tags) Chip(t.name, filters.hasTag(t.name), { onChange(filters.toggleTag(t.name)) }, tag = "filter-tag-${t.id}")
                Chip(stringResource(R.string.filter_no_label), filters.untagged, { onChange(if (filters.untagged) filters.withLabelOp(de.swovo.opendesk.core.model.FilterOp.Is) else filters.withLabelOp(de.swovo.opendesk.core.model.FilterOp.Empty)) })
            }
            if (scope !is InboxScope.Mailbox && lookups.mailboxes.isNotEmpty()) Group(stringResource(R.string.filter_inbox)) {
                for (m in lookups.mailboxes) Chip(m.label, filters.mailboxId == m.id, { onChange(filters.copy(mailboxId = if (filters.mailboxId == m.id) null else m.id)) })
            }
            ActionChip(stringResource(R.string.action_done), onDone, tag = "filters-done", emphasised = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

/** The list's order: a key and, for the key chosen, its direction. Picking the open key flips the direction. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SortContent(sort: TicketSort, lookups: WorkspaceLookups, onPick: (TicketSort) -> Unit) {
    val keys = TicketSortKey.builtIn + lookups.fields.filter { it.type in setOf("number", "date", "text") }.map { TicketSortKey.Field(it.key) }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("sort")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.inbox_sort), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (key in keys) {
                    val open = sort.key == key
                    Chip(
                        if (open) key.title + " · " + key.directionTitle(sort.descending) else key.title, open,
                        { onPick(if (open) sort.copy(descending = !sort.descending) else TicketSort(key, key.defaultDescending)) },
                        tag = "sort-${key.raw}",
                    )
                }
            }
        }
    }
}
