package de.swovo.opendesk.ui.reports

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.core.model.ReportAgentWork
import de.swovo.opendesk.core.model.ReportAgents
import de.swovo.opendesk.core.model.ReportAgentRow
import de.swovo.opendesk.core.model.ReportDay
import de.swovo.opendesk.core.model.ReportDelta
import de.swovo.opendesk.core.model.ReportOnlineTime
import de.swovo.opendesk.core.model.ReportOverview
import de.swovo.opendesk.core.model.ReportRange
import de.swovo.opendesk.core.model.ReportTeamFilter
import de.swovo.opendesk.core.model.ReportTeamRow
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.stores.ReportKey
import de.swovo.opendesk.core.stores.ReportsState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

class ReportFormatTest {
    @Test fun minutesAreShortAndAMissingValueIsADash() {
        assertEquals("–", ReportFormat.minutes(null)); assertEquals("12 min", ReportFormat.minutes(12.4)); assertEquals("1 h", ReportFormat.minutes(60.0)); assertEquals("1 h 5 min", ReportFormat.minutes(65.0))
        assertEquals("2 d", ReportFormat.minutes(2880.0)); assertEquals("1 d 3 h", ReportFormat.minutes(1620.0))
    }

    @Test fun theChangeIsSignedAndTheNumberIsShownAsTheApiSentIt() {
        assertEquals("+2 (+20%)", ReportFormat.delta(ReportDelta.of(12, 10))); assertEquals("-5 (-50%)", ReportFormat.delta(ReportDelta.of(5, 10))); assertEquals("+3", ReportFormat.delta(ReportDelta.of(3, 0)))
        assertEquals("0 (0%)", ReportFormat.delta(ReportDelta.of(4, 4))); assertNull(ReportFormat.delta(null)); assertEquals("4.5", ReportFormat.number(4.5)); assertEquals("7", ReportFormat.number(7.0))
    }

    @Test fun theGridHasMoreColumnsOnAWiderWindow() {
        fun cols(w: Int) = ReportFormat.columns(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(w.toFloat(), 900f))
        assertEquals(1, cols(400)); assertEquals(2, cols(700)); assertEquals(3, cols(1000))
    }

    @Test fun labelsReadAsWords() { assertEquals("Live chat", ReportFormat.label("live_chat")); assertEquals("Email", ReportFormat.label("email")) }
}

class ChartTextTest {
    private val s = listOf(ChartSeries("Created", listOf(3, 5), Color.Red), ChartSeries("Solved", listOf(2, 4), Color.Green))

    @Test fun aShortSeriesIsReadValueByValue() { assertEquals("By day: 1 Jan Created 3, Solved 2; 2 Jan Created 5, Solved 4", ChartText.series("By day", listOf("1 Jan", "2 Jan"), s)) }

    @Test fun aLongSeriesNamesItsSpanAndTheTableNeverASumOrAnAverage() {
        val labels = (1..30).map { "d$it" }; val text = ChartText.series("By day", labels, listOf(ChartSeries("Created", List(30) { it }, Color.Red)))
        assertEquals("By day: 30 points from d1 to d30. The data table lists every value.", text)
    }

