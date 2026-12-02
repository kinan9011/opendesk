package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import de.swovo.opendesk.core.realtime.LiveReply
import de.swovo.opendesk.core.realtime.PresenceState
import de.swovo.opendesk.core.realtime.PresenceViewer
import de.swovo.opendesk.core.realtime.TypingAgent
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveStripTest {
    @get:Rule val rule = createComposeRule()

    @Test fun nothingWhenNobodyIsAround() {
        rule.setContent { OpendeskTheme { LiveStrip(emptyList(), emptyList(), false, null) } }
        rule.onAllNodesWithTag("live-strip").assertCountEquals(0)
    }

    @Test fun showsViewersTypingAndTheLiveReply() {
        rule.setContent {
            OpendeskTheme {
                LiveStrip(
                    listOf(PresenceViewer("u2", "Bo", null, PresenceState.Replying), PresenceViewer("u3", "Cy", null, PresenceState.Idle)),
                    listOf(TypingAgent("u2", "Bo", 0)), true, LiveReply("r1", "t1", bot = "Ollie", text = "Let me check [1] your order"),
                )
            }
        }
        rule.onNodeWithTag("live-strip").assertIsDisplayed()
        rule.onNodeWithText("The customer is typing…").assertIsDisplayed()
        rule.onNodeWithText("Bo typing…").assertIsDisplayed()
        rule.onNodeWithText("Bo is replying").assertIsDisplayed()
        rule.onNodeWithText("Let me check  your order").assertIsDisplayed()
    }

    @Test fun anOllieReplyThatHasNoTextYetSaysItIsWriting() {
        rule.setContent { OpendeskTheme { LiveStrip(emptyList(), emptyList(), false, LiveReply("r1", "t1", bot = "Ollie")) } }
        rule.onNodeWithText("Ollie is writing…").assertIsDisplayed()
    }
}
