package de.swovo.opendesk.ui.demo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The demo's Account page: who is in the demo and the one way out. No sign out, no second account, no switch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoAccountPageTest {
    @get:Rule val rule = createComposeRule()
    private var exited = 0

    private fun show() { rule.setContent { OpendeskTheme { DemoFrame(true, { exited++ }) { DemoAccountPage("Sam Rivera", "sam@cedar.example") } } } }

    @Test fun itShowsThePersonAndOffersNoSignOutNoAddAndNoSwitch() {
        show()
        rule.onNodeWithText("Sam Rivera").assertIsDisplayed()
        rule.onNodeWithText("sam@cedar.example").assertIsDisplayed()
        for (word in listOf("Sign out", "Add account", "Switch", "Delete account", "Change password")) assertEquals(word, 0, rule.onAllNodesWithText(word, substring = true).fetchSemanticsNodes().size)
    }

    @Test fun exitAsksFirstThenLeavesOnce() {
        show()
        rule.onNodeWithTag("demo-account-exit").performClick()
        rule.onNodeWithText("Leave the demo?").assertIsDisplayed()
        assertEquals(0, exited)
        val buttons = rule.onAllNodesWithText("Exit demo")
        buttons[buttons.fetchSemanticsNodes().size - 1].performClick()
        assertEquals(1, exited)
    }
}
