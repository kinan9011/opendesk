package de.swovo.opendesk.ui.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.core.stores.ReauthStep
import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.ui.auth.FakeCheck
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
@Config(sdk = [35], qualifiers = "w400dp-h1000dp-xhdpi")
class AccountUiTest {
    @get:Rule val rule = createComposeRule()

    private fun account(id: String) = DeviceAccount.from(Instance.CLOUD, Me(User(id, "$id@acme.com", "Name $id")))
    private fun state(n: Int, active: Int = 0): SessionState {
        val accounts = (1..n).map { account("u$it") }
        return SessionState(Phase.Ready, accounts = accounts, activeAccountId = accounts[active].id)
    }

    private val switched = mutableListOf<String>()
    private val signedOut = mutableListOf<String>()
    private var added = 0
    private var passwordOpened = 0
    private var allOut = 0

    private fun panel(state: SessionState) = rule.setContent {
        OpendeskTheme {
            AccountPanel(state, AccountPanelActions({ switched += it.userId }, { added++ }, { passwordOpened++ }, { signedOut += it.userId }, { allOut++ }))
        }
    }

    private fun click(tag: String) { rule.onNodeWithTag(tag).performClick(); rule.waitForIdle() }

    @Test fun theAccountPanelOpensSpacesWhenTheShellOffersIt() {
        var opened = 0
        rule.setContent { OpendeskTheme { AccountPanel(state(1), AccountPanelActions({}, {}, {}, {}, {}, onSpaces = { opened++ })) } }
        click("account-spaces")
        assertEquals(1, opened)
    }

    @Test fun listsTheOpenAccountAndTheOthers() {
        panel(state(3))
        rule.onNodeWithTag("account-active").assertIsDisplayed()
        rule.onNodeWithTag("account-u2").assertIsDisplayed()
        rule.onNodeWithTag("account-u3").assertIsDisplayed()
        rule.onNodeWithText("Name u1").assertIsDisplayed()
    }

    @Test fun tappingAnotherAccountSwitchesToIt() {
        panel(state(2))
        click("account-u2")
        assertEquals(listOf("u2"), switched)
    }

    @Test fun addIsOfferedBelowFiveAndRefusedAtFive() {
        panel(state(4))
        click("account-add")
        assertEquals(1, added)
        rule.onAllNodesWithTag("account-full").assertCountEquals(0)
    }

    @Test fun atFiveAddingSaysWhy() {
        panel(state(5))
        click("account-add")
        assertEquals("nothing opens at the limit", 0, added)
        rule.onNodeWithTag("account-full").assertIsDisplayed()
    }

    @Test fun signOutAsksInTheAppBeforeAnythingEnds() {
        val ended = mutableListOf<String>()
        rule.setContent {
            OpendeskTheme {
                var confirm by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                androidx.compose.material3.TextButton(onClick = { confirm = true }, modifier = androidx.compose.ui.Modifier.then(androidx.compose.ui.Modifier)) {
                    androidx.compose.material3.Text("open")
                }
                if (confirm) ConfirmDialog("Sign out of Ada?", "Ends the session.", "Sign out", onConfirm = { ended += "yes"; confirm = false }, onDismiss = { confirm = false })
            }
        }
        rule.onNodeWithText("open").performClick()
        rule.onNodeWithText("Sign out of Ada?").assertIsDisplayed()
        assertTrue(ended.isEmpty())
        click("confirm-cancel")
        assertTrue(ended.isEmpty())
        rule.onNodeWithText("open").performClick()
        click("confirm-ok")
        assertEquals(listOf("yes"), ended)
    }

    @Test fun signOutActionsReportTheAccount() {
        panel(state(2))
        click("sign-out-u2")
        click("account-sign-out")
        assertEquals(listOf("u2", "u1"), signedOut)
        click("account-sign-out-all")
        assertEquals(1, allOut)
        click("account-change-password")
        assertEquals(1, passwordOpened)
    }

    @Test fun signOutAllIsHiddenWithOneAccount() {
        panel(state(1))
        rule.onAllNodesWithTag("account-sign-out-all").assertCountEquals(0)
    }

    @Test fun pushCardSaysWhereNotificationsStand() {
        var enabled = 0
        rule.setContent { OpendeskTheme { AccountPanel(state(1), AccountPanelActions({}, {}, {}, {}, {}), pushStatus = de.swovo.opendesk.core.push.PushManager.Status.NeedsPermission, onEnablePush = { enabled++ }) } }
        click("push-enable")
        assertEquals(1, enabled)
    }

    @Test fun pushCardForOffAndUnconfigured() {
        rule.setContent { OpendeskTheme { AccountPanel(state(1), AccountPanelActions({}, {}, {}, {}, {}), pushStatus = de.swovo.opendesk.core.push.PushManager.Status.Off) } }
        rule.onNodeWithTag("push-off").assertIsDisplayed()
    }

