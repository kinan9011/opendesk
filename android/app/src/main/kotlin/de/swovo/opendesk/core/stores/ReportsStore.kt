package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.ReportAgents
import de.swovo.opendesk.core.model.ReportOverview
import de.swovo.opendesk.core.model.ReportRange
import de.swovo.opendesk.core.model.ReportTeamFilter
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The range and team a set of figures was asked for. */
data class ReportKey(val range: ReportRange, val team: ReportTeamFilter)

data class ReportsState(
    val range: ReportRange,
    val team: ReportTeamFilter = ReportTeamFilter.All,
    val overview: ReportOverview? = null,
    /** The same-length period before, for the change against it. */
    val previous: ReportOverview? = null,
    val agents: ReportAgents? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val agentsError: String? = null,
    /** The server has no agents report (an older one): the overview's agents stand in. */
    val agentsUnavailable: Boolean = false,
    /** What [overview] and [previous] were asked for: a figure is shown only while it belongs to the current range and team. */
    val overviewFor: ReportKey? = null,
    val previousFor: ReportKey? = null,
)

/**
 * Reports for a period and team: the overview, the period before it, and each member's work. Every figure is what the API answered: nothing is
 * counted or averaged here (the open work behind the figures is not read from the ticket list at all). Every request carries the workspace id of
 * the hub's binding (one of the person's memberships), the team filter is only ever a team of the loaded team list or `none`, and an answer
 * to an older range or team, or to a restart, is dropped by a generation.
 */
class ReportsStore(private val scope: CoroutineScope, private val today: () -> LocalDate = { LocalDate.now() }) {
    private val mutable = MutableStateFlow(ReportsState(range = ReportRange.preset(ReportRange.Preset.Month, today())))
    val state: StateFlow<ReportsState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private var bound: Bound? = null
    private var teams: () -> Set<String> = { emptySet() }
    @Volatile private var generation = 0
    private var job: Job? = null

    fun start(api: ApiClient, bound: Bound, teamIds: () -> Set<String>) {
        stop()
        this.api = api; this.bound = bound; this.teams = teamIds
        reload()
    }

    fun stop() {
        generation++
        job?.cancel()
        api = null; bound = null; teams = { emptySet() }
        mutable.value = ReportsState(range = ReportRange.preset(ReportRange.Preset.Month, today()))
    }

    /** The figures of the old range or team never stay under the new one: they are cleared with the change. */
    private fun cleared(s: ReportsState) = s.copy(overview = null, previous = null, agents = null, overviewFor = null, previousFor = null, error = null, agentsError = null, agentsUnavailable = false, loading = true)

    fun setRange(range: ReportRange) { if (range != mutable.value.range) { mutable.update { cleared(it).copy(range = range) }; reload() } }

    /** A team filter the loaded team list does not hold is refused (`false`), so an id of nothing the person can see is never sent. */
    fun setTeam(team: ReportTeamFilter): Boolean {
        if (team is ReportTeamFilter.Team && (!Ids.ok(team.id) || team.id !in teams())) return false
        if (team != mutable.value.team) { mutable.update { cleared(it).copy(team = team) }; reload() }
        return true
    }

    private fun query(range: ReportRange, team: ReportTeamFilter): Map<String, String> = buildMap { putAll(range.query); team.queryValue?.let { put("team_id", it) } }

    fun reload() { job?.cancel(); job = scope.launch { refresh() } }

    suspend fun refresh() {
        val client = api ?: return
        val b = bound ?: return
        val gen = ++generation
        val s0 = mutable.value
        mutable.update { it.copy(loading = true) }
        try {
            val current = client.get<ReportOverview>("v1/reports/overview", query(s0.range, s0.team), b.scope)
            if (gen != generation) return
            mutable.update { it.copy(overview = current, overviewFor = ReportKey(s0.range, s0.team), error = null) }
            val before = try { client.get<ReportOverview>("v1/reports/overview", query(s0.range.previous, s0.team), b.scope) } catch (c: CancellationException) { throw c } catch (_: Exception) { null }
            if (gen != generation) return
            mutable.update { it.copy(previous = before, previousFor = before?.let { ReportKey(s0.range.previous, s0.team) }) }
            loadAgents(client, b, s0, gen)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (gen == generation) {
                if (e is ApiError && e.statusOrZero == 404 && s0.team is ReportTeamFilter.Team) {
                    // The team the filter named is gone: a reload without it, not an error screen.
                    mutable.update { cleared(it).copy(team = ReportTeamFilter.All) }
                    reload()
                } else mutable.update { it.copy(error = e.userMessage) }
            }
        } finally {
            if (gen == generation) mutable.update { it.copy(loading = false) }
        }
    }

    private suspend fun loadAgents(client: ApiClient, b: Bound, s0: ReportsState, gen: Int) {
        try {
            val agents = client.get<ReportAgents>("v1/reports/agents", query(s0.range, s0.team), b.scope)
            if (gen == generation) mutable.update { it.copy(agents = agents, agentsError = null, agentsUnavailable = false) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (gen != generation) return
            if (e is ApiError && e.statusOrZero == 404) mutable.update { it.copy(agents = null, agentsUnavailable = true) }
            else mutable.update { it.copy(agentsError = e.userMessage) }
        }
    }

    fun reloadAgents() {
        val client = api ?: return
        val b = bound ?: return
        val gen = generation
        mutable.update { it.copy(agentsError = null) }
        scope.launch { loadAgents(client, b, mutable.value, gen) }
    }
}
