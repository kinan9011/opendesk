package de.swovo.opendesk.ui.settings

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class SecretOverlayTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val clip = FakeClipboard()
    private val presenter = SecretPresenter(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), clip)

    private fun secure() = rule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun mount() = rule.setContent { OpendeskTheme { SecretOverlay(presenter) } }

    @Test fun theWindowIsSecureWhileASecretIsShownAndNotAfter() {
        mount()
        assertFalse("nothing shown, nothing flagged", secure())
        presenter.show("Your API key", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("Key", Secret("od_live_abc"))))
        rule.waitForIdle()
        assertTrue(secure())
        rule.onNodeWithTag("secret-value-0").assertIsDisplayed()
        presenter.dismiss()
        rule.waitForIdle()
        assertFalse(secure())
        rule.onNodeWithTag("secret-overlay").assertDoesNotExist()
    }

    @Test fun twoOverlaysKeepTheFlagUntilTheLastLeaves() {
        val activity = rule.activity
        SecureWindow.acquire(activity); SecureWindow.acquire(activity)
        assertTrue(secure()); assertEquals(2, SecureWindow.count(activity))
        SecureWindow.release(activity)
        assertTrue("one still needs it", secure())
        SecureWindow.release(activity)
        assertFalse(secure())
        SecureWindow.release(activity) // an extra release never goes negative or flags
        assertEquals(0, SecureWindow.count(activity)); assertFalse(secure())
    }

    @Test fun doneAsksFirstBecauseItCannotBeShownAgain() {
        mount()
        presenter.show("Recovery codes", SecretPresenter.Kind.RecoveryCodes, listOf(SecretPresenter.Item("Code 1", Secret("aaaa-1111"))))
        rule.waitForIdle()
        rule.onNodeWithTag("secret-done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("confirm").assertIsDisplayed()
        assertTrue("still shown until confirmed", presenter.shown.value != null)
        rule.onNodeWithTag("confirm-cancel").performClick()
        rule.waitForIdle()
        assertTrue(presenter.shown.value != null)
        rule.onNodeWithTag("secret-done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("confirm-ok").performClick()
        rule.waitForIdle()
        assertNull(presenter.shown.value)
        assertFalse(secure())
    }

    @Test fun copyGoesThroughThePresentersSensitiveClipboard() {
        mount()
        presenter.show("Key", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("Key", Secret("od_live_abc"))))
        rule.waitForIdle()
        assertNull("showing copies nothing", clip.text)
        rule.onNodeWithTag("secret-copy-0").performClick()
        assertEquals("od_live_abc", clip.text)
    }

    @Test fun copyAllIsOfferedForRecoveryCodesOnly() {
        mount()
        presenter.show("Key", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("Key", Secret("od_live_abc"))))
        rule.waitForIdle()
        rule.onNodeWithTag("secret-copy-all").assertDoesNotExist()
        presenter.dismiss(); rule.waitForIdle()
        presenter.show("Codes", SecretPresenter.Kind.RecoveryCodes, listOf(SecretPresenter.Item("Code 1", Secret("aaaa-1111")), SecretPresenter.Item("Code 2", Secret("bbbb-2222"))))
        rule.waitForIdle()
        rule.onNodeWithTag("secret-copy-all").performClick()
        assertEquals("aaaa-1111\nbbbb-2222", clip.text)
    }

    @Test fun theTurnOnSubmitRunsInThePresentersScopeAndTheCodesShowWhateverTheScreenDoes() {
        mount()
        var calls = 0
        presenter.show("Turn on", SecretPresenter.Kind.TotpSeed, listOf(SecretPresenter.Item("Key", Secret("SEED"))), codeEntry = SecretPresenter.CodeEntry("Code") { code ->
            calls++
            presenter.dismiss()
            presenter.show("Your recovery codes", SecretPresenter.Kind.RecoveryCodes, listOf(SecretPresenter.Item("Code 1", Secret("aaaa-$code"))))
            null
        })
        rule.waitForIdle()
        rule.onNodeWithTag("secret-code").performTextInput("123456")
        rule.onNodeWithTag("secret-code-submit").performClick()
        rule.waitForIdle()
        assertEquals(1, calls)
        rule.onNodeWithTag("secret-value-0").assertIsDisplayed()
        assertEquals("aaaa-123456", presenter.shown.value!!.items.single().value.reveal())
    }

    @Test fun aSetupThatIsStillOpenWhenTheScreenLeavesIsNotLost() {
        // The screen leaves the composition while a submit is waiting: the presenter's scope still finishes it and the codes are up when the screen returns.
        var visible by androidx.compose.runtime.mutableStateOf(true)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        rule.setContent { OpendeskTheme { if (visible) SecretOverlay(presenter) } }
        presenter.show("Turn on", SecretPresenter.Kind.TotpSeed, listOf(SecretPresenter.Item("Key", Secret("SEED"))), codeEntry = SecretPresenter.CodeEntry("Code") { _ ->
            gate.await()
            presenter.dismiss()
            presenter.show("Your recovery codes", SecretPresenter.Kind.RecoveryCodes, listOf(SecretPresenter.Item("Code 1", Secret("aaaa-1111"))))
            null
        })
        rule.waitForIdle()
        rule.onNodeWithTag("secret-code").performTextInput("123456")
        rule.onNodeWithTag("secret-code-submit").performClick()
        rule.waitForIdle()
        visible = false; rule.waitForIdle()
        gate.complete(Unit)
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5000) { while (presenter.shown.value?.kind != SecretPresenter.Kind.RecoveryCodes) kotlinx.coroutines.delay(10) } }
        visible = true; rule.waitForIdle()
        rule.onNodeWithTag("secret-value-0").assertIsDisplayed()
    }

    @Test fun wipingWhileShownRemovesTheViewAndTheFlag() {
        mount()
        presenter.show("Key", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("Key", Secret("od_live_abc"))))
        rule.waitForIdle(); assertTrue(secure())
        presenter.wipe()
        rule.waitForIdle()
        assertFalse(secure())
        rule.onNodeWithTag("secret-value-0").assertDoesNotExist()
    }

    // ---- the webhook address can be read again: the overlay must not say it cannot ----
    @Test fun aWebhookAddressIsNotSaidToBeShownOnlyOnce() {
        mount()
        presenter.show("Webhook address", SecretPresenter.Kind.PhoneWebhookUrl, listOf(SecretPresenter.Item("Address", Secret("https://api.test/hook/whsec"))))
        rule.waitForIdle()
        rule.onNodeWithTag("secret-note").assertIsDisplayed()
        rule.onNodeWithText("can't be shown again", substring = true).assertDoesNotExist()
        rule.onNodeWithText("shown once", substring = true).assertDoesNotExist()
        presenter.dismiss(); rule.waitForIdle()
        presenter.show("Your API key", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("Key", Secret("od_live_abc"))))
        rule.waitForIdle()
        rule.onNodeWithText("can't be shown again", substring = true).assertIsDisplayed()
    }
}
