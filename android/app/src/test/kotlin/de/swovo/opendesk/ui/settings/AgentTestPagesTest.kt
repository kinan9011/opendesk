package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.stores.settings.agent.RunsState
import de.swovo.opendesk.core.stores.settings.agent.TestChoices
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class AgentTestPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun test(id: String, name: String = "Refund") = obj("""{"id":"$id","name":"$name","messages":[{"role":"visitor","text":"Can I get a refund?"}],"expectations":[{"kind":"mentions","value":"14 days"}]}""")
    private fun run(id: String, status: String = "done", usd: String = "0.05") = obj("""{"id":"$id","status":"$status","total":2,"passed":1,"failed":1,"errored":0,"usd":$usd}""")
    private val list = ListActions(
        { log += "open:$it" }, { log += "close" }, { e -> log += "save:" + e.keys.joinToString(","); null }, { _, _ -> null }, { id -> log += "delete:$id"; null }, { _, _ -> null },
    )
    private val actions = TestActions(list, { ids -> log += "run:$ids"; null }, { id -> log += "cancel:$id"; null }, { id -> log += "openRun:$id" }, { log += "closeRun" })
    private fun page(tests: SpecListState = SpecListState(listOf(test("t1"), test("t2", "Shipping")), loaded = true), runs: RunsState = RunsState(loaded = true), choices: TestChoices = TestChoices(loaded = true), canWrite: Boolean = true) =
        rule.setContent { OpendeskTheme { AgentTestsPage(tests, runs, choices, canWrite, actions, "s1") } }

    @Test fun aViewerOrAgentGetsNoControls() {
        page(runs = RunsState(listOf(run("r1")), loaded = true), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("test-new", "run-all", "test-run-t1", "test-edit-t1", "test-delete-t1", "run-cancel")) rule.onNodeWithTag(t).assertDoesNotExist()
        rule.onNodeWithTag("run-open-r1").assertIsDisplayed()
    }

    @Test fun runningNamesTheCostAndOnlyThenAsksTheStore() {
        page()
        rule.onNodeWithTag("run-all").performClick(); rule.waitForIdle()
        rule.onNodeWithText("AI balance", substring = true).assertExists()
        assertTrue(log.none { it.startsWith("run") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("run:null"), log)
    }

    @Test fun oneTestRunsWithItsOwnId() {
        page()
        rule.onNodeWithTag("test-run-t2").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("run:[t2]"), log)
    }

    @Test fun whileARunGoesNoRunControlIsDrawnAndItCanBeStopped() {
        page(runs = RunsState(listOf(run("r1", "running")), loaded = true))
        rule.onNodeWithTag("run-all").assertDoesNotExist()
        rule.onNodeWithTag("test-run-t1").assertDoesNotExist()
        rule.onNodeWithTag("run-active").assertIsDisplayed()
        rule.onNodeWithTag("run-cancel").performClick(); rule.waitForIdle()
        assertEquals(listOf("cancel:r1"), log)
    }

    @Test fun noRunAllWithoutTests() {
        page(SpecListState(emptyList(), loaded = true))
        rule.onNodeWithTag("run-all").assertDoesNotExist()
        rule.onNodeWithTag("tests-empty").assertIsDisplayed()
    }

    @Test fun aFailedListIsAnErrorNotNoTests() {
        page(SpecListState(emptyList(), loaded = true, error = "The tests couldn't be loaded."))
        rule.onNodeWithText("The tests couldn't be loaded.").assertExists()
        rule.onNodeWithTag("tests-empty").assertDoesNotExist()
    }

    @Test fun deleteAsksFirstAndNamesTheTest() {
        page()
        rule.onNodeWithTag("test-delete-t1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("“Refund”", substring = true).assertExists()
        assertTrue(log.none { it.startsWith("delete") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("delete:t1"), log)
    }

    @Test fun theRunsShowTheServersCostAndCounts() {
        page(runs = RunsState(listOf(run("r1", usd = "0.0512")), loaded = true))
        rule.onNodeWithText("Cost: US$0.0512", substring = true).assertExists()
        rule.onNodeWithText("1 passed · 1 failed · 0 couldn't be checked of 2", substring = true).assertExists()
    }

    @Test fun opensAndClosesOneRunsResults() {
        page(runs = RunsState(listOf(run("r1")), loaded = true))
        rule.onNodeWithTag("run-open-r1").performClick(); rule.waitForIdle()
        assertEquals(listOf("openRun:r1"), log)
    }

    @Test fun resultsAreShownAsPlainTextNeverRendered() {
        val detail = obj("""{"id":"r1","status":"done","results":[{"test_id":"t1","status":"failed","previous_status":"passed","answer_html":"<p>See <b>this</b><script>alert(1)</script> <a href=\"https://evil.example\">link</a></p>","checks":[{"kind":"mentions","value":"14 days","passed":false,"reason":"It said <b>30</b> days"}],"usd":0.01}]}""")
        page(runs = RunsState(listOf(run("r1")), loaded = true, openId = "r1", detail = detail))
        rule.onNodeWithText("Newly failing", substring = true).assertExists()
        val shown = rule.onNodeWithTag("result-answer-0", useUnmergedTree = true)
        shown.assertExists()
        rule.onNodeWithText("alert(1)", substring = true).assertDoesNotExist()
        rule.onNodeWithText("It said <b>30</b> days", substring = true).assertExists()
    }

    @Test fun aRunDetailThatFailedToLoadSaysSo() {
        page(runs = RunsState(listOf(run("r1")), loaded = true, openId = "r1", detailError = "The results couldn't be loaded."))
        rule.onNodeWithTag("run-detail-error").assertExists()
        rule.onNodeWithTag("run-detail-loading").assertDoesNotExist()
    }

    @Test fun aResultOfADeletedTestIsNamedAsSuch() {
        val detail = obj("""{"id":"r1","status":"done","results":[{"test_id":"gone","status":"passed"}]}""")
        page(runs = RunsState(listOf(run("r1")), loaded = true, openId = "r1", detail = detail))
        rule.onNodeWithText("A test that was deleted").assertExists()
    }

    @Test fun theConversationHasOneVisitorRowAndAtMostSixAndTheLastCanBeRemovedDownToOne() {
        val tests = SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 0, JsonObject(emptyMap())))
        page(tests)
        rule.onNodeWithTag("test-form-messages-0-text").performScrollTo().assertExists()
        rule.onNodeWithTag("test-form-messages-0-remove").assertDoesNotExist()
        for (i in 1..5) { rule.onNodeWithTag("test-form-messages-add").performScrollTo().performClick(); rule.waitForIdle() }
        rule.onNodeWithTag("test-form-messages-add").assertDoesNotExist()
        rule.onNodeWithTag("test-form-messages-5-remove").performScrollTo().assertExists()
    }

    @Test fun aToolIsChosenFromTheListAndATypedOneIsOfferedOnlyWhenTheListFailed() {
        val open = SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 0, JsonObject(emptyMap())))
        page(open, choices = TestChoices(loaded = true, tools = listOf("linear__search")))
        rule.onNodeWithTag("test-form-exp-add").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-kind-uses_tool").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-tool-0").performScrollTo().assertExists()
        rule.onNodeWithTag("test-form-exp-0-value").assertDoesNotExist()
    }

    @Test fun whenTheToolListFailedTheToolIsTypedAndTheLineSaysSo() {
        val open = SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 0, JsonObject(emptyMap())))
        page(open, choices = TestChoices(loaded = true, toolsError = "x"))
        rule.onNodeWithTag("test-form-exp-add").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-kind-uses_tool").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-tools-error").performScrollTo().assertExists()
        rule.onNodeWithTag("test-form-exp-0-value").performScrollTo().performTextInput("linear__search")
    }

    @Test fun statusWordsAreFixedAndAnUnknownStatusIsUnknown() {
        assertEquals("Stopped", runStatusWords("cancelled"))
        assertEquals("Unknown", runStatusWords("<b>x</b>"))
        assertEquals("Couldn't be checked", resultStatusWords("error"))
        assertEquals("Unknown", resultStatusWords("weird"))
    }

    @Test fun aToolBeyondTheSixtyDrawnOnesCanStillBeTyped() {
        val open = SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 0, JsonObject(emptyMap())))
        page(open, choices = TestChoices(loaded = true, tools = (1..70).map { "srv__tool$it" }))
        rule.onNodeWithTag("test-form-exp-add").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-kind-uses_tool").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-tool-59").performScrollTo().assertExists()
        rule.onNodeWithTag("test-form-exp-0-tool-60").assertDoesNotExist()
        rule.onNodeWithTag("test-form-exp-0-tools-more").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("test-form-exp-0-value").performScrollTo().performTextInput("srv__tool70")
        rule.onNodeWithTag("test-form-messages-0-text").performScrollTo().performTextInput("Hello")
        rule.waitForIdle()
        rule.onNodeWithTag("test-form-save").performScrollTo().assertIsEnabled()
    }

    @Test fun nothingIsTypedWhenEveryToolIsDrawn() {
        val open = SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 0, JsonObject(emptyMap())))
        page(open, choices = TestChoices(loaded = true, tools = (1..60).map { "srv__tool$it" }))
        rule.onNodeWithTag("test-form-exp-add").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-kind-uses_tool").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("test-form-exp-0-tool-59").performScrollTo().assertExists()
        rule.onNodeWithTag("test-form-exp-0-value").assertDoesNotExist()
        rule.onNodeWithTag("test-form-exp-0-tools-more").assertDoesNotExist()
    }
}
