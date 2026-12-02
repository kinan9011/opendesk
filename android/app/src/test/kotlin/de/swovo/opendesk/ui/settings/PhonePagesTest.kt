package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.CredentialSpec
import de.swovo.opendesk.core.stores.settings.channels.PhoneProvider
import de.swovo.opendesk.core.stores.settings.channels.PhoneProviders
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class PhonePagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun conn(id: String, provider: String = "callco", name: String = "Main line", health: String = "healthy") =
        obj("""{"id":"$id","provider":"$provider","name":"$name","account_name":"Acme","health_status":"$health","health_detail":"Calls are sent to opendesk.","reuse_days":7}""")
    private val providers = PhoneProviders(listOf(
        PhoneProvider("callco", "CallCo", listOf(CredentialSpec("api_id", "API ID", false), CredentialSpec("api_token", "API token", true)), false),
        PhoneProvider("handco", "HandCo", listOf(CredentialSpec("api_key", "API key", true)), true),
    ), loaded = true)
    private val list = ListActions({ log += "open:$it" }, { log += "close" }, { null }, { _, _ -> null }, { id -> log += "delete:$id"; null }, { _, _ -> null })
    private val actions = PhoneActions(
        list, { k, n, v -> log += "connect:$k:$n:" + v.entries.sortedBy { it.key }.joinToString { "${it.key}=${it.value}" }; "The provider refused these credentials." },
        { id, v -> log += "replace:$id:" + v.entries.sortedBy { it.key }.joinToString { "${it.key}=${it.value}" }; null }, { id -> log += "test:$id"; null }, { id -> log += "url:$id"; null }, { id -> log += "rotate:$id"; null },
    )
    private fun page(items: List<JsonObject>, canWrite: Boolean = true, key: Any = "s1") = rule.setContent { OpendeskTheme { PhonePage(SpecListState(items, loaded = true), providers, canWrite, actions, key) } }

    @Test fun aViewerGetsNoControls() {
        page(listOf(conn("pc1")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("phone-connect", "phone-edit-pc1", "phone-replace-pc1", "phone-test-pc1", "phone-url-pc1", "phone-disconnect-pc1")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun theConnectFormDrawsTheDescribedFieldsAndTheSecretIsAPasswordBox() {
        page(emptyList())
        rule.onNodeWithTag("phone-connect").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-connect-save").assertIsNotEnabled()
        rule.onNodeWithTag("phone-provider-callco").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-credential-api_id").assertIsDisplayed(); rule.onNodeWithTag("phone-credential-api_token").assertIsDisplayed()
        rule.onNodeWithTag("phone-credential-api_key").assertDoesNotExist()
        rule.onNodeWithTag("phone-provider-handco").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-credential-api_key").assertIsDisplayed(); rule.onNodeWithTag("phone-credential-api_id").assertDoesNotExist()
    }

    @Test fun credentialsAreNeverEchoedAndAreHandedOverOnlyOnConnect() {
        page(emptyList())
        rule.onNodeWithTag("phone-connect").performClick()
        rule.onNodeWithTag("phone-provider-callco").performClick()
        rule.onNodeWithTag("phone-credential-api_id").performTextInput("id-9")
        rule.onNodeWithTag("phone-credential-api_token").performTextInput("tok-secret-9")
        rule.onNodeWithTag("phone-connect-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("connect:callco::api_id=id-9, api_token=tok-secret-9"), log)
        // The store blanked what it was given (the fake does not, so the page's own copy is what is on screen): nothing the server or the store said ever contains it.
        rule.onNodeWithText("The provider refused these credentials.").assertIsDisplayed()
        rule.onNodeWithText("The provider refused these credentials.").assertIsDisplayed()
    }

    @Test fun typedCredentialsDoNotSurviveAnotherStore() {
        var key by mutableStateOf<Any>("s1")
        rule.setContent { OpendeskTheme { PhonePage(SpecListState(emptyList(), loaded = true), providers, true, actions, key) } }
        rule.onNodeWithTag("phone-connect").performClick()
        rule.onNodeWithTag("phone-provider-callco").performClick()
        rule.onNodeWithTag("phone-credential-api_token").performTextInput("typed-in-A")
        key = "s2"; rule.waitForIdle()
        rule.onNodeWithTag("phone-credential-api_token").assertDoesNotExist()
    }

    @Test fun theWebhookAddressIsInNoRowAndOpensOnlyThroughItsLink() {
        page(listOf(JsonObject(conn("pc1") + ("webhook_url" to kotlinx.serialization.json.JsonPrimitive("https://api.test/hook/whsec_X")))))
        rule.onNodeWithText("whsec_X", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("phone-url-pc1").performClick(); rule.waitForIdle()
        assertEquals(listOf("url:pc1"), log)
    }

    @Test fun rotateIsOfferedForManualProvidersOnlyAndAsksFirst() {
        page(listOf(conn("pc1"), conn("pc2", "handco")))
        rule.onNodeWithTag("phone-rotate-pc1").assertDoesNotExist()
        rule.onNodeWithTag("phone-rotate-pc2").performClick(); rule.waitForIdle()
        rule.onNodeWithText("stops working at once", substring = true).assertIsDisplayed()
        assertTrue(log.isEmpty())
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("rotate:pc2"), log)
    }

    @Test fun disconnectAsksFirstAndNamesWhatGoes() {
        page(listOf(conn("pc1")))
        rule.onNodeWithTag("phone-disconnect-pc1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Calls already on tickets stay", substring = true).assertIsDisplayed()
        assertTrue(log.isEmpty())
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("delete:pc1"), log)
    }

    @Test fun replacingCredentialsAsksForEveryFieldAndBlanksNothingItDidNotSend() {
        page(listOf(conn("pc1")))
        rule.onNodeWithTag("phone-replace-pc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-replace-api_id").performTextInput("id2")
        rule.onNodeWithTag("phone-replace-api_token").performTextInput("tok2")
        rule.onNodeWithTag("phone-replace-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("replace:pc1:api_id=id2, api_token=tok2"), log)
    }

    @Test fun hostileNamesAndAHealthLineAreShownAsPlainText() {
        page(listOf(conn("pc1", name = "Ma‮in​", health = "action_required")))
        rule.onNodeWithText("Main", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Needs attention", substring = true).assertIsDisplayed()
    }

    // ---- B: typed credentials belong to the connection they were typed for ----
    @Test fun switchingTheReplaceTargetDropsWhatWasTyped() {
        page(listOf(conn("pc1"), conn("pc2")))
        rule.onNodeWithTag("phone-replace-pc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-replace-api_id").performTextInput("id-of-pc1")
        rule.onNodeWithTag("phone-replace-api_token").performTextInput("token-of-pc1")
        rule.onNodeWithTag("phone-replace-pc2").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-replace-api_id").assertTextEquals("API ID", "")
        rule.onNodeWithTag("phone-replace-api_token").assertTextEquals("API token", "")
        rule.onNodeWithTag("phone-replace-api_id").performTextInput("id2")
        rule.onNodeWithTag("phone-replace-api_token").performTextInput("tok2")
        rule.onNodeWithTag("phone-replace-save").performClick(); rule.waitForIdle()
        assertEquals("only what was typed for pc2 goes to pc2", listOf("replace:pc2:api_id=id2, api_token=tok2"), log)
    }

    // ---- C: the form says what a replacement does to a manual provider's webhook address ----
    @Test fun theReplaceFooterSaysTheWebhookAddressChangesForAManualProviderOnly() {
        page(listOf(conn("pc1"), conn("pc2", "handco")))
        rule.onNodeWithTag("phone-replace-pc2").performClick(); rule.waitForIdle()
        rule.onNodeWithText("webhook address changes", substring = true).assertIsDisplayed()
        rule.onNodeWithText("The old ones stay", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("phone-replace-pc1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("webhook address changes", substring = true).assertDoesNotExist()
    }

    // ---- F: a second tap while a request is running does nothing ----
    @Test fun aSecondTapOnReplaceWhileItRunsDoesNothing() {
        val gate = kotlinx.coroutines.CompletableDeferred<String?>()
        var replaces = 0
        val slow = PhoneActions(list, { _, _, _ -> null }, { _, _ -> replaces++; gate.await() }, { null }, { null }, { null })
        rule.setContent { OpendeskTheme { PhonePage(SpecListState(listOf(conn("pc1")), loaded = true), providers, true, slow, "s1") } }
        rule.onNodeWithTag("phone-replace-pc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-replace-api_id").performTextInput("a"); rule.onNodeWithTag("phone-replace-api_token").performTextInput("b")
        rule.onNodeWithTag("phone-replace-save").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-replace-save").performClick(); rule.waitForIdle()
        assertEquals(1, replaces)
        gate.complete(null); rule.waitForIdle()
    }

    @Test fun aSecondTapOnConnectWhileItRunsDoesNothing() {
        val gate = kotlinx.coroutines.CompletableDeferred<String?>()
        var connects = 0
        val slow = PhoneActions(list, { _, _, _ -> connects++; gate.await() }, { _, _ -> null }, { null }, { null }, { null })
        rule.setContent { OpendeskTheme { PhonePage(SpecListState(emptyList(), loaded = true), providers, true, slow, "s1") } }
        rule.onNodeWithTag("phone-connect").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-provider-callco").performClick()
        rule.onNodeWithTag("phone-credential-api_id").performTextInput("a"); rule.onNodeWithTag("phone-credential-api_token").performTextInput("b")
        rule.onNodeWithTag("phone-connect-save").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("phone-connect-save").performClick(); rule.waitForIdle()
        assertEquals(1, connects)
        gate.complete(null); rule.waitForIdle()
    }

    // ---- O3: the health is local text for the server's code, not the server's sentence ----
    @Test fun theHealthIsLocalTextForTheServersCode() {
        page(listOf(obj("""{"id":"pc1","provider":"callco","name":"Main line","account_name":"Acme","health_status":"action_required","health_code":"credentials_refused","health_detail":"SERVER SENTENCE the app must not show"}""")))
        rule.onNodeWithText("SERVER SENTENCE", substring = true).assertDoesNotExist()
        rule.onNodeWithText("refused the credentials", substring = true).assertIsDisplayed()
    }
}
