package de.swovo.opendesk.demo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.app.InboxSection
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoTicketWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    private fun open(subject: String) {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { InboxSection(walk.container) } }
        walk.until(rule) { rule.onAllNodesWithText(subject).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(subject).performClick()
        walk.until(rule) { rule.onAllNodesWithTag("thread").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun aTicketOpensWithItsThreadAndNothingIsUnserved() {
        open("Can't log in on my phone")
        // A message body is drawn in the sandboxed email view (not in the semantics tree): the cards and the store's text are what is asserted.
        rule.onNodeWithTag("message-msg-2-1").assertIsDisplayed()
        rule.onNodeWithTag("message-msg-2-2").assertIsDisplayed()
        assertEquals("I sign in and the app just spins. It works on my laptop.", walk.container.ticket.value!!.state.value.messages.first { it.id == "msg-2-1" }.bodyText)
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }

    @Test fun aReplyIsSentOnceAppearsInTheThreadAndIsInTheTicketsPreview() {
        open("Can't log in on my phone")
        walk.until(rule) { rule.onAllNodesWithTag("composer-collapsed").fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithTag("composer-field").fetchSemanticsNodes().isNotEmpty() }
        if (rule.onAllNodesWithTag("composer-field").fetchSemanticsNodes().isEmpty()) rule.onNodeWithTag("composer-collapsed").performClick()
        rule.onNodeWithTag("composer-field").performTextInput("Please try version 2.4 and tell me what you see.")
        rule.onNodeWithTag("composer-send").performClick()
        walk.until(rule, what = "the send request") { walk.backend.hits.any { it.startsWith("POST tickets/tkt-2/messages") } }
        walk.until(rule, what = "the reply in the thread") { walk.container.ticket.value!!.state.value.messages.any { it.bodyText.startsWith("Please try version 2.4") && !it.isLocal } }
        walk.until(rule) { walk.backend.hits.count { it == "POST tickets/tkt-2/messages" } >= 1 }
        val sent = walk.container.ticket.value!!.state.value.messages.first { it.bodyText.startsWith("Please try version 2.4") }
        rule.onNodeWithTag("message-${sent.id}").assertIsDisplayed()
        assertEquals(emptyList<String>(), walk.unservedVisible())
        assertEquals("a reply goes out once", 1, walk.backend.hits.count { it == "POST tickets/tkt-2/messages" })
        val preview = walk.container.inbox.state.value.tickets.firstOrNull { it.id == "tkt-2" }?.lastMessagePreview
        walk.until(rule) { walk.container.inbox.state.value.tickets.firstOrNull { it.id == "tkt-2" }?.lastMessagePreview?.startsWith("Please try version 2.4") == true }
        assertTrue(preview != null)
    }

    @Test fun aNewTicketIsCreatedOnceWithTheServersDefaultsAndAppearsInTheList() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { InboxSection(walk.container) } }
        walk.until(rule, what = "the list") { rule.onAllNodesWithText("Can't log in on my phone").fetchSemanticsNodes().isNotEmpty() }
        val store = walk.container.newTicket
        walk.until(rule, what = "the mailboxes") { walk.container.lookups.state.value.mailboxes.isNotEmpty() }
        store.start(walk.container.session.api, DemoSeed.USER_ID, walk.container.lookups.state.value.mailboxes)
        store.useAddress("ana.ferreira@orchard.example")
        store.update { it.copy(subject = "Welcome to Cedar Works", body = "Hello Ana, here is your setup guide.", asReply = true) }
        val created = kotlinx.coroutines.runBlocking { store.create() }
        assertEquals("Welcome to Cedar Works", created?.subject)
        assertEquals("a ticket is created once", 1, walk.backend.hits.count { it == "POST tickets" })
        walk.until(rule, what = "the new ticket in the list") { walk.container.inbox.state.value.tickets.any { it.subject == "Welcome to Cedar Works" } }
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }
}
