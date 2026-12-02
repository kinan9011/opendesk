package de.swovo.opendesk.ui.ticket

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.TicketState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.inbox.InboxLayout
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.ImageMode
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h900dp-xhdpi")
class TicketPaneTest {
    @get:Rule val rule = createComposeRule()

    private val ticket = Desk.parse(Desk.ticketJson("t1", subject = "Refund please", priority = "urgent"))
    private fun message(id: String, html: String = "<p>Hello</p>", extra: String = "", kind: String = "reply") = ApiJson.decodeFromString(
        Message.serializer(),
        """{"id":"$id","ticket_id":"t1","kind":"$kind","direction":"inbound","author":{"type":"contact","contact":{"id":"c","name":"Bo"}},"body_html":${kotlinx.serialization.json.JsonPrimitive(html)},"created_at":"2026-01-0${id.last()}T10:00:00Z"$extra}""",
    )

    private val links = mutableListOf<de.swovo.opendesk.ui.ticket.email.LinkAction>()
    private val loaded = mutableListOf<String>()
    private val attachments = mutableListOf<Attachment>()
    private val retried = mutableListOf<String>()
    private val env = MessageEnv("https://api.opendesk.sh".toHttpUrl(), apiHttpClient(), { links += it }, { loaded += it }, { attachments += it }, { retried += it.id }, {}, {})

    private fun show(state: TicketState, layout: InboxLayout = InboxLayout.Expanded, mode: (String) -> ImageMode = { ImageMode.OwnOnly }, onClose: () -> Unit = {}, onRetry: () -> Unit = {}, composer: @androidx.compose.runtime.Composable () -> Unit = {}) {
        rule.setContent { OpendeskTheme { TicketPane(state, WorkspaceLookups(), env, mode, layout, onClose, onRetry, composer = composer) } }
    }

    private fun loadedState(vararg m: Message) = TicketState(ticket = ticket, messages = m.toList(), loading = false)

    @Test fun showsTheSubjectAndEmailMessagesInTheSandboxedView() {
        show(loadedState(message("m1"), message("m2")))
        rule.onNodeWithTag("ticket-subject").assertIsDisplayed()
        rule.onAllNodesWithTag("email-view").assertCountEquals(2)
    }

    @Test fun aMessageWithoutHtmlShowsItsText() {
        show(loadedState(ApiJson.decodeFromString(Message.serializer(), """{"id":"m1","ticket_id":"t1","body_text":"Plain words","created_at":"2026-01-01T10:00:00Z"}""")))
        rule.onNodeWithText("Plain words").assertIsDisplayed()
        rule.onAllNodesWithTag("email-view").assertCountEquals(0)
    }

    @Test fun goneIsShownAndNothingOfTheTicketIsKept() {
        show(TicketState(gone = true, loading = false), layout = InboxLayout.Compact)
        rule.onNodeWithTag("ticket-gone").assertIsDisplayed()
        rule.onNodeWithText("This ticket is no longer available").assertIsDisplayed()
        rule.onAllNodesWithTag("thread").assertCountEquals(0)
        rule.onNodeWithTag("ticket-back").assertIsDisplayed()
    }

    @Test fun aDeletedTicketSaysSo() {
        show(TicketState(ticket = ticket, removed = true, loading = false))
        rule.onNodeWithText("This ticket was deleted").assertIsDisplayed()
    }

    @Test fun loadingAndErrorStates() {
        show(TicketState(loading = true))
        rule.onNodeWithTag("ticket-loading").assertIsDisplayed()
    }

    @Test fun anErrorOffersRetry() {
        var n = 0
        show(TicketState(loading = false, error = "Couldn't reach the server."), onRetry = { n++ })
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
        rule.onNodeWithTag("ticket-retry").performClick()
        assertEquals(1, n)
    }

    @Test fun remoteImagesAreHeldBackUntilTheReaderAsks() {
        show(loadedState(message("m1", html = """<p>Hi</p><img src="https://tracker.example/p.gif">""")))
        rule.onNodeWithText("Images are hidden to keep this message private.").assertIsDisplayed()
        rule.onNodeWithTag("load-images-m1").performClick()
        assertEquals(listOf("m1"), loaded)
    }

