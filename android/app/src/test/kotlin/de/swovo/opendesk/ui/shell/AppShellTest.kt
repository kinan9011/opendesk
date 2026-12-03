package de.swovo.opendesk.ui.shell

import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
    fun compactShowsTheFloatingBarWithTheIPhonesThreeTabs() {
        show(400f)
        only("nav-bar")
        for (s in listOf(Section.Inbox, Section.Notifications, Section.Settings)) rule.onNodeWithTag("nav-item-${s.name}").assertExists()
        for (s in listOf(Section.Mail, Section.Contacts, Section.Spaces, Section.KnowledgeBase, Section.Wiki, Section.Reports)) rule.onAllNodesWithTag("nav-item-${s.name}").assertCountEquals(0)
        rule.onNodeWithTag("nav-item-Inbox").assertIsSelected()
    }

    @Test
    fun mediumShowsTheRailWithEverySection() {
        show(700f)
        only("nav-rail")
        for (s in Section.entries) rule.onNodeWithTag("nav-item-${s.name}").assertExists()
    }

    @Test
    fun expandedShowsTheDrawerAtThePaneWidth() {
        show(1000f)
        only("nav-drawer")
        for (s in Section.entries) rule.onNodeWithTag("nav-item-${s.name}").assertExists()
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
    fun theTabBarCarriesACountAndNamesEachTabForAScreenReader() {
        val size = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(400f, 900f)
        rule.setContent { OpendeskTheme { AppShell(windowSizeClass = size, badges = mapOf(Section.Notifications to 120)) } }
        rule.onNodeWithText("99+").assertExists()
        rule.onNodeWithTag("nav-item-Settings").assertContentDescriptionEquals("Account")
        rule.onNodeWithTag("nav-item-Notifications").assertContentDescriptionContains("Notifications")
    }

    @Test
    fun theOtherAreasAreOneTapFromTheScopeSheetAndOpeningOneKeepsTheInboxTabLit() {
        val size = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(400f, 900f)
        rule.setContent {
            OpendeskTheme {
                AppShell(windowSizeClass = size, sectionContent = { s -> if (s == Section.Inbox) de.swovo.opendesk.ui.components.GlassHeaderBar("Inbox") else androidx.compose.material3.Text("section ${s.name}") })
            }
        }
        rule.onNodeWithTag("header-menu").performClick()
        for (s in listOf(Section.Mail, Section.Spaces, Section.Contacts, Section.KnowledgeBase, Section.Wiki, Section.Reports)) rule.onNodeWithTag("scope-${s.name}").assertExists()
        rule.onAllNodesWithTag("scope-Settings").assertCountEquals(0)
        rule.onAllNodesWithTag("scope-Notifications").assertCountEquals(0)
        rule.onNodeWithTag("scope-Wiki").performClick()
        rule.onNodeWithText("section Wiki").assertExists()
        rule.onNodeWithTag("nav-item-Inbox").assertIsSelected()
    }

    @Test
    fun aLongPressOnTheAccountTabRunsItsActionAndASimpleTapStillOpensTheTab() {
        val size = WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(400f, 900f)
        var held = 0
        rule.setContent { OpendeskTheme { AppShell(windowSizeClass = size, onTabLongPress = mapOf(Section.Settings to { held++ })) } }
        rule.onNodeWithTag("nav-item-Settings").performTouchInput { longClick() }
        rule.runOnIdle { org.junit.Assert.assertEquals(1, held) }
        rule.onNodeWithTag("nav-item-Inbox").assertIsSelected()
        rule.onNodeWithTag("nav-item-Settings").performClick()
        rule.onNodeWithTag("nav-item-Settings").assertIsSelected()
        rule.runOnIdle { org.junit.Assert.assertEquals(1, held) }
    }
}
