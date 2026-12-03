package de.swovo.opendesk.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A row that swipes open on its buttons: the buttons are in its semantics, a swipe opens it and a tap on a button does its action. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class SwipeActionsRowTest {
    @get:Rule val rule = createComposeRule()
    private val ran = mutableListOf<String>()

    private fun show(enabled: Boolean = true) = rule.setContent {
        OpendeskTheme {
            SwipeActionsRow(
                listOf(
                    SwipeAction("Archive", SwipeIcon.Archive, SwipeTone.Archive, "swipe-archive") { ran += "archive" },
                    SwipeAction("Delete", SwipeIcon.Delete, SwipeTone.Delete, "swipe-delete") { ran += "delete" },
                ),
                enabled = enabled,
            ) { Text("Row", Modifier.fillMaxWidth().height(60.dp).testTag("swipe-content")) }
        }
    }

    @Test fun theButtonsAreInTheRowsSemanticsForAScreenReader() {
        show()
        rule.onNodeWithTag("swipe-delete").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(listOf("delete"), ran)
    }

    @Test fun aSwipeToTheLeftOpensItAndATapOnAButtonDoesItsAction() {
        show()
        rule.onNodeWithTag("swipe-content").performTouchInput { swipeLeft() }
        rule.waitForIdle()
        rule.onNodeWithTag("swipe-archive").performClick()
        assertEquals(listOf("archive"), ran)
    }

    @Test fun aRowThatIsNotEnabledHasNoButtons() {
        show(enabled = false)
        rule.onAllNodesWithTagCount("swipe-delete", 0)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String, count: Int) =
        onAllNodesWithTag(tag).assertCountEquals(count)
}
