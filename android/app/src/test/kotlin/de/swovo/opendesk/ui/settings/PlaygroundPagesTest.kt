package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.stores.settings.agent.BotChoices
import de.swovo.opendesk.core.stores.settings.agent.PlayAction
import de.swovo.opendesk.core.stores.settings.agent.PlayMessage
import de.swovo.opendesk.core.stores.settings.agent.PlaySource
import de.swovo.opendesk.core.stores.settings.agent.PlayState
import de.swovo.opendesk.core.stores.settings.agent.PlayTool
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class PlaygroundPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private var answer: String? = null
    private val actions = PlayActions({ t -> log += "send:$t"; answer }, { log += "cancel" }, { log += "new" }, { log += "bot:$it" }, { n, e, v, u -> log += "visitor:$n:$e:$v:$u" })
    private val bots = BotChoices(loaded = true, items = listOf("b1" to "Ollie", "b2" to "Support"))
    private fun page(state: PlayState = PlayState(), b: BotChoices = bots, canWrite: Boolean = true) = rule.setContent { OpendeskTheme { PlaygroundPage(state, b, canWrite, actions, "s1") } }

    @Test fun aViewerOrAgentGetsANoteAndNoInput() {
        page(canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("play-input", "play-send", "play-visitor-toggle", "play-bot-default")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun everythingTheAgentSaysIsPlainText() {
        page(PlayState(messages = listOf(PlayMessage("visitor", "Hi <b>there</b>"), PlayMessage("agent", "I <script>alert(1)</script> can\nhelp **now**", tools = listOf(PlayTool("linear<b>__search", "done", "Found <i>it</i>"))))))
        rule.onNodeWithText("You: Hi <b>there</b>").assertIsDisplayed()
        rule.onNodeWithText("Agent: I <script>alert(1)</script> can\nhelp **now**").assertIsDisplayed()
        rule.onNodeWithText("linear<b>__search: done · Found <i>it</i>").assertExists()
    }

    @Test fun anAnswerWithNoTextSaysSo() {
        page(PlayState(messages = listOf(PlayMessage("visitor", "x"), PlayMessage("agent", ""))))
        rule.onNodeWithText("Agent: The agent gave no answer.").assertIsDisplayed()
    }

    @Test fun theCostIsTheServersFigureAndNothingIsShownWhenItSentNone() {
        assertEquals("Cost: US$0.03", usdLine(0.03))
        assertEquals("Cost: US$0.0312", usdLine(0.0312))
        assertEquals("Cost: US$0.00", usdLine(0.0))
        assertNull(usdLine(null))
        page(PlayState(messages = listOf(PlayMessage("visitor", "x"), PlayMessage("agent", "ok", usd = 0.03), PlayMessage("visitor", "y"), PlayMessage("agent", "ok"))))
        rule.onNodeWithTag("play-cost-1").assertIsDisplayed()
        rule.onNodeWithTag("play-cost-3").assertDoesNotExist()
    }

    @Test fun sourcesAreTitlesAndKindsNeverLinks() {
        page(PlayState(messages = listOf(PlayMessage("visitor", "x"), PlayMessage("agent", "ok", sources = listOf(PlaySource("article", "Refund policy"), PlaySource("page", "Pricing"))))))
        rule.onNodeWithTag("play-sources-1").assertIsDisplayed().assertHasNoClickAction()
        rule.onNodeWithText("Used: Refund policy (article); Pricing (page)").assertExists()
    }

    @Test fun anActionIsShownAsNotRun() {
        page(PlayState(messages = listOf(PlayMessage("visitor", "x"), PlayMessage("agent", "ok", action = PlayAction("t", "Create issue", "A new issue"), handoff = true))))
        rule.onNodeWithText("It asked to: Create issue (A new issue). Nothing was run here.").assertIsDisplayed()
        rule.onNodeWithTag("play-handoff-1").assertIsDisplayed()
    }

    @Test fun anUnfinishedAnswerIsMarked() {
        page(PlayState(messages = listOf(PlayMessage("visitor", "x"), PlayMessage("agent", "Half an ans", unfinished = true))))
        rule.onNodeWithTag("play-unfinished-1").assertIsDisplayed()
    }

    @Test fun sendIsOfferedOnlyWithATextAndNotWhileStreamingWhereStopIsOffered() {
        page(PlayState(streaming = true, partial = "So far <b>x</b>", liveTools = listOf(PlayTool("t", "running", ""))))
        rule.onNodeWithTag("play-send").assertIsNotEnabled()
        rule.onNodeWithTag("play-partial").assertIsDisplayed()
        rule.onNodeWithText("So far <b>x</b>").assertExists()
        rule.onNodeWithTag("play-stop").performClick()
        assertEquals(listOf("cancel"), log)
    }

    @Test fun sendIsNotEnabledWhileStreamingEvenWithATypedText() {
        var state by androidx.compose.runtime.mutableStateOf(PlayState())
        rule.setContent { OpendeskTheme { PlaygroundPage(state, bots, true, actions, "s1") } }
        rule.onNodeWithTag("play-input").performScrollTo().performTextInput("typed while idle")
        rule.onNodeWithTag("play-send").performScrollTo().assertIsEnabled()
        state = PlayState(streaming = true, partial = "x")
        rule.waitForIdle()
        rule.onNodeWithTag("play-send").performScrollTo().assertIsNotEnabled()
    }

    @Test fun noStopWhenNothingStreams() {
        page()
        rule.onNodeWithTag("play-stop").assertDoesNotExist()
        rule.onNodeWithTag("play-send").assertIsNotEnabled()
    }

    @Test fun aSentMessageIsClearedAndAFailedOneStaysWithItsLine() {
        page()
        rule.onNodeWithTag("play-input").performScrollTo().performTextInput("Hello")
        rule.onNodeWithTag("play-send").performScrollTo().assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("send:Hello"), log)
        rule.onNodeWithText("Hello").assertDoesNotExist()
    }

    @Test fun aFailedSendKeepsTheTextAndSaysWhy() {
        answer = "Too many tries. Wait a minute and try again."
        page()
        rule.onNodeWithTag("play-input").performScrollTo().performTextInput("Hello")
        rule.onNodeWithTag("play-send").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithText("Too many tries. Wait a minute and try again.").assertIsDisplayed()
        rule.onNodeWithText("Hello").assertExists()
    }

    @Test fun theBotIsChosenFromTheListAndAFailedBotsReadSaysSo() {
        page()
        rule.onNodeWithTag("play-bot-b2").performScrollTo().performClick()
        rule.onNodeWithTag("play-bot-default").performClick()
        assertEquals(listOf("bot:b2", "bot:null"), log)
    }

    @Test fun aFailedBotsReadSaysSoAndOffersNoChoice() {
        page(b = BotChoices(loaded = true, error = "boom"))
        rule.onNodeWithTag("play-bots-error").assertIsDisplayed()
        rule.onNodeWithTag("play-bot-b2").assertDoesNotExist()
    }

    @Test fun theVisitorIsTypedHereAndGivenToTheStore() {
        page()
        rule.onNodeWithTag("play-visitor-toggle").performScrollTo().performClick()
        rule.onNodeWithTag("play-visitor-name").performScrollTo().performTextInput("Ada")
        rule.waitForIdle()
        assertEquals("visitor:Ada::false:", log.last())
    }

    @Test fun newConversationIsOfferedOnlyWithMessages() {
        page(PlayState(messages = listOf(PlayMessage("visitor", "x"), PlayMessage("agent", "ok"))))
        rule.onNodeWithTag("play-new").performScrollTo().performClick()
        assertEquals(listOf("new"), log)
    }

    @Test fun leavingThePageCancelsAnyStream() {
        var shown by androidx.compose.runtime.mutableStateOf(true)
        rule.setContent { OpendeskTheme { if (shown) PlaygroundPage(PlayState(), bots, true, actions, "s1") } }
        rule.waitForIdle()
        shown = false
        rule.waitForIdle()
        assertEquals(listOf("cancel"), log)
    }
}
