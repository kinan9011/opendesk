package de.swovo.opendesk.ui.assistant

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A table the model writes is drawn as a table (`MarkdownText.swift`), with its cells' own emphasis. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-xhdpi")
class MarkdownTableTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aTableShowsItsHeaderAndRows() {
        rule.setContent { OpendeskTheme { MarkdownText("Open tickets\n\n| Team | Open |\n| --- | --- |\n| Billing | 4 |\n| Sales | 9 |", onLink = {}) } }
        rule.onNodeWithTag("md-table").assertIsDisplayed()
        for (cell in listOf("Team", "Open", "Billing", "4", "Sales", "9")) rule.onNodeWithText(cell).assertIsDisplayed()
    }
}
