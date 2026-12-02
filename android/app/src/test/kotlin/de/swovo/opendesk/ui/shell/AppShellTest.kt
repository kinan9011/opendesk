package de.swovo.opendesk.ui.shell

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shell shows exactly the navigation its window size class names. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h900dp-xhdpi")
class AppShellTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(widthDp: Float, heightDp: Float = 900f, dark: Boolean = false) {
        val size = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(widthDp, heightDp)
        rule.setContent { OpendeskTheme(dark = dark) { AppShell(windowSizeClass = size) } }
    }

    private fun only(tag: String) {
        for (other in listOf("nav-bar", "nav-rail", "nav-drawer")) {
            rule.onAllNodesWithTag(other).assertCountEquals(if (other == tag) 1 else 0)
        }
    }

    @Test
    fun compactShowsTheBottomBarWithTheDailyTabs() {
        show(400f)
        only("nav-bar")
        for (s in listOf(Section.Inbox, Section.Notifications, Section.Mail, Section.Contacts, Section.More)) rule.onNodeWithTag("nav-item-${s.name}").assertExists()
        for (s in listOf(Section.Spaces, Section.KnowledgeBase, Section.Wiki, Section.Reports, Section.Settings)) rule.onAllNodesWithTag("nav-item-${s.name}").assertCountEquals(0)
    }

    @Test
    fun mediumShowsTheRailWithEverySection() {
        show(700f)
        only("nav-rail")
        for (s in Section.entries.filter { !it.phoneOnly }) rule.onNodeWithTag("nav-item-${s.name}").assertExists()
        rule.onAllNodesWithTag("nav-item-More").assertCountEquals(0)
    }

    @Test
    fun expandedShowsTheDrawerAtThePaneWidth() {
        show(1000f)
        only("nav-drawer")
        for (s in Section.entries.filter { !it.phoneOnly }) rule.onNodeWithTag("nav-item-${s.name}").assertExists()
        rule.onNodeWithTag("nav-drawer").assertWidthIsEqualTo(240.dp) // --pane-nav: 15rem
    }

    @Test
    fun selectionMovesWithTheTapAndTheDarkThemeRenders() {
        show(1000f, dark = true)
        rule.onNodeWithTag("nav-item-Inbox").assertIsSelected()
        rule.onNodeWithTag("nav-item-Wiki").performClick()
        rule.onNodeWithTag("nav-item-Wiki").assertIsSelected()
    }

    @Test
    fun moreOnAPhoneListsTheOtherSectionsAndOpeningOneKeepsMoreLit() {
        show(400f)
        rule.onNodeWithTag("nav-item-More").performClick()
        rule.onNodeWithTag("more-screen").assertExists()
        for (s in listOf(Section.Spaces, Section.KnowledgeBase, Section.Wiki, Section.Reports, Section.Settings)) rule.onNodeWithTag("more-${s.name}").assertExists()
        rule.onNodeWithTag("more-Wiki").performClick()
        rule.onAllNodesWithTag("more-screen").assertCountEquals(0)
        rule.onNodeWithTag("nav-item-More").assertIsSelected()
    }
}
