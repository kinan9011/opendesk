package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.agent.OverviewRules
import de.swovo.opendesk.core.stores.settings.agent.KnowledgeGap
import de.swovo.opendesk.core.stores.settings.agent.OverviewReport
import de.swovo.opendesk.core.stores.settings.agent.OverviewSetup
import de.swovo.opendesk.core.stores.settings.agent.OverviewState
import de.swovo.opendesk.core.stores.settings.agent.ReportDay
import de.swovo.opendesk.core.stores.settings.agent.ReviewItem
import de.swovo.opendesk.core.stores.settings.agent.SetupStep
import de.swovo.opendesk.core.stores.settings.agent.ToolUse
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class AgentOverviewPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private val everyPage = SettingsPage.entries.map { it.id }.toSet()
    private val report = OverviewReport(10, 14, 6, 2, 3, 1, 1.25, listOf(ReportDay("2026-01-01", 4, 2, 1)), listOf(ToolUse("shop__lookup_order", 8, 1)), listOf(KnowledgeGap("Do you ship to Norway?", 3)))
    private val setup = OverviewSetup(2, 6, false, listOf(SetupStep("ai_on", "x", true, false), SetupStep("knowledge", "x", false, false), SetupStep("something_new", "A step nobody knows", false, true)))
    private val item = ReviewItem("m1", "t1", 41, true, "Where is my order?", "It ships soon.", "Ada")
    private fun actions(menu: Set<String> = everyPage, dismiss: String? = null, improve: String? = null) = OverviewActions(
        { log += "range:${it.days}" }, { log += "retry-report" }, { log += "retry-setup" }, { log += "retry-review" },
        { id -> log += "dismiss:$id"; dismiss }, { m, q, a, t -> log += "improve:$m:$q:$a:$t"; improve },
        menu, { log += "page:$it" }, { log += "ticket:$it" }, { log += "kb" },
    )
    private fun page(state: OverviewState, canWrite: Boolean = true, a: OverviewActions = actions()) = rule.setContent { OpendeskTheme { AgentOverviewPage(state, canWrite, a, Any()) } }
    private val full = OverviewState(report = report, reportLoaded = true, setup = setup, setupLoaded = true, review = listOf(item), reviewLoaded = true)

    @Test fun tilesShowTheServersFigures() {
        page(full)
        rule.onNodeWithTag("overview-conversations").assertIsDisplayed()
        rule.onNodeWithText("60%").assertExists()          // resolved 6 of 10
        rule.onNodeWithText("75%").assertExists()          // rated helpful 3 of 4
        rule.onNodeWithText("\$1.25").assertExists()        // the server's figure
        rule.onNodeWithText("2 replies", substring = true).assertDoesNotExist()
        rule.onNodeWithText("14 replies").assertExists()
    }

    @Test fun theChecklistLeavesAfterCompletion() {
        page(full.copy(setup = setup.copy(complete = true)))
        rule.onNodeWithTag("overview-step-knowledge").assertDoesNotExist()
    }

    @Test fun theChecklistShowsItsProgress() {
        page(full)
        rule.onNodeWithText("2 of 6 done").assertExists()
    }

    @Test fun anActionOpensOnlyAPageInTheMenuAndAnUnknownStepHasNoAction() {
        page(full, a = actions(menu = setOf(SettingsPage.Knowledge.id)))
        rule.onNodeWithTag("overview-step-action-knowledge").performClick()
        assertEquals(listOf("page:ws/ai/knowledge"), log)
        rule.onNodeWithTag("overview-step-action-something_new").assertDoesNotExist()
        rule.onNodeWithTag("overview-step-something_new").assertExists()
    }

    @Test fun aStepWhosePageIsNotInTheMenuHasNoAction() {
        page(full, a = actions(menu = emptySet()))
        rule.onNodeWithTag("overview-step-action-knowledge").assertDoesNotExist()
    }

    @Test fun theEmptyStateOffersPlaygroundAndBehaviour() {
        page(full.copy(report = report.copy(conversations = 0, replies = 0)))
        rule.onNodeWithTag("empty-state").assertIsDisplayed()
        rule.onNodeWithTag("overview-playground").performClick()
        rule.onNodeWithTag("overview-behaviour").performClick()
        assertEquals(listOf("page:ws/ai/playground", "page:ws/ai/behaviour"), log)
    }

    @Test fun aFailedReadIsAnErrorRowWithItsOwnRetry() {
        page(OverviewState(reportLoaded = true, reportError = "Couldn't load.", setupLoaded = true, setupError = "Nope.", reviewLoaded = true, reviewError = "Not now."))
        rule.onNodeWithTag("overview-report-retry").performClick()
        rule.onNodeWithTag("overview-setup-retry").performClick()
        rule.onNodeWithTag("overview-review-retry").performScrollTo().performClick()
        assertEquals(listOf("retry-report", "retry-setup", "retry-review"), log)
        rule.onNodeWithTag("overview-review-empty").assertDoesNotExist()
    }

    @Test fun reviewRowsHaveOpenImproveDismissAndNothingElse() {
        page(full)
        rule.onNodeWithTag("review-open-m1").performScrollTo().performClick()
        rule.onNodeWithTag("review-dismiss-m1").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("ticket:t1", "dismiss:m1"), log)
    }

    @Test fun aViewerOrAgentGetsNoWriteControl() {
        page(full, canWrite = false)
        rule.onNodeWithTag("review-open-m1").performScrollTo().assertExists()
        rule.onNodeWithTag("review-dismiss-m1").assertDoesNotExist()
        rule.onNodeWithTag("review-improve-m1").assertDoesNotExist()
    }

    @Test fun improveSendsTheEditedQuestionAndTheAnswerAndClosesOnSuccess() {
        page(full)
        rule.onNodeWithTag("review-improve-m1").performScrollTo().performClick()
        rule.onNodeWithTag("improve-answer-m1").performScrollTo().performTextInput("Within two days.")
        rule.onNodeWithTag("improve-test-m1").performScrollTo().performClick()
        rule.onNodeWithTag("improve-save-m1").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("improve:m1:Where is my order?:Within two days.:true"), log)
        rule.onNodeWithTag("improve-answer-m1").assertDoesNotExist()
    }

    @Test fun improveCannotBeSavedWithoutAnAnswerAndAFailureStaysOpenWithItsLine() {
        page(full, a = actions(improve = "That can't be saved."))
        rule.onNodeWithTag("review-improve-m1").performScrollTo().performClick()
        rule.onNodeWithTag("improve-save-m1").performScrollTo().performClick()
        assertTrue("no answer: nothing sent", log.isEmpty())
        rule.onNodeWithTag("improve-answer-m1").performScrollTo().performTextInput("Soon.")
        rule.onNodeWithTag("improve-save-m1").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("That can't be saved.").assertExists()
        rule.onNodeWithTag("improve-answer-m1").assertExists()
    }

    @Test fun theRangeChipsAskForTheirRange() {
        page(full)
        rule.onNodeWithTag("overview-range-7").performClick()
        rule.onNodeWithTag("overview-range-90").performClick()
        assertEquals(listOf("range:7", "range:90"), log)
        assertEquals(OverviewRules.Range.entries.size, 3)
    }

    @Test fun gapsAndToolsAreTextAndTheKnowledgeBaseLinkIsTheAppsOwn() {
        page(full)
        rule.onNodeWithText("Do you ship to Norway?").performScrollTo().assertExists()
        rule.onNodeWithText("shop · lookup_order").performScrollTo().assertExists()
        rule.onNodeWithTag("overview-kb").performScrollTo().performClick()
        assertEquals(listOf("kb"), log)
    }

    @Test fun noControlIsInert() {
        page(full)
        val tags = listOf("overview-range-7", "overview-range-30", "overview-range-90", "overview-step-action-knowledge", "overview-tools", "overview-kb", "review-open-m1", "review-improve-m1", "review-dismiss-m1")
        for (t in tags) { log.clear(); rule.onNodeWithTag(t).performScrollTo().performClick(); rule.waitForIdle(); assertTrue("$t did nothing", log.isNotEmpty() || t == "review-improve-m1") }
    }

    @Test fun theCostIsNeverComputedOnTheDevice() {
        val src = java.io.File("src/main/kotlin/de/swovo/opendesk/ui/settings/AgentOverviewPages.kt").readText()
        assertTrue("the figure is the report's own", !src.contains("* 0.") && !src.contains("pricePer"))
    }

    @Test fun aDayAndAToolAreReadAsWordsWithTheRightPlural() {
        page(full.copy(report = report.copy(byDay = listOf(ReportDay("2026-01-02", 1, 0, 1)), tools = listOf(ToolUse("shop__x", 1, 1)))))
        rule.onNodeWithText("1 conversation, 0 resolved, 1 handoff").performScrollTo().assertExists()
        rule.onNodeWithText("1 call · 1 error").performScrollTo().assertExists()
    }

    @Test fun theImproveFormSaysWhySaveIsOff() {
        page(full)
        rule.onNodeWithTag("review-improve-m1").performScrollTo().performClick()
        rule.onNodeWithTag("improve-why-m1").performScrollTo().assertExists()
        rule.onNodeWithTag("improve-answer-m1").performScrollTo().performTextInput("Soon.")
        rule.onNodeWithTag("improve-why-m1").assertDoesNotExist()
    }
}
