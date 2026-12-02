package de.swovo.opendesk.ui.inbox

import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.InboxState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The hardware keyboard drives the list and the ticket with the web's keys (the key mapping itself is in ShortcutsTest). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h900dp-xhdpi")
class InboxKeyboardTest {
    @get:Rule val rule = createComposeRule()

    private val tickets = listOf("t1", "t2", "t3").map { Desk.parse(Desk.ticketJson(it, subject = "Subject $it")) }
    private val actions = mutableListOf<Pair<ShortcutAction, String?>>()
    private val searched = mutableListOf<String>()

    private fun show(width: Float = 1280f) {
        val info = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, 900f), Posture())
        rule.setContent {
            OpendeskTheme {
                InboxHost(
                    InboxState(tickets = tickets, loadedOnce = true), TicketCounts(), WorkspaceLookups(), InboxCallbacks(onSearch = { searched += it }), InboxPickers({}, {}, {}),
                    adaptiveInfo = info, navigation = InboxNavigation(onTicketAction = { a, id -> actions += a to id; true }),
                    detail = { id, _, _, _ -> Text("detail-$id", Modifier.testTag("detail-$id")) },
                )
            }
        }
        rule.waitForIdle()
    }

    private fun press(vararg keys: Long) = rule.onRoot().performKeyInput { for (k in keys) { keyDown(Key(k)); keyUp(Key(k)) } }


    @Test fun jMovesTheCursorAndEnterOpensTheTicketUnderIt() {
        show()
        press(Key.J.keyCode, Key.J.keyCode, Key.Enter.keyCode)
        rule.onNodeWithTag("detail-t2").assertIsDisplayed()
    }

    @Test fun kMovesBack() {
        show()
        press(Key.J.keyCode, Key.J.keyCode, Key.K.keyCode, Key.O.keyCode)
        rule.onNodeWithTag("detail-t1").assertIsDisplayed()
    }

    @Test fun xStartsASelection() {
        show()
        press(Key.J.keyCode, Key.X.keyCode)
        rule.onNodeWithTag("ticket-check-t1").assertIsDisplayed()
    }

    @Test fun ticketKeysGoToTheTicketsActions() {
        show()
        press(Key.J.keyCode, Key.Enter.keyCode)
        rule.onNodeWithTag("detail-t1").assertIsDisplayed()
        press(Key.E.keyCode)
        assertEquals(listOf(ShortcutAction.Solve to "t1"), actions)
    }

    @Test fun whileTheSearchFieldHasTheFocusKeysAreTyping() {
        show()
        rule.onNodeWithTag("inbox-search-open").performClick()
        rule.onNodeWithTag("inbox-search").requestFocus()
        rule.onNodeWithTag("inbox-search").performTextInput("e")
        press(Key.J.keyCode, Key.E.keyCode)
        assertEquals(emptyList<Pair<ShortcutAction, String?>>(), actions)
    }

    @Test fun slashFocusesTheSearchField() {
        show()
        press(Key.Slash.keyCode)
        rule.onNodeWithTag("inbox-search").performTextInput("refund")
        assertEquals("refund", searched.last())
    }

    @Test fun anActionAfterTappingAnotherTicketIsForThatTicket() {
        // j j, open, Back (Escape), then a tap on another ticket: the key must act on the ticket now open, not the old cursor row.
        show(width = 400f)
        press(Key.J.keyCode, Key.J.keyCode, Key.Enter.keyCode)
        rule.onNodeWithTag("detail-t2").assertIsDisplayed()
        press(Key.Escape.keyCode)
        rule.onNodeWithTag("ticket-row-t3").performClick()
        rule.onNodeWithTag("detail-t3").assertIsDisplayed()
        press(Key.E.keyCode)
        press(Key.S.keyCode)
        assertEquals(listOf(ShortcutAction.Solve to "t3", ShortcutAction.Status to "t3"), actions)
    }

    @Test fun anActionFromTheListAfterATapGoesToTheTappedRow() {
        show()
        press(Key.J.keyCode, Key.J.keyCode) // the cursor is on t2
        rule.onNodeWithTag("ticket-row-t3").performClick() // opens t3 and the cursor follows
        press(Key.E.keyCode)
        assertEquals(listOf(ShortcutAction.Solve to "t3"), actions)
    }
}
