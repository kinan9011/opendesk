package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import de.swovo.opendesk.core.model.SavedReplyItem
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.model.WorkspaceSettings
import de.swovo.opendesk.core.stores.settings.WorkspaceForm
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class LibraryAndGeneralPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()

    private val replyActions = SavedReplyActions(
        save = { d, e -> log += "save:${e?.id}:${d.title}:${d.cleanShortcut}"; null }, delete = { log += "delete:$it"; null }, keepText = { t, x -> log += "keep:$t:$x" }, savedText = { null },
    )
    private val reply = SavedReplyItem("r1", "Hello", "hi", "<p>Hi there</p>")

    @Test fun aViewerReadsTheRepliesAndSeesNoControls() {
        rule.setContent { OpendeskTheme { SavedRepliesPage(listOf(reply), emptyList(), canWrite = false, loaded = true, error = null, actions = replyActions) } }
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("reply-new").assertDoesNotExist()
        rule.onNodeWithTag("reply-edit-r1").assertDoesNotExist()
        rule.onNodeWithTag("reply-delete-r1").assertDoesNotExist()
        rule.onNodeWithTag("reply-r1").assertIsDisplayed()
    }

    @Test fun aReplyFormIsSeededFromTheCurrentRecordAndSavesOnlyWhenValid() {
        var current by mutableStateOf(reply)
        rule.setContent { OpendeskTheme { SavedRepliesPage(listOf(current), emptyList(), true, true, null, replyActions) } }
        rule.onNodeWithTag("reply-edit-r1").performClick()
        rule.onNodeWithTag("reply-title").assertTextContains("Hello")
        current = reply.copy(title = "Hello again")
        rule.waitForIdle()
        rule.onNodeWithTag("reply-title").assertTextContains("Hello again")
        rule.onNodeWithTag("reply-shortcut").performTextReplacement("a b")
        rule.onNodeWithTag("reply-save").assertIsNotEnabled()
        rule.onNodeWithTag("reply-shortcut").performTextReplacement("/Hi_2")
        rule.onNodeWithTag("reply-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("save:r1:Hello again:hi_2"), log)
    }

    @Test fun typingInTheBodyKeepsItUnderItsRecord() {
        rule.setContent { OpendeskTheme { SavedRepliesPage(emptyList(), emptyList(), true, true, null, replyActions) } }
        rule.onNodeWithTag("reply-new").performClick()
        rule.onNodeWithTag("reply-body").performTextInput("Draft")
        rule.waitForIdle()
        assertTrue(log.any { it == "keep:null:Draft" })
    }

    private val viewActions = ViewActions(
        save = { v, e -> log += "save:${v.id}:${e.name}:${e.audience}"; null }, copy = { log += "copy:${it.id}"; null }, delete = { log += "delete:${it.id}"; null },
        move = { i, up -> log += "move:$i:$up"; null }, editFilters = { log += "web" },
    )
    private val mine = SavedView("v1", "Mine", position = 0)
    private val shared = SavedView("v2", "Shared", shared = true, position = 1)

    @Test fun viewControlsFollowWhatTheRoleMayEdit() {
        rule.setContent { OpendeskTheme { ViewsPage(listOf(mine, shared), emptyList(), { it.id == "v1" }, false, true, null, viewActions) } }
        rule.onNodeWithTag("view-edit-v1").assertIsDisplayed()
        rule.onNodeWithTag("view-edit-v2").assertDoesNotExist()
        rule.onNodeWithTag("view-delete-v2").assertDoesNotExist()
        rule.onNodeWithTag("view-copy-v2").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.onNodeWithTag("view-down-v1").assertIsDisplayed()
        rule.onNodeWithTag("view-up-v1").assertDoesNotExist()
        rule.onNodeWithTag("views-web").performClick()
        rule.waitForIdle()
        assertEquals(listOf("copy:v2", "web"), log)
    }

    @Test fun anAgentIsNotOfferedToShareAView() {
        rule.setContent { OpendeskTheme { ViewsPage(listOf(mine), listOf("t1" to "Support"), { true }, false, true, null, viewActions) } }
        rule.onNodeWithTag("view-edit-v1").performClick()
        rule.onNodeWithTag("view-aud-personal").assertIsDisplayed()
        rule.onNodeWithTag("view-aud-team").assertDoesNotExist()
        rule.onNodeWithTag("view-aud-everyone").assertDoesNotExist()
    }

    @Test fun shortcutsListEditAndResetOnlyWhatChanged() {
        val rows = listOf(ShortcutRow("go.mail", "Go to: mail", "g a", "g a", false), ShortcutRow("ticket.solve", "Ticket: solve", "e", "shift+e", true))
        rule.setContent { OpendeskTheme { ShortcutsPage(rows, true, null, { i, k -> log += "set:$i:$k"; null }, { log += "reset:$it"; null }, { log += "all"; null }) } }
        rule.onNodeWithTag("shortcuts-reset-all").assertIsDisplayed()
        rule.onNodeWithTag("shortcut-reset-go.mail").assertDoesNotExist()
        rule.onNodeWithTag("shortcut-reset-ticket.solve").performClick()
        rule.onNodeWithTag("shortcut-change-go.mail").performClick()
        rule.onNodeWithTag("shortcut-keys").performTextReplacement("g x")
        rule.onNodeWithTag("shortcut-save").performClick()
        rule.waitForIdle()
        assertEquals(listOf("reset:ticket.solve", "set:go.mail:g x"), log)
    }

    private val ws = Workspace("w1", "Acme", settings = WorkspaceSettings(timezone = "Europe/Berlin", brandColor = "#112233"), mailAvailable = true)
    private val generalActions = GeneralActions(save = { log += "save:${it.name}"; null }, chooseLogo = { log += "logo" }, transfer = { log += "transfer:$it"; null }, delete = { log += "delete:$it"; null })

    @Test fun aReaderSeesValuesAndNoControls() {
        rule.setContent { OpendeskTheme { GeneralPage(ws, canWrite = false, isOwner = false, otherMembers = emptyList(), error = null, actions = generalActions) } }
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("general-name").assertDoesNotExist()
        rule.onNodeWithTag("general-save").assertDoesNotExist()
        rule.onNodeWithTag("owner-delete").assertDoesNotExist()
        rule.onNodeWithTag("general-name-ro").assertIsDisplayed()
    }

    @Test fun anAdminSavesOnlyAfterAChangeAndSeesNoOwnerZone() {
        rule.setContent { OpendeskTheme { GeneralPage(ws, canWrite = true, isOwner = false, otherMembers = listOf("u2" to "Bea"), error = null, actions = generalActions) } }
        rule.onNodeWithTag("general-save").assertDoesNotExist() // the save bar floats up only while there are changes
        rule.onNodeWithTag("owner-transfer").assertDoesNotExist()
        rule.onNodeWithTag("owner-delete").assertDoesNotExist()
        rule.onNodeWithTag("general-name").performTextReplacement("Acme 2")
        rule.onNodeWithTag("general-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("save:Acme 2"), log)
    }

    @Test fun aBadColourOrTheLastProductOffBlocksTheSaveAndSaysWhy() {
        rule.setContent { OpendeskTheme { GeneralPage(ws.copy(mailAvailable = false), true, false, emptyList(), null, generalActions) } }
        rule.onNodeWithTag("general-color").performTextReplacement("red")
        rule.onNodeWithTag("general-save").assertIsNotEnabled()
        rule.onNodeWithTag("general-color").performTextReplacement("#112233")
        rule.onNodeWithTag("general-tickets").performClick()
        rule.onNodeWithTag("general-pages").performClick()
        rule.onNodeWithTag("general-save").assertIsNotEnabled() // mail is not available, so nothing is left on
    }

    @Test fun theOwnerSeesTransferAndDelete() {
        rule.setContent { OpendeskTheme { GeneralPage(ws, true, true, listOf("u2" to "Bea"), null, generalActions) } }
        rule.onNodeWithTag("owner-transfer").assertIsDisplayed()
        rule.onNodeWithTag("owner-delete").assertIsDisplayed()
    }

    @Test fun theFormFollowsTheStoreWhenAnotherNameArrives() {
        var current by mutableStateOf(ws)
        rule.setContent { OpendeskTheme { GeneralPage(current, true, false, emptyList(), null, generalActions) } }
        rule.onNodeWithTag("general-name").assertTextContains("Acme")
        current = ws.copy(name = "Renamed")
        rule.waitForIdle()
        rule.onNodeWithTag("general-name").assertTextContains("Renamed")
        assertTrue(WorkspaceForm.of(current).name == "Renamed")
    }

    @Test fun anEventKeepsTouchedFieldsAndReseedsTheRest() {
        var current by mutableStateOf(ws)
        rule.setContent { OpendeskTheme { GeneralPage(current, true, false, emptyList(), null, generalActions) } }
        rule.onNodeWithTag("general-name").performTextReplacement("My unsaved name")
        // Any workspace event brings a new record: someone changed the colour. The name the person typed stays, the colour follows the record.
        current = ws.copy(settings = ws.settings!!.copy(brandColor = "#445566"))
        rule.waitForIdle()
        rule.onNodeWithTag("general-name").assertTextContains("My unsaved name")
        rule.onNodeWithTag("general-color").assertTextContains("#445566")
        rule.onNodeWithTag("general-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("save:My unsaved name"), log)
    }

    @Test fun aLogoThatWasRefusedIsShownOnThePage() {
        rule.setContent { OpendeskTheme { GeneralPage(ws, true, false, emptyList(), null, generalActions, uploadProblem = "That image is too large. Pick a smaller one.") } }
        rule.onNodeWithTag("error").assertTextContains("That image is too large", substring = true)
    }
}
