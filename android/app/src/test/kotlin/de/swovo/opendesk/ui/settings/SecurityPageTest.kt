package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.Passkey
import de.swovo.opendesk.core.model.SessionInfo
import de.swovo.opendesk.core.stores.settings.SecurityState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h2000dp-xhdpi")
class SecurityPageTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val actions = SecurityActions(
        changePassword = { _, _ -> calls += "password"; null }, beginTotp = { calls += "begin"; null }, disableTotp = { calls += "disable"; null }, addPasskey = { calls += "passkey"; null },
        renamePasskey = { _, _ -> null }, deletePasskey = { calls += "delete-passkey"; null }, revoke = { calls += "revoke:$it"; null }, revokeOthers = { calls += "others"; null },
        deleteAccount = { _, _ -> calls += "delete-account"; null },
    )
    private val sessions = listOf(SessionInfo("s1", "Pixel", "1.2.3.4", current = true, client = "android"), SessionInfo("s2", "Firefox", "5.6.7.8", client = "web"))

    private fun page(totp: Boolean = false, canAdd: Boolean = true, state: SecurityState = SecurityState(sessions = sessions, sessionsLoaded = true)) =
        rule.setContent { OpendeskTheme { SecurityPage(state, totp, canAdd, "ada@acme.com", listOf("Acme"), actions) } }

    @Test fun twoFactorOffOffersToTurnItOnAndOnOffersToTurnItOff() {
        page(totp = false)
        rule.onNodeWithTag("security-totp-begin").performClick()
        rule.waitForIdle()
        assertEquals(listOf("begin"), calls)
    }

    @Test fun twoFactorOnOffersTurningItOffNotOn() {
        page(totp = true)
        rule.onNodeWithTag("security-totp-off").assertIsDisplayed()
        rule.onNodeWithTag("security-totp-begin").assertDoesNotExist()
    }

    @Test fun theCurrentSessionIsNeverOfferedForSignOutHere() {
        page()
        rule.onNodeWithTag("session-s1").assertIsDisplayed()
        rule.onNodeWithTag("session-revoke-s1").assertDoesNotExist()
        rule.onNodeWithTag("session-revoke-s2").assertIsDisplayed()
        rule.onNodeWithTag("security-revoke-others").assertIsDisplayed()
    }

    @Test fun noPasskeyAddWithoutSupportButExistingOnesAreListed() {
        page(canAdd = false, state = SecurityState(passkeys = listOf(Passkey("p1", "Pixel", "2026-01-01T00:00:00Z")), passkeysLoaded = true))
        rule.onNodeWithTag("security-passkey-add").assertDoesNotExist()
        rule.onNodeWithTag("passkey-p1").assertIsDisplayed()
        rule.onNodeWithTag("passkey-delete-p1").assertIsDisplayed()
    }

    @Test fun hostileSessionTextIsShownAsPlainText() {
        page(state = SecurityState(sessions = listOf(SessionInfo("s9", "<script>alert(1)</script>‮", "1.1.1.1", client = "web")), sessionsLoaded = true))
        rule.onNodeWithTag("session-s9").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h2000dp-xhdpi")
class DeleteAccountFormTest {
    @get:Rule val rule = createComposeRule()

    @Test fun nothingIsSentUntilTheEmailIsTypedAndItListsWhatGoes() {
        val sent = mutableListOf<Pair<String, String>>()
        rule.setContent { OpendeskTheme { DeleteAccountForm("ada@acme.com", listOf("Acme", "Side project"), true, { p, c -> sent += p to c; null }, {}) } }
        rule.onNodeWithTag("delete-line-0").assertIsDisplayed()
        rule.onNodeWithTag("delete-line-1").assertIsDisplayed()
        rule.onNodeWithTag("delete-line-2").assertIsDisplayed()
        rule.onNodeWithTag("delete-submit").assertIsNotEnabled()
        rule.onNodeWithTag("delete-typed").performTextInput("ada@acme.com")
        rule.onNodeWithTag("delete-submit").assertIsNotEnabled() // two-factor is on: a code is needed too
        rule.onNodeWithTag("delete-code").performTextInput("123456")
        rule.onNodeWithTag("delete-submit").assertIsEnabled()
        rule.onNodeWithTag("delete-password").performTextInput("pw")
        rule.onNodeWithTag("delete-submit").performClick()
        rule.waitForIdle()
        assertEquals(listOf("pw" to "123456"), sent)
    }

    @Test fun aWrongTypedEmailKeepsItDisabled() {
        rule.setContent { OpendeskTheme { DeleteAccountForm("ada@acme.com", emptyList(), false, { _, _ -> null }, {}) } }
        rule.onNodeWithTag("delete-typed").performTextInput("ada@acme.co")
        rule.onNodeWithTag("delete-submit").assertIsNotEnabled()
    }
}
