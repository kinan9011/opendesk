package de.swovo.opendesk.ui.inbox

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.InboxState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Escape in a text field only leaves the field (the web only blurs it); a phone's open ticket stays open. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class EscapeWhileTypingTest {
    @get:Rule val rule = createComposeRule()

    @Test fun escapeInTheComposerFieldOnlyClearsTheFocus() {
        val t1 = Desk.parse(Desk.ticketJson("t1"))
        val info = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(400f, 900f), Posture())
        rule.setContent {
            OpendeskTheme {
                InboxHost(InboxState(tickets = listOf(t1), loadedOnce = true), TicketCounts(), WorkspaceLookups(), InboxCallbacks(), InboxPickers({}, {}, {}), adaptiveInfo = info, selectedTicket = "t1",
                    detail = { id, _, _, _ -> OutlinedTextField("", {}, modifier = Modifier.trackTyping().testTag("field-$id")) })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("field-t1").requestFocus()
        rule.onNodeWithTag("field-t1").assertIsFocused()
        rule.onRoot().performKeyInput { keyDown(Key.Escape); keyUp(Key.Escape) }
        rule.waitForIdle()
        rule.onNodeWithTag("field-t1").assertIsDisplayed().assertIsNotFocused()
        // A second Escape, with nothing focused, then closes the ticket on a phone.
        rule.onRoot().performKeyInput { keyDown(Key.Escape); keyUp(Key.Escape) }
        rule.waitForIdle()
        rule.onNodeWithTag("inbox-list").assertIsDisplayed()
    }
}
