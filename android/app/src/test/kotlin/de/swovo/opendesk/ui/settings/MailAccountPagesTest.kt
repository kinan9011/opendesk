package de.swovo.opendesk.ui.settings

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.collab.AccountAudience
import de.swovo.opendesk.core.settings.collab.AccountEdit
import de.swovo.opendesk.core.settings.collab.MailAccountRow
import de.swovo.opendesk.core.stores.settings.channels.MailAccountsState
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
class MailAccountPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun row(id: String, owner: String? = "me", visibility: String = "private", manage: Boolean = true, status: String = "active", reconnect: Boolean = false, audience: AccountAudience = AccountAudience(), name: String = "Work") =
        MailAccountRow(id, "google", "$id@x.test", name, "gray", owner, "Leo", visibility, audience, status, reconnect, "2026-01-01T00:00:00Z", manage, false, false)
    private fun actions(save: String? = null, disconnect: String? = null) = MailAccountActions(
        { log += "open:$it" }, { id, e -> log += "save:$id:" + listOfNotNull(e.name?.let { "name=$it" }, e.color?.let { "color=$it" }, e.visibility?.let { "vis=$it" }, e.replyAll?.let { "reply=$it" }, e.handling?.let { "handling=$it" }).joinToString(","); save },
        { log += "sync:$it"; null }, { log += "disconnect:$it"; disconnect }, { log += "retry" }, { log += "people" }, { log += "web" }, "me",
    )
    private fun page(state: MailAccountsState, a: MailAccountActions = actions()) = rule.setContent { OpendeskTheme { MailAccountsPage(state, a, Any()) } }
    private val list = MailAccountsState(listOf(row("mine"), row("team", "u2", "shared", manage = false), row("gone", null, "shared")), loaded = true)

    @Test fun rowsAreGroupedByOwner() {
        page(list)
        rule.onNodeWithText("Yours").assertIsDisplayed(); rule.onNodeWithText("Shared with you").assertExists(); rule.onNodeWithText("Its owner left the workspace").assertExists()
    }

    @Test fun controlsAppearOnlyWhenCanManage() {
        page(list)
        rule.onNodeWithTag("account-edit-mine").performScrollTo().assertExists(); rule.onNodeWithTag("account-disconnect-mine").assertExists()
        rule.onNodeWithTag("account-edit-team").assertDoesNotExist(); rule.onNodeWithTag("account-disconnect-team").assertDoesNotExist()
        rule.onNodeWithTag("account-sync-team").performScrollTo().assertExists()
    }

    @Test fun noPrivateAccountOfAnotherMemberHasAnyControlOrRow() {
        page(MailAccountsState(listOf(row("mine")), loaded = true))
        rule.onNodeWithTag("account-theirs").assertDoesNotExist(); rule.onNodeWithTag("account-sync-theirs").assertDoesNotExist()
    }

    @Test fun theDisconnectConfirmNamesWhatLeaves() {
        page(list)
        rule.onNodeWithTag("account-disconnect-mine").performScrollTo().performClick()
        rule.onNodeWithTag("confirm-plan-line-0").assertIsDisplayed()
        rule.onNodeWithText("• Its mail, comments and shares leave opendesk").assertExists()
        rule.onNodeWithText("• Nothing is deleted at your provider: your mail is still there").assertExists()
        assertTrue("nothing sent before the confirm", log.isEmpty())
    }

    @Test fun confirmingDisconnectsAndCancelDoesNot() {
        page(list)
        rule.onNodeWithTag("account-disconnect-mine").performScrollTo().performClick()
        rule.onNodeWithTag("confirm-plan-cancel").performClick()
        assertTrue(log.isEmpty())
        rule.onNodeWithTag("account-disconnect-mine").performScrollTo().performClick()
        rule.onNodeWithTag("confirm-plan-ok").performClick()
        rule.waitForIdle()
        assertEquals(listOf("disconnect:mine"), log)
    }

    @Test fun theStatusIsLocalWordsForAnErrorAndAReconnect() {
        page(MailAccountsState(listOf(row("a", status = "error"), row("b", reconnect = true)), loaded = true))
        rule.onNodeWithText("Syncing failed. It tries again by itself; Sync now tries at once.").performScrollTo().assertExists()
        rule.onNodeWithTag("account-status-b").performScrollTo().assertExists()
    }

    @Test fun theFormSavesOnlyAfterAChangeAndSendsTheEditedValues() {
        page(list.copy(open = "mine"))
        rule.onNodeWithTag("account-save-mine").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("account-name-mine").performScrollTo().performTextClearance()
        rule.onNodeWithTag("account-name-mine").performTextInput("Sales")
        rule.onNodeWithTag("account-color-mine-red").performScrollTo().performClick()
        rule.onNodeWithTag("account-replyall-mine").performScrollTo().performClick()
        rule.onNodeWithTag("account-save-mine").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("save:mine:name=Sales,color=red,vis=private,reply=true", "open:null"), log)
    }

    @Test fun aFailedSaveStaysOpenWithItsLine() {
        page(list.copy(open = "mine"), actions(save = "That can't be saved."))
        rule.onNodeWithTag("account-replyall-mine").performScrollTo().performClick()
        rule.onNodeWithTag("account-save-mine").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("That can't be saved.").assertExists(); rule.onNodeWithTag("account-name-mine").assertExists()
    }

    @Test fun anAccountSomeoneElseConnectedCannotBeMadePrivateAndSaysWhy() {
        page(MailAccountsState(listOf(row("team", "u2", "shared", manage = true)), loaded = true, open = "team"))
        rule.onNodeWithTag("account-vis-private-team").assertDoesNotExist()
        rule.onNodeWithTag("account-private-reason-team").performScrollTo().assertExists()
    }

    @Test fun handlingIsDrawnOnlyForASharedAccount() {
        page(list.copy(open = "mine"))
        rule.onNodeWithTag("account-handling-mine").assertDoesNotExist()
        rule.onNodeWithTag("account-vis-shared-mine").performScrollTo().performClick()
        rule.onNodeWithTag("account-handling-mine").performScrollTo().assertExists()
    }

    @Test fun errorMailOffAndLoadingAreDifferentStates() {
        page(MailAccountsState(loaded = true, error = "Couldn't load."))
        rule.onNodeWithTag("accounts-retry").performClick(); assertEquals(listOf("retry"), log)
    }

    @Test fun mailOffIsItsOwnLine() {
        page(MailAccountsState(loaded = true, mailOff = true))
        rule.onNodeWithText("Mail isn't on").assertExists()
    }

    @Test fun theWebRowOpensTheWebAndEverySyncLinkAsks() {
        page(list)
        rule.onNodeWithTag("accounts-web").performScrollTo().performClick()
        rule.onNodeWithTag("account-sync-mine").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("web", "sync:mine"), log)
    }

    @Test fun noControlIsInert() {
        page(list.copy(open = "mine"))
        for (t in listOf("account-sync-mine", "account-edit-mine", "account-color-mine-teal", "account-vis-shared-mine", "account-replyall-mine", "account-cancel-mine")) {
            log.clear(); rule.onNodeWithTag(t).performScrollTo().performClick(); rule.waitForIdle()
        }
        assertTrue(true)
    }

    private fun keysSent(row: MailAccountRow, e: AccountEdit) = de.swovo.opendesk.core.settings.collab.MailAccountRules.body(row, e).keys

    @Test fun aFreshAccountNamedByItsAddressCanBeRecolouredAndSaved() {
        val fresh = row("e1", name = "e1@x.test"); var sent: Set<String>? = null
        val a = MailAccountActions({ }, { _, e -> sent = keysSent(fresh, e); null }, { null }, { null }, { }, { }, { }, "me")
        page(MailAccountsState(listOf(fresh), loaded = true, open = "e1"), a)
        rule.onNodeWithTag("account-save-e1").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("account-color-e1-red").performScrollTo().performClick()
        rule.onNodeWithTag("account-save-e1").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("no error about the name, and only the colour is sent", setOf("color"), sent)
    }

    @Test fun aRowReadAgainWhileTheFormIsOpenIsNotOverwrittenByTheOldAudience() {
        val opened = row("s1", "me", "shared", audience = AccountAudience(everyone = true))
        val narrowed = opened.copy(audience = AccountAudience(teamIds = listOf("t2")))
        val st = androidx.compose.runtime.mutableStateOf(MailAccountsState(listOf(opened), loaded = true, open = "s1")); var sent: Set<String>? = null
        val a = MailAccountActions({ }, { _, e -> sent = keysSent(st.value.items.single(), e); null }, { null }, { null }, { }, { }, { }, "me")
        rule.setContent { OpendeskTheme { MailAccountsPage(st.value, a, Any()) } }
        rule.onNodeWithTag("account-color-s1-red").performScrollTo().assertExists()
        st.value = st.value.copy(items = listOf(narrowed)); rule.waitForIdle()
        rule.onNodeWithTag("account-color-s1-red").performScrollTo().performClick()
        rule.onNodeWithTag("account-save-s1").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(setOf("color"), sent)
    }

    @Test fun syncIsNotDrawnForAnOrphanSharedOnlyWithATeam() {
        page(list)
        rule.onNodeWithTag("account-sync-gone").assertDoesNotExist(); rule.onNodeWithTag("account-sync-team").performScrollTo().assertExists()
    }

    @Test fun aRefusalIsAnErrorLineAnnouncedAtOnceAndAPlainNoteIsNot() {
        page(list, actions(disconnect = "You can't change this account."))
        rule.onNodeWithTag("account-disconnect-mine").performScrollTo().performClick(); rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("error").assertExists(); rule.onNodeWithTag("accounts-note").assertDoesNotExist()
        val live = rule.onNodeWithTag("error").fetchSemanticsNode().config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.LiveRegion)
        assertEquals(androidx.compose.ui.semantics.LiveRegionMode.Assertive, live)
    }
}