    @Test fun barsAndEmptyData() {
        assertEquals("Channels: Email 6; Chat 4", ChartText.bars("Channels", listOf("Email", "Chat"), listOf(6, 4))); assertEquals("Channels: no data", ChartText.bars("Channels", emptyList(), emptyList()))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h4000dp")
class ReportsScreenTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val today = LocalDate.of(2026, 3, 31)
    private val actions = ReportsActions({ calls += "range:$it" }, { calls += "team:$it" }, { calls += "retry" }, { calls += "retry-agents" })
    private val overview = ReportOverview(
        created = 10, solved = 7, openNow = 4, firstResponseP50 = 12.5, csatAvg = 4.5, csatCount = 3, slaBreached = 1,
        byDay = listOf(ReportDay("2026-03-30", 4, 3), ReportDay("2026-03-31", 6, 4)), byChannel = mapOf("email" to 6, "chat" to 4), bySeverity = mapOf("sev1" to 1),
        byAgent = listOf(ReportAgentRow(UserRef("u1", "Ada"), 5, 9.0)), byTeam = listOf(ReportTeamRow("t1", 4, 3, 1, 10.0), ReportTeamRow(null, 6, 4, 3, null)),
    )
    private fun state(o: ReportOverview? = overview, prev: ReportOverview? = overview.copy(created = 8), agents: ReportAgents? = null, error: String? = null, unavailable: Boolean = false, agentsError: String? = null) =
        ReportsState(range = ReportRange.preset(ReportRange.Preset.Month, today), overview = o, previous = prev, agents = agents, error = error, agentsUnavailable = unavailable, agentsError = agentsError, overviewFor = o?.let { ReportKey(ReportRange.preset(ReportRange.Preset.Month, today), ReportTeamFilter.All) }, previousFor = prev?.let { ReportKey(ReportRange.preset(ReportRange.Preset.Month, today).previous, ReportTeamFilter.All) })
    private fun show(s: ReportsState, columns: Int = 1) = rule.setContent { OpendeskTheme { ReportsContent(s, listOf("t1" to "Support"), today, columns, actions) } }

    @Test fun figuresAreTheApiValuesWithTheChangeAgainstThePeriodBefore() {
        show(state())
        rule.onNodeWithTag("reports-created").assertIsDisplayed(); rule.onNodeWithText("10").assertIsDisplayed(); rule.onNodeWithTag("reports-created-delta").assertIsDisplayed()
        rule.onNodeWithText("+2 (+25%) vs the period before").assertIsDisplayed(); rule.onNodeWithText("13 min").assertIsDisplayed(); rule.onNodeWithText("4.5 / 5").assertIsDisplayed()
        rule.onAllNodesWithTag("reports-open-delta").assertCountEquals(0)
    }

    @Test fun aPeriodBeforeThatBelongsToAnotherRangeNeverGivesAChangeFigure() {
        val st = state().copy(previousFor = ReportKey(ReportRange.preset(ReportRange.Preset.Week, today).previous, ReportTeamFilter.All))
        show(st); rule.onAllNodesWithTag("reports-created-delta").assertCountEquals(0); rule.onNodeWithTag("reports-created").assertIsDisplayed()
    }

    @Test fun figuresOfAnotherRangeAreNotShownAtAll() {
        show(state().copy(overviewFor = ReportKey(ReportRange.preset(ReportRange.Preset.Week, today), ReportTeamFilter.All), loading = true)); rule.onAllNodesWithTag("reports-figures").assertCountEquals(0); rule.onNodeWithTag("reports-loading").assertIsDisplayed()
    }

    @Test fun whileLoadingWithNothingShownThereIsAVisibleLoadingState() { show(state(o = null).copy(loading = true)); rule.onNodeWithTag("reports-loading").assertIsDisplayed() }

    @Test fun withoutAnEarlierPeriodThereIsNoChangeShown() { show(state(prev = null)); rule.onAllNodesWithTag("reports-created-delta").assertCountEquals(0) }

    @Test fun everyChartHasADescriptionAndATableAlternative() {
        show(state())
        for (tag in listOf("reports-days", "reports-channels", "reports-severity")) {
            val node = rule.onNodeWithTag("$tag-drawing").fetchSemanticsNode()
            assertTrue("$tag has a content description", node.config.toString().contains("ContentDescription"))
            rule.onAllNodesWithTag("$tag-table").assertCountEquals(0); rule.onNodeWithTag("$tag-data-toggle").performClick(); rule.onNodeWithTag("$tag-table").assertIsDisplayed()
        }
    }

    @Test fun theDayChartTableListsTheApisValues() {
        show(state()); rule.onNodeWithTag("reports-days-data-toggle").performClick()
        rule.onNodeWithText("2026-03-30").assertIsDisplayed(); rule.onNodeWithText("2026-03-31").assertIsDisplayed()
    }

    @Test fun anEmptyChartSaysNoData() { show(state(overview.copy(byDay = emptyList(), byChannel = emptyMap(), bySeverity = null, byTeam = null, created = 1))); rule.onNodeWithText("No data").assertIsDisplayed() }

    @Test fun aReportWithNothingInItIsTheSharedEmptyState() { show(state(ReportOverview(), prev = ReportOverview())); rule.onNodeWithText("No data for this period").assertIsDisplayed() }

    @Test fun agentWorkShowsEachMembersRowAndOnlineTimeOnlyWhenTheReportHasIt() {
        val rows = listOf(ReportAgentWork(UserRef("u1", "Ada"), 6, 5, 20, 3, 2.0, 11.0, 30.0, 125.0))
        show(state(agents = ReportAgents(rows, ReportOnlineTime.All))); rule.onNodeWithText("Ada").assertIsDisplayed(); rule.onNodeWithText("2 h 5 min").assertIsDisplayed()
    }

    @Test fun noOnlineTimeColumnWhenTheWorkspaceTurnedItOff() {
        show(state(agents = ReportAgents(listOf(ReportAgentWork(UserRef("u1", "Ada"), onlineMinutes = 125.0)), ReportOnlineTime.Off))); rule.onAllNodesWithText("Online time").assertCountEquals(0)
    }

    @Test fun anOlderServerWithoutTheAgentsReportSaysSoAndShowsTheOverviewsAgents() {
        show(state(unavailable = true)); rule.onNodeWithText("The agents report needs a newer server.").assertIsDisplayed(); rule.onNodeWithText("Ada").assertIsDisplayed()
    }

    @Test fun anAgentsFailureOffersTryAgainAlone() { show(state(agentsError = "Couldn't reach the server.")); rule.onNodeWithTag("reports-agents-retry").performClick(); assertEquals(listOf("retry-agents"), calls) }

    @Test fun periodAndTeamPickersReachTheStore() {
        show(state()); rule.onNodeWithTag("reports-range-week").performClick(); rule.onNodeWithTag("reports-team-t1").performClick(); rule.onNodeWithTag("reports-team-none").performClick()
        assertEquals(listOf("range:Week", "team:Team(id=t1)", "team:None"), calls)
    }

    @Test fun theLoadedRangeAndTeamAreMarkedAsChosen() { show(state()); rule.onNodeWithTag("reports-range-month").assertIsDisplayed(); rule.onNodeWithTag("reports-team-all").assertIsDisplayed() }

    @Test fun aFailureWithNothingLoadedOffersTryAgain() { show(state(o = null, error = "Couldn't reach the server.")); rule.onNodeWithTag("reports-retry").performClick(); assertEquals(listOf("retry"), calls) }

    @Test fun theTeamTableNamesTeamsAndTheNoTeamRow() { show(state()); rule.onNodeWithTag("reports-teams").assertIsDisplayed(); rule.onAllNodesWithText("Support").assertCountEquals(2); rule.onAllNodesWithText("No team").assertCountEquals(2) }

    @Test fun moreColumnsStillShowEverySection() { show(state(), columns = 3); rule.onNodeWithTag("reports-grid").assertIsDisplayed(); rule.onNodeWithTag("reports-figures").assertIsDisplayed() }
}