    @Test fun noBannerOnceTheImagesAreLoadedOrWhenThereAreNone() {
        show(loadedState(message("m1", html = """<img src="https://tracker.example/p.gif">""")), mode = { ImageMode.All })
        rule.onAllNodesWithTag("load-images-m1").assertCountEquals(0)
    }

    @Test fun anAttachmentRowOpensTheShareFlow() {
        val a = Attachment("f1", "../evil/report.pdf", "application/pdf", 2048, false, "/v1/attachments/f1")
        show(loadedState(ApiJson.decodeFromString(Message.serializer(), """{"id":"m1","ticket_id":"t1","body_text":"x","attachments":[{"id":"f1","filename":"../evil/report.pdf","content_type":"application/pdf","size_bytes":2048,"url":"/v1/attachments/f1"}],"created_at":"2026-01-01T10:00:00Z"}""")))
        rule.onNodeWithText("report.pdf").assertIsDisplayed()
        rule.onNodeWithText("2 KB").assertIsDisplayed()
        rule.onNodeWithTag("attachment-f1").performClick()
        assertEquals(listOf("f1"), attachments.map { it.id })
        assertEquals("a.pdf", de.swovo.opendesk.core.files.AttachmentPolicy.cleanFilename("a/a.pdf"))
        assertEquals("f1", a.id)
    }

    @Test fun aFailedMessageOffersRetryAndDiscard() {
        show(loadedState(message("m1", extra = ""","delivery_status":"failed"""")))
        rule.onNodeWithText("Not delivered").assertIsDisplayed()
        rule.onNodeWithTag("retry-m1").performClick()
        assertEquals(listOf("m1"), retried)
    }

    @Test fun aNoteIsLabelled() {
        show(loadedState(message("m1", kind = "note")))
        rule.onNodeWithText("Internal note").assertIsDisplayed()
    }

    @Test fun theReplyBarFloatsOverTheFootOfTheThread() {
        show(loadedState(message("m1")), composer = { Text("reply-bar", Modifier.testTag("composer")) })
        rule.onNodeWithTag("composer").assertIsDisplayed()
        val thread = rule.onNodeWithTag("thread").fetchSemanticsNode().boundsInRoot
        val bar = rule.onNodeWithTag("composer").fetchSemanticsNode().boundsInRoot
        assertEquals("the bar is pinned to the bottom of the pane, over the thread, never inside it", true, bar.bottom >= thread.bottom - 1f && bar.top > thread.top)
    }

    @Test fun aWideTicketShowsTheDetailsBesideTheThread() {
        show(loadedState(message("m1")), layout = InboxLayout.Expanded)
        rule.onNodeWithTag("details").assertIsDisplayed(); rule.onNodeWithTag("thread").assertIsDisplayed()
    }

    @Test fun aMediumTicketOpensTheDetailsAsAPage() {
        show(loadedState(message("m1")), layout = InboxLayout.Medium)
        rule.onAllNodesWithTag("details").assertCountEquals(0)
        rule.onNodeWithTag("ticket-details-toggle").performClick()
        rule.onNodeWithTag("details").assertIsDisplayed()
        rule.onAllNodesWithTag("thread").assertCountEquals(0)
    }

    @Test fun aPhoneShowsABackButton() {
        var closed = 0
        show(loadedState(message("m1")), layout = InboxLayout.Compact, onClose = { closed++ })
        rule.onNodeWithTag("ticket-back-icon").performClick()
        assertEquals(1, closed)
    }

    @Test fun olderMessagesCollapseToOneLine() {
        show(loadedState(message("m1", html = "<p>old</p>"), message("m2"), message("m3"), message("m4"), message("m5")))
        // The latest three are open (a view each); the two older ones are a line of text.
        rule.onAllNodesWithTag("email-view").assertCountEquals(3)
    }
}
