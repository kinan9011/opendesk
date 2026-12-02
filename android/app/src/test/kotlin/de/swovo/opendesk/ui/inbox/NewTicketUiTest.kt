package de.swovo.opendesk.ui.inbox

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.ContactSummary
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.NewTicketState
import de.swovo.opendesk.core.stores.Recipient
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h2400dp-xhdpi")
class NewTicketUiTest {
    @get:Rule val rule = createComposeRule()
    private var state = NewTicketState(mailboxes = listOf(ReplyAddress("m1", email = "help@acme.com"), ReplyAddress("m2", email = "sales@acme.com")), mailboxId = "m1")
    private val changes = mutableListOf<NewTicketState>(); private val recips = mutableListOf<Recipient?>(); private var created = 0; private var dismissed = 0

    private fun show(s: NewTicketState = state, lookups: WorkspaceLookups = WorkspaceLookups()) = rule.setContent {
        OpendeskTheme {
            NewTicketContent(s, lookups, "me", NewTicketCallbacks(
                onChange = { changes += it(s) }, onRecipient = { recips += it }, onUseAddress = { it.contains('@') }, onCreate = { created++ },
            ), { dismissed++ })
        }
    }

    @Test fun anEmptyFormSaysWhatIsMissingInsteadOfCreating() {
        show()
        rule.onNodeWithTag("new-create").performScrollTo().performClick()
        rule.onNodeWithTag("new-problem").assertExists(); assertEquals(0, created)
    }

    @Test fun aCompleteFormCreates() {
        show(state.copy(recipient = Recipient.Address("bo@x.com"), subject = "S", body = "B"))
        rule.onNodeWithTag("new-create").performScrollTo().performClick()
        assertEquals(1, created)
    }

    @Test fun contactSuggestionsAreChosenByATap() {
        show(state.copy(contacts = listOf(ContactSummary("c1", "bo@x.com", "Bo"))))
        rule.onNodeWithTag("new-contact-c1").performScrollTo().performClick()
        assertTrue(recips.single() is Recipient.Known)
    }

    @Test fun aTypedAddressCanBeUsed() {
        show()
        rule.onNodeWithTag("new-to").performTextInput("bo@x.com")
        rule.onNodeWithTag("new-use-address").assertExists()
    }

    @Test fun kindFromPriorityAndAssignmentChange() {
        show()
        rule.onNodeWithTag("new-kind-note").performScrollTo().performClick(); assertEquals(false, changes.last().asReply)
        rule.onNodeWithTag("new-from-m2").performScrollTo().performClick(); assertEquals("m2", changes.last().mailboxId)
        rule.onNodeWithTag("new-priority-Urgent").performScrollTo().performClick(); assertEquals(Priority.Urgent, changes.last().priority)
        rule.onNodeWithTag("new-assign-me").performScrollTo().performClick(); assertEquals("me", changes.last().assigneeId)
    }

    @Test fun cancelAsksBeforeDiscardingWhatWasWritten() {
        show(state.copy(body = "unsent"))
        rule.onNodeWithTag("new-cancel").performScrollTo().performClick()
        rule.onNodeWithTag("confirm").assertIsDisplayed(); assertEquals(0, dismissed)
        rule.onNodeWithTag("confirm-ok").performClick(); assertEquals(1, dismissed)
    }

    @Test fun cancelOfAnEmptyFormClosesAtOnce() {
        show(); rule.onNodeWithTag("new-cancel").performScrollTo().performClick(); assertEquals(1, dismissed)
        assertEquals(0, rule.onAllNodesWithTag("confirm").fetchSemanticsNodes().size); assertEquals(0, created)
        assertEquals(Desk::class, Desk::class)
    }
}
