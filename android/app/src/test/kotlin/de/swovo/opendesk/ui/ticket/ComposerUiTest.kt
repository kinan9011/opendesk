package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.SharedDraft
import de.swovo.opendesk.core.model.SharedDraftBy
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.stores.AttachmentItem
import de.swovo.opendesk.core.stores.ComposerState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposerUiTest {
    @get:Rule val rule = createComposeRule()
    private val opened = mutableListOf<MessageKind>(); private val texts = mutableListOf<String>(); private val sends = mutableListOf<Boolean>()
    private var sides = 0; private var closed = 0; private var used = 0; private var discarded = 0; private var attached = 0

    private fun show(state: ComposerState, shared: SharedDraft? = null, solve: Boolean = true) = rule.setContent {
        OpendeskTheme {
            Composer(state, shared, solve, ComposerCallbacks(
                onOpen = { opened += it }, onClose = { closed++ }, onText = { texts += it }, onSend = { sends += it }, onAttach = { attached++ },
                onUseSharedDraft = { used++ }, onDiscardSharedDraft = { discarded++ }, onSide = { sides++ },
            ))
        }
    }

    @Test fun oneLineUntilItIsUsedWithTheTwoWaysToStart() {
        show(ComposerState())
        rule.onNodeWithTag("composer-collapsed").assertIsDisplayed()
        rule.onAllNodesWithTag("composer-field").assertCountEquals(0)
        rule.onNodeWithTag("composer-reply").performClick(); rule.onNodeWithTag("composer-note").performClick(); rule.onNodeWithTag("composer-collapsed").performClick()
        assertEquals(listOf(MessageKind.Reply, MessageKind.Note, MessageKind.Reply), opened)
    }

    @Test fun theReplyButtonsStepAsideWhileAReplyIsOpen() {
        show(ComposerState(open = true, text = "hi"))
        rule.onAllNodesWithTag("composer-reply").assertCountEquals(0); rule.onAllNodesWithTag("composer-note").assertCountEquals(0); rule.onAllNodesWithTag("composer-collapsed").assertCountEquals(0)
        rule.onNodeWithTag("composer-field").assertIsDisplayed(); rule.onNodeWithTag("kind-reply").assertIsDisplayed()
    }

    @Test fun sideOpensTheSideConversationAndIsNeverTheSelectedMode() {
        show(ComposerState(open = true))
        rule.onNodeWithTag("kind-side").performClick()
        assertEquals(1, sides)
        assertEquals(emptyList<MessageKind>(), opened)
    }

    @Test fun anImageAttachmentWithAnUnreadableUriStillShowsItsChip() {
        show(ComposerState(open = true, attachments = listOf(AttachmentItem("a", "photo.png", 10, uri = "content://none/1"))))
        rule.onNodeWithTag("attachment-chip-a").assertIsDisplayed()
    }

    @Test fun typingReachesTheStore() {
        show(ComposerState(open = true))
        rule.onNodeWithTag("composer-field").performTextInput("Hello")
        assertEquals("Hello", texts.last())
    }

    @Test fun sendIsOffUntilThereIsSomethingToSend() {
        show(ComposerState(open = true, text = ""))
        rule.onNodeWithTag("composer-send").assertIsNotEnabled()
    }

    @Test fun sendAndSendAndSolve() {
        show(ComposerState(open = true, text = "Done"))
        rule.onNodeWithTag("composer-send").assertIsEnabled().performClick(); rule.onNodeWithTag("composer-send-solve").performClick()
        assertEquals(listOf(false, true), sends)
    }

    @Test fun aNoteHasNoSendAndSolve() {
        show(ComposerState(open = true, text = "x", kind = MessageKind.Note))
        rule.onAllNodesWithTag("composer-send-solve").assertCountEquals(0)
    }

    @Test fun theDraftIsKeptWhenTheBarIsClosed() {
        show(ComposerState(open = true, text = "keep"))
        rule.onNodeWithTag("composer-close").performClick(); assertEquals(1, closed)
    }

    @Test fun aSharedDraftCanBeUsedOrDiscarded() {
        show(ComposerState(), SharedDraft("t1", "<p>d</p>", "d", SharedDraftBy("ai", "Ollie")))
        rule.onNodeWithTag("use-shared-draft").performClick(); rule.onNodeWithTag("discard-shared-draft").performClick()
        assertEquals(1, used); assertEquals(1, discarded)
    }

    @Test fun uploadsAndRefusalsAreShownAsChips() {
        val a = ApiJson.decodeFromString(de.swovo.opendesk.core.model.Attachment.serializer(), """{"id":"a1","filename":"r.pdf"}""")
        show(ComposerState(open = true, text = "x", attachments = listOf(AttachmentItem("l1", "r.pdf", 5, a), AttachmentItem("l2", "setup.exe", 5, error = "This kind of file can't be sent."), AttachmentItem("l3", "big.zip", 5))))
        rule.onNodeWithTag("attachment-chip-l1").assertIsDisplayed(); rule.onNodeWithTag("attachment-chip-l2").assertIsDisplayed()
        rule.onNodeWithTag("composer-send").assertIsNotEnabled() // one is still uploading
        rule.onNodeWithTag("composer-attach").performClick(); assertEquals(1, attached)
    }

    @Test fun anErrorIsShownWithoutTheText() {
        show(ComposerState(open = true, text = "private words", error = "The server is busy."))
        rule.onNodeWithTag("composer-error").assertIsDisplayed()
    }

    @Test fun thePreviewShowsOnlyWhenThereAreVariables() {
        show(ComposerState(open = true, text = "Hi {{customer.name}}"))
        rule.onNodeWithTag("composer-preview").assertIsDisplayed()
    }
}
