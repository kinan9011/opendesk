package de.swovo.opendesk.ui.inbox

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatBannerTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()

    @Test fun theBannerSaysWhoWaitsAndOffersAWayIn() {
        val t = Desk.parse(Desk.ticketJson("c1", channel = "chat").replace("\"tags\"", """"contact":{"id":"c","name":"Bo"},"last_message_preview":"Hello?","tags""""))
        rule.setContent { OpendeskTheme { ChatAlertBanner(t, quiet = false, onOpen = { log += "open" }, onQuiet = { log += "quiet" }, onClose = { log += "close" }) } }
        rule.onNodeWithText("Bo is waiting").assertIsDisplayed(); rule.onNodeWithText("Hello?").assertIsDisplayed()
        rule.onNodeWithTag("chat-banner-reply").performClick(); rule.onNodeWithTag("chat-banner-quiet").performClick(); rule.onNodeWithTag("chat-banner-close").performClick()
        assertEquals(listOf("open", "quiet", "close"), log)
    }
}
