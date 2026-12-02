package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import androidx.window.core.layout.WindowSizeClass
import androidx.window.core.layout.computeWindowSizeClass
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.core.settings.SettingsPalette
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class SettingsKeyboardTest {
    @get:Rule val rule = createComposeRule()
    private val ctx = SettingsContext(Role.Admin, ticketsOn = true, aiOn = true, collabOn = true)
    private fun info(width: Float) = WindowAdaptiveInfo(WindowSizeClass.BREAKPOINTS_V1.computeWindowSizeClass(width, 900f), Posture())
    private var selected by mutableStateOf<String?>(null)
    private fun press(vararg codes: Long) = rule.onRoot().performKeyInput { for (c in codes) { keyDown(Key(c)); keyUp(Key(c)) } }

    /** A page with a record that can be opened, as the members and teams pages have. */
    private fun show(width: Float = 400f) = rule.setContent {
        OpendeskTheme {
            val escape = remember { SettingsEscape() }
            SettingsKeyScope(escape, { }) {
                SettingsHost(ctx, selected, { selected = it }, adaptiveInfo = info(width), escape = escape) { id, _, _ ->
                    var open by remember(id) { mutableStateOf<String?>(null) }
                    EscapeCloses(open != null) { open = null }
                    androidx.compose.foundation.layout.Column {
                        Text("open-a", Modifier.testTag("open-a").clickable { open = "a" })
                        Text("open-b", Modifier.testTag("open-b").clickable { open = "b" })
                        Text("close", Modifier.testTag("close-record").clickable { open = null })
                        if (open != null) {
                            Text("record-$open", Modifier.testTag("record"))
                            OutlinedTextField("", {}, modifier = Modifier.trackTyping().testTag("field"))
                        }
                    }
                }
            }
        }
    }

    @Test fun escapeClosesTheRecordThenThePage() {
        selected = "ws/members"
        show(); rule.waitForIdle()
        rule.onNodeWithTag("open-a").performClick()
        rule.onNodeWithTag("record").assertIsDisplayed()
        press(Key.Escape.keyCode); rule.waitForIdle()
        rule.onNodeWithTag("record").assertDoesNotExist()
        rule.onNodeWithTag("open-a").assertIsDisplayed() // the page is still there
        press(Key.Escape.keyCode); rule.waitForIdle()
        assertNull("the second Escape closed the page", selected)
        rule.onNodeWithTag("settings-menu").assertIsDisplayed()
    }

    @Test fun escapeInAFieldOnlyClearsFocus() {
        selected = "ws/members"
        show(); rule.waitForIdle()
        rule.onNodeWithTag("open-a").performClick()
        rule.onNodeWithTag("field").requestFocus(); rule.onNodeWithTag("field").assertIsFocused()
        press(Key.Escape.keyCode); rule.waitForIdle()
        rule.onNodeWithTag("field").assertIsNotFocused()
        rule.onNodeWithTag("record").assertIsDisplayed()
        assertEquals("nothing was closed", "ws/members", selected)
    }

    @Test fun theKeyTargetsTheOpenRecordNotAStaleOne() {
        selected = "ws/members"
        show(); rule.waitForIdle()
        rule.onNodeWithTag("open-a").performClick()
        rule.onNodeWithTag("close-record").performClick() // closed by the page itself: its Escape handler must be gone
        rule.onNodeWithTag("open-b").performClick()
        rule.onNodeWithTag("record").assertIsDisplayed()
        press(Key.Escape.keyCode); rule.waitForIdle()
        rule.onNodeWithTag("record").assertDoesNotExist()
        assertEquals("b was closed by one Escape and the page stayed", "ws/members", selected)
    }

    @Test fun onAWideWindowEscapeClosesTheRecordAndNeverEmptiesThePane() {
        selected = "ws/members"
        show(width = 1000f); rule.waitForIdle()
        rule.onNodeWithTag("open-a").performClick()
        press(Key.Escape.keyCode); rule.waitForIdle()
        rule.onNodeWithTag("record").assertDoesNotExist()
        press(Key.Escape.keyCode); rule.waitForIdle()
        assertEquals("the page stays beside the menu", "ws/members", selected)
    }
}

class SettingsPaletteTest {
    private val admin = SettingsContext(Role.Admin, ticketsOn = true, aiOn = true, collabOn = true)

    @Test fun paletteListsOnlyVisibleBuiltPages() {
        val ids = SettingsPalette.entries(admin).map { it.first.removePrefix("settings:") }
        assertTrue("me/profile" in ids && "ws/members" in ids && "ws/api-keys" in ids)
        assertTrue("an unbuilt page has no entry", ids.none { de.swovo.opendesk.core.settings.SettingsPage.byId(it)?.built == false })
        val viewer = SettingsPalette.entries(SettingsContext(Role.Viewer, ticketsOn = true)).map { it.first.removePrefix("settings:") }
        assertTrue("a viewer is not offered an admin page", "ws/api-keys" !in viewer && "ws/webhooks" !in viewer)
        assertTrue(SettingsPalette.entries(admin).all { it.second.startsWith("Settings: ") })
    }

    @Test fun aPickOpensOnlyAPageThePersonMayOpen() {
        assertEquals("ws/members", SettingsPalette.pageFor("settings:ws/members", admin))
        assertEquals("me/security", SettingsPalette.pageFor("settings:me/security", admin))
        assertNull("not a settings entry", SettingsPalette.pageFor("article:x", admin))
        assertNull("hostile", SettingsPalette.pageFor("settings:ws/../me/x", admin))
        assertNull("a page this role does not see", SettingsPalette.pageFor("settings:ws/api-keys", SettingsContext(Role.Viewer, ticketsOn = true)))
        // W6b built the last four pages the catalog had unbuilt (the Overview, agent-to-agent, mail accounts and categories), so no real page is left to name here: a page the catalog does not list is never opened (the same guard), and `SettingsCatalogTest.everyListedPageIsBuilt` keeps a flag from listing an unbuilt one.
        assertNull("a page the catalog does not list", SettingsPalette.pageFor("settings:ws/not-built-page", SettingsContext(Role.Admin, ticketsOn = true, aiOn = true, collabOn = true)))
        assertEquals("a built page needing Collab is opened with Collab", "ws/mail-accounts", SettingsPalette.pageFor("settings:ws/mail-accounts", SettingsContext(Role.Admin, ticketsOn = true, aiOn = true, collabOn = true)))
        assertNull("and not without it", SettingsPalette.pageFor("settings:ws/mail-accounts", SettingsContext(Role.Admin, ticketsOn = true, aiOn = true, collabOn = false)))
    }
}
