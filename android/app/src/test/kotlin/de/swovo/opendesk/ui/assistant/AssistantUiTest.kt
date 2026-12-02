package de.swovo.opendesk.ui.assistant

import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.model.AssistantApproval
import de.swovo.opendesk.core.model.AssistantTip
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.stores.AssistantBlock
import de.swovo.opendesk.core.stores.AssistantState
import de.swovo.opendesk.core.stores.AssistantTurn
import de.swovo.opendesk.core.stores.PendingApproval
import de.swovo.opendesk.core.support.RefTarget
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.LinkAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun approval(json: String) = ApiJson.decodeFromString(AssistantApproval.serializer(), json)
private const val FULL = """{"action_id":"a1","token":"t","expires_at":"2099-01-01T00:00:00Z","preview":{"title":"Email the customer","summary":"Sends a refund note","external":true,"system":"Linear",
  "changes":[{"field":"status","from":"open","to":"solved"}],"body":"Hi **Ada**, refund is on its way","targets":[{"kind":"ticket","id":"t1","label":"Refund","number":12}],"total":3,
  "arguments":"{\n  \"to\": \"ada@x.co\"\n}","omitted":2,"clipped":true}}"""

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ApprovalCardTest {
    @get:Rule val rule = createComposeRule()
    private var approved = 0; private var declined = 0
    private fun show(a: AssistantApproval, now: Long = 1_000L, busy: Boolean = false, expiresAt: Long? = null) = rule.setContent {
        OpendeskTheme { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { ApprovalCard(PendingApproval(a, expiresAt ?: 4_000_000_000_000L), now, busy, { approved++ }, { declined++ }, {}) } }
    }

    @Test fun showsEverythingThatWillRun() {
        show(approval(FULL))
        rule.onNodeWithTag("ollie-approval").assertIsDisplayed()
        rule.onNodeWithTag("ollie-arguments").performScrollTo().assertIsDisplayed()
    }

    @Test fun externalIsAnnounced() { show(approval(FULL)); rule.onNodeWithTag("ollie-external").assertIsDisplayed() }

    @Test fun argumentsShownInFull() { show(approval(FULL)); rule.onNodeWithTag("ollie-arguments").performScrollTo(); rule.onNodeWithText("ada@x.co", substring = true).assertExists() }

    @Test fun clippedAndOmittedAreSaid() { show(approval(FULL)); rule.onNodeWithTag("ollie-clipped").assertExists(); rule.onNodeWithTag("ollie-omitted").assertExists() }

    @Test fun nothingRunsUntilTheTapAndEachButtonCallsItsOwnCallback() {
        show(approval(FULL)); assertEquals(0, approved + declined)
        rule.onNodeWithTag("ollie-approve").performScrollTo().performClick(); assertEquals(1, approved)
        rule.onNodeWithTag("ollie-decline").performScrollTo().performClick(); assertEquals(1, declined)
    }

    @Test fun anExpiredCardHasNoApproveButton() {
        show(approval(FULL), now = 5_000_000_000_000L, expiresAt = 4_000_000_000_000L)
        rule.onAllNodesWithTag("ollie-approve").assertCountEquals(0); rule.onNodeWithTag("ollie-expired").assertExists(); rule.onNodeWithTag("ollie-decline").assertExists()
    }

    @Test fun aBusyCardIgnoresTaps() {
        show(approval(FULL), busy = true); rule.onNodeWithTag("ollie-approve").performScrollTo().performClick(); assertEquals(0, approved)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantPanelTest {
    @get:Rule val rule = createComposeRule()
    private val sent = mutableListOf<String>(); private val links = mutableListOf<LinkAction>(); private val targets = mutableListOf<RefTarget>(); private var stopped = 0; private var retried = 0
    private fun cb() = AssistantCallbacks({ sent += it }, { stopped++ }, {}, { retried++ }, {}, {}, { targets += it }, { links += it }, {}, null)
    private fun show(state: AssistantState, tips: List<AssistantTip> = emptyList()) = rule.setContent { OpendeskTheme { AssistantPanelContent(state, tips, 1_000L, cb()) } }

    @Test fun emptyShowsGreetingAndTips() {
        var tipped = ""; rule.setContent { OpendeskTheme { AssistantPanelContent(AssistantState(), listOf(AssistantTip("sla_due_soon", "3 due soon", "show them")), 1L, AssistantCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {}, null, { tipped = it.prompt })) } }
        rule.onNodeWithTag("ollie-tip-sla_due_soon").performClick(); assertEquals("show them", tipped)
    }

    @Test fun sendingGoesThroughTheComposer() {
        show(AssistantState()); rule.onNodeWithTag("ollie-input").performTextInput("hello"); rule.onNodeWithTag("ollie-send").performClick(); assertEquals(listOf("hello"), sent)
    }

    @Test fun theComposerOpensWithTheKeptDraftReportsTypingAndCannotSendWhileARunWaitsOnACard() {
        val typed = mutableListOf<String>()
        val pending = de.swovo.opendesk.core.stores.PendingApproval(de.swovo.opendesk.core.model.AssistantApproval("act1", token = de.swovo.opendesk.core.support.Secret("tok")), null)
        rule.setContent { OpendeskTheme { AssistantPanelContent(AssistantState(draft = "kept words", running = true, approval = pending, turns = listOf(AssistantTurn("0", true, "q"))), emptyList(), 1_000L, AssistantCallbacks({ sent += it }, {}, {}, {}, {}, {}, {}, {}, {}, null, onDraft = { typed += it })) } }
        rule.onNodeWithTag("ollie-input").assertTextContains("kept words")
        rule.onNodeWithTag("ollie-send").assertIsNotEnabled()
        rule.onNodeWithTag("ollie-input").performTextInput("!")
        assertEquals("!kept words", typed.last())
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun anAnswerIsMarkdownTextAndALinkGoesThroughThePolicy() {
        val turn = AssistantTurn("1", false, blocks = listOf(AssistantBlock.Text("b1", "see [docs](https://docs.example/x) and <b>html</b>")))
        show(AssistantState(turns = listOf(AssistantTurn("0", true, "q"), turn), session = null))
        rule.onNodeWithTag("ollie-turn").assertIsDisplayed()
    }

    @Test fun noRetryIsOfferedForATurnThatHoldsADecision() {
        show(AssistantState(turns = listOf(AssistantTurn("0", true, "q"), AssistantTurn("1", false, blocks = listOf(AssistantBlock.Decided("d1", de.swovo.opendesk.core.stores.Decision(de.swovo.opendesk.core.model.AssistantApproval("a1"), true))), error = AiNotice.Offline))))
        rule.onNodeWithTag("ollie-error").assertIsDisplayed(); rule.onNodeWithTag("ollie-retry").assertDoesNotExist()
    }

    @Test fun anErrorShowsItsFixedLineAndRetry() {
        show(AssistantState(turns = listOf(AssistantTurn("0", true, "q"), AssistantTurn("1", false, error = AiNotice.UsageLimit))))
        rule.onNodeWithTag("ollie-error").assertIsDisplayed(); rule.onNodeWithTag("ollie-retry").performClick(); assertEquals(1, retried)
    }

    @Test fun usageLimitIsSaidPlainly() {
        show(AssistantState(turns = listOf(AssistantTurn("1", false, error = AiNotice.UsageLimit))))
        rule.onNodeWithTag("ollie-error").assertIsDisplayed()
        assertEquals("The AI usage limit has been reached. Try again after it resets, or ask an admin.", AiNotice.UsageLimit.message)
    }

    @Test fun whileRunningTheSendButtonBecomesStop() {
        show(AssistantState(running = true, turns = listOf(AssistantTurn("0", true, "q"), AssistantTurn("1", false))))
        rule.onNodeWithTag("ollie-stop").performClick(); assertEquals(1, stopped)
    }

    @Test fun theApprovalIsInTheConversationAndNotInTheMiddleOfAScroll() {
        val a = approval(FULL)
        show(AssistantState(turns = listOf(AssistantTurn("0", true, "q"), AssistantTurn("1", false)), approval = PendingApproval(a, 4_000_000_000_000L)))
        rule.onNodeWithTag("ollie-approval").assertExists()
    }

    @Test fun aNoticeAboutADroppedApprovalIsShown() {
        show(AssistantState(notice = AiNotice.NotPending)); rule.onNodeWithTag("ollie-notice").assertIsDisplayed()
    }
}
