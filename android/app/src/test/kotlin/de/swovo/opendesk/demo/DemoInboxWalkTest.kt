package de.swovo.opendesk.demo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.app.InboxSection
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoInboxWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    private fun show() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { InboxSection(walk.container) } }
    }

    @Test fun theInboxListsTheDemosTicketsWithNoUnservedRouteAndNoError() {
        show()
        walk.until(rule) { rule.onAllNodesWithText("Can't log in on my phone").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Can't log in on my phone").assertIsDisplayed()
        assertEquals(emptyList<String>(), walk.unservedVisible())
        assertEquals(0, rule.onAllNodesWithText("Try again").fetchSemanticsNodes().size)
    }
}