    @Test fun initialsFromNameOrEmail() {
        assertEquals("NU", initials(account("u1").copy(name = "Ned Ulysses")))
        assertEquals("UA", initials(account("u1").copy(name = "", email = "ula@acme.com")))
    }

    // Change password

    private fun password(required: Boolean = false, onSave: suspend (String, String) -> Unit): MutableList<String> {
        val dismissed = mutableListOf<String>()
        rule.setContent {
            OpendeskTheme {
                var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
                if (open) ChangePasswordForm(required, onSave) { dismissed += "closed"; open = false }
            }
        }
        return dismissed
    }

    @Test fun aShortNewPasswordIsStoppedBeforeTheNetwork() {
        var called = 0
        password { _, _ -> called++ }
        rule.onNodeWithTag("current-password").performTextInput("old")
        rule.onNodeWithTag("new-password").performTextInput("short")
        click("password-save")
        rule.onNodeWithText("That password is too short or too long. Use 12 to 128 characters.").assertIsDisplayed()
        assertEquals(0, called)
    }

    @Test fun savingSendsBothAndCloses() {
        val calls = mutableListOf<Pair<String, String>>()
        val closed = password { c, n -> calls += c to n }
        rule.onNodeWithTag("password-save").assertIsNotEnabled()
        rule.onNodeWithTag("current-password").performTextInput("old-password")
        rule.onNodeWithTag("new-password").performTextInput("a-brand-new-password")
        rule.onNodeWithTag("password-save").assertIsEnabled()
        click("password-save")
        assertEquals(listOf("old-password" to "a-brand-new-password"), calls)
        assertEquals(listOf("closed"), closed)
    }

    @Test fun aServerRefusalStaysOnTheFormWithItsMessage() {
        val closed = password { _, _ -> throw ApiError.Problem(400, "invalid_credentials", null, null) }
        rule.onNodeWithTag("current-password").performTextInput("wrong")
        rule.onNodeWithTag("new-password").performTextInput("a-brand-new-password")
        click("password-save")
        rule.onNodeWithTag("error").assertIsDisplayed()
        assertTrue(closed.isEmpty())
    }

    @Test fun aRequiredChangeCanBePutOff() {
        val closed = password(required = true) { _, _ -> }
        rule.onNodeWithText("The password you signed in with no longer meets this server's rules.").assertIsDisplayed()
        click("password-cancel")
        assertEquals(listOf("closed"), closed)
    }

    // Sign in again

    @Test fun reauthAsksForThePasswordThenACodeThenFinishes() {
        val events = mutableListOf<String>()
        rule.setContent {
            OpendeskTheme {
                var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
                if (open) ReauthForm(true, null, "https://app.opendesk.sh", FakeCheck,
                    onPassword = { p, _ -> events += "pw:$p"; ReauthStep.Code(Secret("t")) },
                    onCode = { t, c -> events += "code:${t.reveal()}:$c" }, onDone = { events += "done"; open = false }, onDismiss = { events += "dismiss" })
            }
        }
        rule.onNodeWithTag("reauth-continue").assertIsNotEnabled()
        rule.onNodeWithTag("reauth-password").performTextInput("secret")
        click("reauth-continue")
        rule.onNodeWithTag("reauth-code").assertIsDisplayed()
        rule.onNodeWithTag("reauth-code").performTextInput("123456")
        click("reauth-continue")
        assertEquals(listOf("pw:secret", "code:t:123456", "done"), events)
    }

    @Test fun typingInTheReauthPromptIsToldToTheStoreAsActivity() {
        var activity = 0
        rule.setContent {
            OpendeskTheme {
                ReauthForm(false, null, "https://app.opendesk.sh", FakeCheck, onPassword = { _, _ -> ReauthStep.Done }, onCode = { _, _ -> }, onDone = { }, onDismiss = { }, onActivity = { activity++ })
            }
        }
        assertEquals(0, activity)
        rule.onNodeWithTag("reauth-password").performTextInput("abc")
        rule.waitForIdle()
        assertTrue("typing counts as activity", activity >= 1)
    }

    @Test fun reauthWithAHumanCheckWaitsForItsToken() {
        val events = mutableListOf<String?>()
        rule.setContent {
            OpendeskTheme {
                var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
                if (open) ReauthForm(false, "0x4AAA", "https://app.opendesk.sh", FakeCheck,
                    onPassword = { _, token -> events += token; ReauthStep.Done }, onCode = { _, _ -> }, onDone = { events += "done"; open = false }, onDismiss = {})
            }
        }
        rule.onNodeWithTag("reauth-password").performTextInput("secret")
        rule.onNodeWithTag("reauth-continue").assertIsNotEnabled()
        click("pass-check")
        click("reauth-continue")
        assertEquals(listOf<String?>("tok", "done"), events)
        assertFalse(events.contains(null))
    }
}
