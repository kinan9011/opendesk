package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.ui.theme.OpendeskTheme
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplyPreviewTest {
    @get:Rule val rule = createComposeRule()
    private var done = 0
    private val env = MessageEnv("https://api.opendesk.sh".toHttpUrl(), apiHttpClient(), {}, {}, {}, {}, {}, {})

    private fun show(p: ReplyPreviewData) = rule.setContent { OpendeskTheme { ReplyPreviewContent(p, env) { done++ } } }

    @Test fun theHeaderNamesFromToCcBccAndTheSubject() {
        show(ReplyPreviewData(ReplyingAs("Ada at Acme", "sales@acme.com"), "bo@x.com", listOf("c@x.com"), listOf("b@x.com"), "Re: Order"))
        rule.onNodeWithTag("preview-from").assertIsDisplayed().assertTextContains("Ada at Acme <sales@acme.com>", substring = true)
        rule.onNodeWithTag("preview-to").assertTextContains("bo@x.com", substring = true)
        rule.onNodeWithTag("preview-cc").assertTextContains("c@x.com", substring = true)
        rule.onNodeWithTag("preview-bcc").assertTextContains("b@x.com", substring = true)
        rule.onNodeWithTag("preview-subject").assertTextContains("Re: Order", substring = true)
    }

    @Test fun whereAnswersGoIsShownWhenTheProviderCannotSendAsTheAlias() {
        show(ReplyPreviewData(ReplyingAs("Ada", "help@acme.com", replyTo = "sales@acme.com"), "bo@x.com"))
        rule.onNodeWithTag("preview-replies-to").assertIsDisplayed()
    }

    @Test fun emptyCopiesAndNoSubjectAreLeftOut() {
        show(ReplyPreviewData(null, "bo@x.com"))
        rule.onAllNodesWithTag("preview-cc").assertCountEquals(0); rule.onAllNodesWithTag("preview-bcc").assertCountEquals(0)
        rule.onAllNodesWithTag("preview-subject").assertCountEquals(0); rule.onAllNodesWithTag("preview-from").assertCountEquals(0)
    }

    @Test fun whatIsWrongWithTheVariablesIsShownAndDoneCloses() {
        show(ReplyPreviewData(null, "bo@x.com", problems = listOf("customer.nam")))
        rule.onNodeWithTag("preview-problems").assertIsDisplayed().assertTextContains("customer.nam", substring = true)
        rule.onNodeWithTag("preview-done").performClick(); assertEquals(1, done)
    }
}
