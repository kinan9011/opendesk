package de.swovo.opendesk.ui.reports

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.ReportAgentWork
import de.swovo.opendesk.core.model.ReportDelta
import de.swovo.opendesk.core.model.ReportOverview
import de.swovo.opendesk.core.model.ReportRange
import de.swovo.opendesk.core.model.ReportTeamFilter
import de.swovo.opendesk.core.stores.ReportKey
import de.swovo.opendesk.core.stores.ReportsState
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import java.time.LocalDate

class ReportsActions(val onRange: (ReportRange.Preset) -> Unit, val onTeam: (ReportTeamFilter) -> Unit, val onRetry: () -> Unit, val onRetryAgents: () -> Unit)

/**
 * The reports screen: the period and team pickers, then cards of figures, charts with their data tables, and each agent's work, in a grid of
 * [columns] (one on a phone, two or three on a tablet). Every figure is what the API answered; the only derived number is the change against the
 * period before, from two API reads.
 */
@Composable
fun ReportsContent(state: ReportsState, teams: List<Pair<String, String>>, today: LocalDate, columns: Int, actions: ReportsActions, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxSize().testTag("reports")) {
        Text(stringResource(R.string.nav_reports), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 10.dp).semantics { heading() })
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
            ReportRange.Preset.entries.forEach { p ->
                Chip(stringResource(when (p) { ReportRange.Preset.Week -> R.string.reports_range_week; ReportRange.Preset.Fortnight -> R.string.reports_range_fortnight; ReportRange.Preset.Month -> R.string.reports_range_month; ReportRange.Preset.Quarter -> R.string.reports_range_quarter }), state.range == ReportRange.preset(p, today), { actions.onRange(p) }, tag = "reports-range-${p.name.lowercase()}")
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
            Chip(stringResource(R.string.reports_all_teams), state.team == ReportTeamFilter.All, { actions.onTeam(ReportTeamFilter.All) }, tag = "reports-team-all")
            teams.forEach { (id, name) -> Chip(name, state.team == ReportTeamFilter.Team(id), { actions.onTeam(ReportTeamFilter.Team(id)) }, tag = "reports-team-$id") }
            Chip(stringResource(R.string.reports_no_team), state.team == ReportTeamFilter.None, { actions.onTeam(ReportTeamFilter.None) }, tag = "reports-team-none")
        }
        val current = ReportKey(state.range, state.team)
        val overview = state.overview?.takeIf { state.overviewFor == current }
        when {
            overview == null && state.error != null -> EmptyState(state.error, "", action = { SecondaryButton(stringResource(R.string.action_try_again), actions.onRetry, tag = "reports-retry") })
            overview == null -> Text(if (state.loading) stringResource(R.string.reports_loading) else "", Modifier.padding(16.dp).testTag("reports-loading"))
            overview.isEmpty && overview.byDay.isEmpty() -> EmptyState(stringResource(R.string.reports_empty_title), stringResource(R.string.reports_empty_body))
            else -> ReportGrid(state, overview, teams, columns, actions)
        }
    }
}

@Composable
private fun ReportGrid(state: ReportsState, o: ReportOverview, teams: List<Pair<String, String>>, columns: Int, actions: ReportsActions) {
    // The change is computed only when both periods belong to the current range and team.
    val prev = state.previous?.takeIf { state.previousFor == ReportKey(state.range.previous, state.team) }
    val teamNames = teams.toMap()
    LazyVerticalGrid(GridCells.Fixed(columns.coerceAtLeast(1)), Modifier.fillMaxSize().testTag("reports-grid"), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) { ReportFigures(o, prev) }
        item { DayChart(o) }
        if (o.byChannel.isNotEmpty()) item { CountChart(stringResource(R.string.reports_by_channel), stringResource(R.string.reports_col_channel), o.byChannel.entries.sortedByDescending { it.value }.map { ReportFormat.label(it.key) to it.value }, "reports-channels") }
        o.bySeverity?.takeIf { s -> s.values.any { it > 0 } }?.let { sev -> item { CountChart(stringResource(R.string.reports_by_severity), stringResource(R.string.reports_by_severity), sev.entries.map { ReportFormat.label(it.key) to it.value }, "reports-severity") } }
        o.byTeam?.takeIf { it.isNotEmpty() }?.let { rows -> item { TeamTable(rows, teamNames) } }
        item(span = { GridItemSpan(maxLineSpan) }) { AgentWork(state, o, actions) }
    }
}

@Composable
private fun ReportFigures(o: ReportOverview, prev: ReportOverview?) {
    @Composable fun card(title: String, value: String, delta: ReportDelta?, tag: String) = FigureCard(title, value, ReportFormat.delta(delta), tag)
    Column(Modifier.testTag("reports-figures"), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { card(stringResource(R.string.reports_created), "${o.created}", ReportDelta.of(o.created, prev?.created), "reports-created") }
            Box(Modifier.weight(1f)) { card(stringResource(R.string.reports_solved), "${o.solved}", ReportDelta.of(o.solved, prev?.solved), "reports-solved") }
            Box(Modifier.weight(1f)) { card(stringResource(R.string.reports_open_now), "${o.openNow}", null, "reports-open") }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { card(stringResource(R.string.reports_first_response), ReportFormat.minutes(o.firstResponseP50), ReportDelta.of(o.firstResponseP50, prev?.firstResponseP50), "reports-first-response") }
            Box(Modifier.weight(1f)) { card(stringResource(R.string.reports_resolution), ReportFormat.minutes(o.resolutionP50), ReportDelta.of(o.resolutionP50, prev?.resolutionP50), "reports-resolution") }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { card(stringResource(R.string.reports_csat), o.csatAvg?.let { ReportFormat.number(it) + " / 5" } ?: "–", ReportDelta.of(o.csatAvg, prev?.csatAvg), "reports-csat") }
            Box(Modifier.weight(1f)) { card(stringResource(R.string.reports_sla_breached), "${o.slaBreached}", ReportDelta.of(o.slaBreached, prev?.slaBreached), "reports-sla") }
        }
    }
}

