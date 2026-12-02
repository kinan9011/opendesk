package de.swovo.opendesk.ui.components

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CommandPaletteTest {
    @get:Rule val rule = createComposeRule()
    private val picked = mutableListOf<String>()
    private var dismissed = 0
    private val queries = mutableListOf<String>()

    private fun show(results: List<PaletteItem> = emptyList()) = rule.setContent {
        OpendeskTheme {
            CommandPaletteContent(
                listOf(PaletteItem("go-inbox", "Go to inbox", "g i"), PaletteItem("new", "New ticket", "c")), results,
                { queries += it }, { picked += it.id }, { dismissed++ },
            )
        }
    }

    @Test fun typingFiltersTheCommands() {
        show()
        rule.onNodeWithTag("palette-go-inbox").assertIsDisplayed(); rule.onNodeWithTag("palette-new").assertIsDisplayed()
        rule.onNodeWithTag("palette-input").performTextInput("new")
        rule.onAllNodesWithTag("palette-go-inbox").assertCountEquals(0)
        assertEquals("new", queries.last())
    }

    @Test fun aTapRunsTheCommand() {
        show(); rule.onNodeWithTag("palette-new").performClick()
        assertEquals(listOf("new"), picked)
    }

    @Test fun enterRunsTheFirstMatchAndEscapeCloses() {
        show()
        rule.onNodeWithTag("palette-input").performTextInput("inbox")
        rule.onNodeWithTag("palette-input").performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
        assertEquals(listOf("go-inbox"), picked)
        rule.onNodeWithTag("palette-input").performKeyInput { keyDown(Key.Escape); keyUp(Key.Escape) }
        assertEquals(1, dismissed)
    }

    @Test fun ticketResultsFollowTheCommands() {
        show(listOf(PaletteItem("ticket:t9", "Refund please", "#9")))
        rule.onNodeWithTag("palette-ticket:t9").assertIsDisplayed()
    }
}
