package de.swovo.opendesk.ui.demo

import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoFrameTest {
    @get:Rule val rule = createComposeRule()
    private var exited = 0

    private fun show(active: Boolean) {
        rule.setContent { OpendeskTheme { DemoFrame(active, onExit = { exited++ }) { Text("the-app") } } }
    }

    @Test fun outsideTheDemoNothingIsDrawnAndTheContentIsAsItWas() {
        show(false)
        rule.onNodeWithText("the-app").assertIsDisplayed()
        rule.onAllNodesWithTag("demo-marker").assertCountEquals(0)
        rule.onAllNodesWithTag("demo-exit").assertCountEquals(0)
    }

    @Test fun inTheDemoTheMarkerIsAboveTheContentAndSaysNothingIsSent() {
        show(true)
        rule.onNodeWithTag("demo-marker").assertIsDisplayed()
        rule.onNodeWithText("Demo: sample data, nothing is sent").assertIsDisplayed()
        rule.onNodeWithText("the-app").assertIsDisplayed()
        assertTrue(rule.onNodeWithTag("demo-marker").getUnclippedBoundsInRoot().bottom <= rule.onNodeWithText("the-app").getUnclippedBoundsInRoot().top + 1.dp)
    }

    @Test fun theMarkerIsAHeadingAndExitIsAButtonOfFullSize() {
        show(true)
        rule.onNodeWithText("Demo: sample data, nothing is sent").assert(SemanticsMatcher("is a heading") { it.config.getOrNull(SemanticsProperties.Heading) != null })
        val exit = rule.onNodeWithTag("demo-exit")
        exit.assert(SemanticsMatcher("is a button") { it.config.getOrNull(SemanticsProperties.Role) == Role.Button })
        assertTrue(exit.getUnclippedBoundsInRoot().let { it.bottom - it.top } >= 48.dp)
    }

    @Test fun exitAsksFirstAndDismissingLeavesTheDemoRunning() {
        show(true)
        rule.onNodeWithTag("demo-exit").performClick()
        rule.onNodeWithText("Leave the demo?").assertIsDisplayed()
        rule.onNodeWithText("Everything you changed in the demo is removed.").assertIsDisplayed()
        assertEquals(0, exited)
    }

    @Test fun confirmingExitsOnceEvenWithADoubleTap() {
        show(true)
        rule.onNodeWithTag("demo-exit").performClick()
        // The dialog's confirm button carries the label "Exit demo" too; the one inside the dialog is the last.
        val buttons = rule.onAllNodesWithText("Exit demo")
        buttons[buttons.fetchSemanticsNodes().size - 1].performClick()
        assertEquals(1, exited)
    }

    @Test fun theSectionsTheDemoHasNotFinishedAreHiddenAndNothingElseIs() {
        assertEquals(Section.entries.filter { !it.phoneOnly }.toSet(), DemoSections.hidden + DemoSections.complete)
        assertTrue(DemoSections.hidden.intersect(DemoSections.complete).isEmpty())
        assertFalse(Section.Inbox in DemoSections.hidden)
        assertEquals(setOf(Section.Spaces, Section.Mail), DemoSections.hidden)
    }
}