@Composable
private fun Box(modifier: Modifier, content: @Composable () -> Unit) = androidx.compose.foundation.layout.Box(modifier) { content() }

@Composable
fun FigureCard(title: String, value: String, delta: String?, tag: String, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(tag), Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = c.fg3)
        Text(value, style = MaterialTheme.typography.titleLarge)
        if (delta != null) Text(stringResource(R.string.reports_vs_previous, delta), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("$tag-delta"))
    }
}

@Composable
private fun DayChart(o: ReportOverview) {
    val c = OpendeskTheme.colors
    val title = stringResource(R.string.reports_by_day)
    val created = stringResource(R.string.reports_created); val solved = stringResource(R.string.reports_solved)
    val labels = o.byDay.map { it.date }
    val series = listOf(ChartSeries(created, o.byDay.map { it.created }, c.info), ChartSeries(solved, o.byDay.map { it.solved }, c.ok))
    ChartCard(title, ChartText.series(title, labels, series), listOf(stringResource(R.string.reports_col_day), created, solved), o.byDay.map { listOf(it.date, "${it.created}", "${it.solved}") }, tag = "reports-days") {
        if (labels.isEmpty()) Text(stringResource(R.string.reports_chart_empty), style = MaterialTheme.typography.bodySmall, color = c.fg3) else LineChart(labels, series)
    }
}

@Composable
private fun CountChart(title: String, header: String, rows: List<Pair<String, Int>>, tag: String) {
    val c = OpendeskTheme.colors
    ChartCard(title, ChartText.bars(title, rows.map { it.first }, rows.map { it.second }), listOf(header, stringResource(R.string.reports_col_count)), rows.map { listOf(it.first, "${it.second}") }, tag = tag) {
        BarChart(rows.map { it.first }, rows.map { it.second }, c.fg2)
    }
}

@Composable
private fun TeamTable(rows: List<de.swovo.opendesk.core.model.ReportTeamRow>, names: Map<String, String>) {
    val none = stringResource(R.string.reports_no_team)
    val title = stringResource(R.string.reports_by_team)
    Column(Modifier.testTag("reports-teams"), Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        ChartTable(
            listOf(stringResource(R.string.reports_col_team), stringResource(R.string.reports_created), stringResource(R.string.reports_solved), stringResource(R.string.reports_open_now), stringResource(R.string.reports_first_response)),
            rows.map { r -> listOf(r.teamId?.let { names[it] } ?: if (r.teamId == null) none else "…", "${r.created}", "${r.solved}", "${r.openNow}", ReportFormat.minutes(r.firstResponseP50)) },
        )
    }
}

@Composable
private fun AgentWork(state: ReportsState, o: ReportOverview, actions: ReportsActions) {
    val c = OpendeskTheme.colors
    Column(Modifier.testTag("reports-agents"), Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.reports_agent_work), style = MaterialTheme.typography.titleSmall)
        val agents = state.agents
        when {
            state.agentsError != null -> { Text(state.agentsError, color = c.dangerFg, style = MaterialTheme.typography.bodySmall); SecondaryButton(stringResource(R.string.action_try_again), actions.onRetryAgents, tag = "reports-agents-retry") }
            state.agentsUnavailable -> {
                Text(stringResource(R.string.reports_agents_unavailable), style = MaterialTheme.typography.bodySmall, color = c.fg3)
                ChartTable(listOf(stringResource(R.string.reports_col_agent), stringResource(R.string.reports_solved), stringResource(R.string.reports_first_response)), o.byAgent.map { listOf(it.user.displayName, "${it.solved}", ReportFormat.minutes(it.firstResponseP50)) })
            }
            agents != null -> AgentWorkTable(agents.data, agents.onlineTime.shown)
        }
    }
}

@Composable
fun AgentWorkTable(rows: List<ReportAgentWork>, online: Boolean) {
    val headers = listOf(stringResource(R.string.reports_col_agent), stringResource(R.string.reports_col_assigned), stringResource(R.string.reports_solved), stringResource(R.string.reports_col_replies), stringResource(R.string.reports_col_notes), stringResource(R.string.reports_first_response), stringResource(R.string.reports_col_handle)) +
        if (online) listOf(stringResource(R.string.reports_col_online)) else emptyList()
    ChartTable(
        headers,
        rows.map { r -> listOf(r.user.displayName, "${r.assigned}", "${r.solved}", "${r.replies}", "${r.notes}", ReportFormat.minutes(r.firstResponseP50), ReportFormat.minutes(r.handleP50)) + if (online) listOf(ReportFormat.minutes(r.onlineMinutes)) else emptyList() },
        Modifier.testTag("reports-agent-table"),
    )
}
