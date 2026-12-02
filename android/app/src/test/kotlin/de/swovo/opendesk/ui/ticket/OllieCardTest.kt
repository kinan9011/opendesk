package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.model.AISummary
import de.swovo.opendesk.core.model.SuggestedReply
import de.swovo.opendesk.core.stores.TicketAiState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OllieCardTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private fun cb() = OllieCardCallbacks({ calls += "sum" }, { calls += "draft" }, { calls += "rw" }, { calls += "tr" }, { calls += "tri" }, { calls += "ask" }, { calls += "use" }, { calls += "send" }, { calls += "dismiss" }, { calls += "accept" }, { calls += "dis" }, { calls += "clear" }, null)
    private fun show(state: TicketAiState = TicketAiState(), canWrite: Boolean = true) = rule.setContent { OpendeskTheme { OllieCard(state, emptyList(), canWrite, cb()) } }

    @Test fun theActionsAreOfferedToAnAgent() { show(); for (t in listOf("summarize", "draft", "rewrite", "translate", "triage", "ask")) rule.onNodeWithTag("ollie-$t").assertIsDisplayed() }

    @Test fun aViewerGetsOnlySummaryAndAsk() {
        show(canWrite = false); rule.onNodeWithTag("ollie-summarize").assertIsDisplayed(); rule.onNodeWithTag("ollie-ask").assertIsDisplayed()
        for (t in listOf("draft", "rewrite", "translate", "triage")) rule.onAllNodesWithTag("ollie-$t").assertCountEquals(0)
    }

    @Test fun busyIgnoresTapsAndSaysOllieIsWorking() {
        show(TicketAiState(busy = "draft")); rule.onNodeWithTag("ollie-busy").assertIsDisplayed(); rule.onNodeWithTag("ollie-draft").performClick(); assertEquals(emptyList<String>(), calls)
    }

    @Test fun aSuggestedReplyIsUsedOrSentOnlyByATap() {
        show(TicketAiState(suggestedReply = SuggestedReply("r1", bodyHtml = "<p>Hi <script>x</script></p>")))
        assertEquals(emptyList<String>(), calls); rule.onNodeWithTag("ollie-suggestion-use").performClick(); rule.onNodeWithTag("ollie-suggestion-send").performClick()
        assertEquals(listOf("use", "send"), calls)
    }

    @Test fun summaryAndAnswerAreText() {
        show(TicketAiState(summary = AISummary(text = "<b>x</b>", keyPoints = listOf("a")), answer = "plain")); rule.onNodeWithTag("ollie-summary").assertIsDisplayed(); rule.onNodeWithTag("ollie-answer").assertIsDisplayed()
    }

    @Test fun aFixedNoticeIsShown() { show(TicketAiState(notice = de.swovo.opendesk.core.ai.AiNotice.UsageLimit)); rule.onNodeWithTag("ollie-ticket-notice").assertIsDisplayed() }
}
