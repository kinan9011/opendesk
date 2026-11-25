package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h1600dp-xhdpi")
class ThreadsContentTest {
    @get:Rule val rule = createComposeRule()

    @Test fun recipientsAreParsedAndValidated() {
        assertEquals(listOf("a@b.co", "c@d.org"), parseRecipients("a@b.co, c@d.org;  a@b.co"))
        assertNull(parseRecipients("")); assertNull(parseRecipients("a@b.co, nope")); assertNull(parseRecipients("a@b"))
        assertNull(parseRecipients((1..21).joinToString(",") { "u$it@x.com" })); assertEquals(20, parseRecipients((1..20).joinToString(",") { "u$it@x.com" })?.size)
        assertNull(parseRecipients("a@b.co>\r\nBcc: evil@x.com").takeIf { it?.size == 2 })
    }

    @Test fun aNewConversationNeedsRecipientsASubjectAndAMessage() {
        val made = mutableListOf<NewThread>()
        rule.setContent { OpendeskTheme { NewThreadContent({ made += it }, {}) } }
        rule.onNodeWithTag("thread-create").performClick()
        rule.onNodeWithTag("thread-invalid").assertExists(); assertEquals(0, made.size)
        rule.onNodeWithTag("thread-to").performTextInput("fin@acme.com")
        rule.onNodeWithTag("thread-subject").performTextInput("Refund question")
        rule.onNodeWithTag("thread-text").performTextInput("Can you check?")
        rule.onNodeWithTag("thread-history").performClick()
        rule.onNodeWithTag("thread-create").performClick()
        assertEquals(listOf(NewThread(listOf("fin@acme.com"), emptyList(), "Refund question", "Can you check?", includeHistory = false)), made)
    }

    @Test fun aBadCcBlocksTheSend() {
        val made = mutableListOf<NewThread>()
        rule.setContent { OpendeskTheme { NewThreadContent({ made += it }, {}) } }
        rule.onNodeWithTag("thread-to").performTextInput("fin@acme.com"); rule.onNodeWithTag("thread-cc").performTextInput("not-an-address")
        rule.onNodeWithTag("thread-subject").performTextInput("S"); rule.onNodeWithTag("thread-text").performTextInput("T")
        rule.onNodeWithTag("thread-create").performClick()
        assertEquals(0, made.size)
    }

    @Test fun aThreadIsRepliedToAndClosed() {
        val replies = mutableListOf<String>(); var toggled = 0
        val thread = SideThread("th1", "t1", "Ask finance", listOf("fin@acme.com"), status = ThreadStatus.Open)
        rule.setContent { OpendeskTheme { ThreadContent(thread, emptyList(), { replies += it }, { toggled++ }, {}) } }
        rule.onNodeWithTag("thread-reply").performTextInput("Thanks")
        rule.onNodeWithTag("thread-send").performClick(); rule.onNodeWithTag("thread-toggle").performClick()
        assertEquals(listOf("Thanks"), replies); assertEquals(1, toggled)
    }

    @Test fun aClosedThreadHasNoReplyField() {
        val thread = SideThread("th1", "t1", "Ask", status = ThreadStatus.Closed)
        rule.setContent { OpendeskTheme { ThreadContent(thread, emptyList(), {}, {}, {}) } }
        rule.onNodeWithTag("thread-toggle").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithTagCount("thread-reply"))
    }

    @Test fun anEditedNoteIsSavedFromItsText() {
        val saved = mutableListOf<String>()
        rule.setContent { OpendeskTheme { EditNoteContent("old", { saved += it }, {}) } }
        rule.onNodeWithTag("note-field").performTextReplacement("old new")
        rule.onNodeWithTag("note-save").performClick()
        assertEquals(listOf("old new"), saved)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size
}
