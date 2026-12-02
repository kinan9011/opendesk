package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.PersonalPage
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class SettingsHostTest {
    @get:Rule val rule = createComposeRule()
    private fun info(width: Float) = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, 900f), Posture())
    private val ctx = SettingsContext(Role.Admin, ticketsOn = true, aiOn = true, collabOn = true)

    @Test fun theMenuListsOnlyBuiltPagesWithAccountFirst() {
        val entries = menuEntries(ctx)
        val pages = entries.filterIsInstance<MenuEntry.Page>()
        assertEquals(PersonalPage.Account.path, pages.first().id)
        assertEquals("a heading comes first", MenuEntry.Heading("Your settings"), entries.first())
        assertTrue(pages.all { p -> PersonalPage.entries.any { it.path == p.id && it.built } || de.swovo.opendesk.core.settings.SettingsPage.byId(p.id)?.built == true })
    }

    @Test fun aPhoneShowsTheMenuThenThePageAndBackReturns() {
        var selected by mutableStateOf<String?>(null)
        rule.setContent {
            OpendeskTheme {
                SettingsHost(ctx, selected, { selected = it }, adaptiveInfo = info(400f)) { id, _, close -> Text("page-$id", Modifier.testTag("page").clickable { close() }) }
            }
        }
        rule.onNodeWithTag("settings-menu").assertIsDisplayed()
        rule.onNodeWithTag("settings-menu-me-account").performClick()
        rule.onNodeWithTag("page").assertIsDisplayed()
        assertEquals("me/account", selected)
        rule.onNodeWithTag("settings-menu").assertDoesNotExist()
        rule.onNodeWithTag("page").performClick() // the page's own close
        rule.waitForIdle()
        rule.onNodeWithTag("settings-menu").assertIsDisplayed()
    }

    @Test fun aTabletShowsTheMenuBesideThePage() {
        var selected by mutableStateOf<String?>(null)
        rule.setContent {
            OpendeskTheme { SettingsHost(ctx, selected, { selected = it }, adaptiveInfo = info(1000f)) { id, _, _ -> Text("page-$id", Modifier.testTag("page")) } }
        }
        rule.onNodeWithTag("settings-menu").assertIsDisplayed()
        rule.onNodeWithTag("page").assertIsDisplayed()
    }

    @Test fun aSelectionTheRoleNoLongerAllowsIsNotShown() {
        var role by mutableStateOf(Role.Viewer)
        var selected by mutableStateOf<String?>("ws/api-keys")
        rule.setContent { OpendeskTheme { SettingsHost(SettingsContext(role), selected, { selected = it }, adaptiveInfo = info(400f)) { id, _, _ -> Text("page-$id", Modifier.testTag("page")) } } }
        // A viewer is not offered the API keys: the stale selection is not shown, the menu is.
        rule.onNodeWithTag("settings-menu").assertIsDisplayed()
    }

    @Test fun theSelectedPageIdSurvivesARestore() {
        val tester = StateRestorationTester(rule)
        tester.setContent {
            OpendeskTheme {
                var selected by rememberSaveable { mutableStateOf<String?>(null) }
                SettingsHost(ctx, selected, { selected = it }, adaptiveInfo = info(400f)) { id, _, _ -> Text("page-$id", Modifier.testTag("page-$id")) }
            }
        }
        rule.onNodeWithTag("settings-menu-me-account").performClick()
        rule.onNodeWithTag("page-me/account").assertIsDisplayed()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithTag("page-me/account").assertIsDisplayed()
    }
}
