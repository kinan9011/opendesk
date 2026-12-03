package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.ProviderInput
import de.swovo.opendesk.core.stores.settings.ProviderState
import de.swovo.opendesk.core.stores.settings.ProviderTest
import de.swovo.opendesk.core.stores.settings.StarterState
import de.swovo.opendesk.core.stores.settings.SyncState
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class AiPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val features = obj("""{"enabled":true,"auto_triage":false,"auto_summarize":false,"widget_answers":false,"assistant":true,"assistant_peer":false,"draft_tools":false,"tone":"friendly","reply_language":"customer","instructions":"","widget_max_replies":20,"widget_monthly_cap_usd":0.0,"widget_collect_email":false}""")
    private val providerActions = ProviderActions(
        test = { i -> log += "test:${i.kind}:${i.apiKey}"; null }, save = { i -> log += "save:${i.kind}:${i.apiKey}:${i.baseUrl}:${i.model}"; null }, remove = { log += "remove"; null },
    )
    private fun ai(canWrite: Boolean = true, provider: ProviderState = ProviderState(loaded = true)) = rule.setContent {
        OpendeskTheme { AiPage(SpecSingletonState(features, 1, loaded = true, available = true), provider, canWrite, { e, g -> log += e.entries.sortedBy { it.key }.joinToString { (k, v) -> "$k=$v" } + "@$g"; null }, providerActions) }
    }

    @Test fun aViewerSeesTheFeaturesAsRowsAndNoProviderSection() {
        ai(canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("ai-key-field").assertDoesNotExist(); rule.onNodeWithTag("ai-form-save").assertDoesNotExist()
        rule.onNodeWithTag("ai-form-tone").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))
    }

    @Test fun aSwitchAndTheCapSendOnlyTheirOwnKeysEachOfItsType() {
        ai()
        rule.onNodeWithTag("ai-form-auto_triage").performClick()
        rule.onNodeWithTag("ai-form-widget_monthly_cap_usd").performTextInput("5")
        rule.onNodeWithTag("ai-form-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("auto_triage=Flag(value=true), widget_monthly_cap_usd=Real(value=50.0)@1"), log)
    }

    @Test fun theTypedKeyIsClearedAsSoonAsItWasSentWhateverCameBack() {
        ai()
        rule.onNodeWithTag("ai-key-field").performTextInput("sk-or-SECRET")
        rule.onNodeWithTag("ai-key-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("save:openrouter:sk-or-SECRET::"), log)
        rule.onNodeWithTag("ai-key-field").assertTextEquals("API key", "")
        rule.onNodeWithTag("ai-key-save").assertIsNotEnabled()
    }

    @Test fun theKeyFieldIsAPasswordFieldAndTheAddressIsOnlyForOpenAi() {
        ai()
        rule.onNodeWithTag("ai-key-url").assertDoesNotExist()
        rule.onNodeWithTag("ai-key-kind-openai").performClick()
        rule.onNodeWithTag("ai-key-url").assertIsDisplayed()
        rule.onNodeWithTag("ai-key-field").performTextInput("sk-key-12345")
        rule.onNodeWithTag("ai-key-url").performTextInput("https://llm.example.com/v1")
        rule.onNodeWithTag("ai-key-model").performTextInput("gpt")
        rule.onNodeWithTag("ai-key-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("save:openai:sk-key-12345:https://llm.example.com/v1:gpt"), log)
    }

    @Test fun aTestShowsAFixedLineForItsReason() {
        ai(provider = ProviderState(loaded = true, test = ProviderTest(false, "no_funds")))
        rule.onNodeWithTag("ai-key-test-result").assertTextEquals("The key works but the account has no funds.")
    }

    @Test fun removingTheKeyAsksFirstAndNamesWhatGoes() {
        ai(provider = ProviderState(key = obj("""{"kind":"openrouter","last4":"1234","status":"ok"}"""), mode = "own_key", loaded = true))
        rule.onNodeWithTag("ai-key-current").assertIsDisplayed()
        rule.onNodeWithTag("ai-key-remove").performClick()
        rule.onNodeWithTag("confirm-plan-line-1").assertIsDisplayed()
        assertTrue(log.isEmpty())
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("remove"), log)
    }

    // ---- integrations ----
    private val gh = obj("""{"id":"i1","provider":"github","name":"GitHub","host":"mcp.example.com","status":"connected","enabled":true,"last_error":"","tools":[{"name":"a"},{"name":"b"}]}""")
    private fun integrations(state: SpecListState = SpecListState(listOf(gh), loaded = true), sync: SyncState = SyncState(), canWrite: Boolean = true) = rule.setContent {
        OpendeskTheme {
            IntegrationsPage(state, sync, canWrite, IntegrationActions(
                ListActions(open = { log += "open:$it" }, close = { }, save = { null }, change = { id, e -> log += "change:$id:${e.entries.joinToString { (k, v) -> "$k=$v" }}"; null }, delete = { null }, move = { _, _ -> null }),
                sync = { log += "sync:$it"; null }, delete = { log += "delete:$it"; null }, connectOnWeb = { log += "web" },
            ))
        }
    }

    @Test fun anIntegrationRowShowsItsStateAndTheWebIsTheOnlyWayToConnect() {
        integrations()
        rule.onNodeWithText("mcp.example.com · connected · 2 tools").assertIsDisplayed()
        rule.onNodeWithTag("integration-connect-web").performClick(); rule.onNodeWithTag("integration-web-i1").performClick()
        assertEquals(listOf("web", "web"), log)
    }

    @Test fun onlyTheRowThatIsSyncingSaysSo() {
        val other = obj("""{"id":"i2","name":"Slack","host":"s","status":"connected","enabled":true,"tools":[]}""")
        integrations(SpecListState(listOf(gh, other), loaded = true), sync = SyncState("i1", 3))
        rule.onNodeWithTag("integration-syncing-i1").assertIsDisplayed()
        rule.onNodeWithTag("integration-syncing-i2").assertDoesNotExist()
    }

    @Test fun theSwitchSyncAndDisconnectAreTheStoresOwnCallsAndDisconnectAsksFirst() {
        integrations()
        rule.onNodeWithTag("integration-toggle-i1").performClick(); rule.onNodeWithTag("integration-sync-i1").performClick()
        rule.onNodeWithTag("integration-delete-i1").performClick()
        rule.onNodeWithTag("confirm-plan-line-0").assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("change:i1:enabled=Flag(value=false)", "sync:i1", "delete:i1"), log)
    }

    @Test fun aViewerSeesTheProductsAndNoControls() {
        integrations(canWrite = false)
        for (t in listOf("integration-connect-web", "integration-toggle-i1", "integration-sync-i1", "integration-delete-i1", "integration-edit-i1")) rule.onNodeWithTag(t).assertDoesNotExist()
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
    }

    // ---- starter space ----
    private fun starter(state: StarterState, canWrite: Boolean = true) = rule.setContent {
        OpendeskTheme { StarterSpaceSection(state, listOf("sp1" to "Support", "sp2" to "Billing"), canWrite, StarterActions(publish = { log += "publish:$it"; null }, remove = { log += "remove"; null })) }
    }

    @Test fun anAdminPicksOneOfTheirSpacesAndRemovesAfterAsking() {
        starter(StarterState("Old", loaded = true))
        rule.onNodeWithTag("starter-current").assertIsDisplayed()
        rule.onNodeWithTag("starter-choose").performClick(); rule.onNodeWithTag("starter-pick-sp2").performClick()
        rule.onNodeWithTag("starter-remove").performClick(); rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("publish:sp2", "remove"), log)
    }

    @Test fun aViewerSeesItReadOnly() {
        starter(StarterState("Old", loaded = true), canWrite = false)
        rule.onNodeWithTag("starter-current").assertIsDisplayed()
        for (t in listOf("starter-choose", "starter-remove")) rule.onNodeWithTag(t).assertDoesNotExist()
        assertFalse(log.isNotEmpty())
    }

    // Round 2 E: while the read failed and nothing is known, there is nothing to choose over.
    @Test fun whenTheStarterIsUnknownBecauseTheReadFailedChoosingIsNotOffered() {
        starter(StarterState(null, loaded = true, error = "Couldn't reach the server."))
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
        rule.onNodeWithTag("starter-choose").assertDoesNotExist(); rule.onNodeWithTag("starter-remove").assertDoesNotExist()
    }

    @Test fun aKnownStarterStillOffersReplacingWhenALaterReadFailed() {
        starter(StarterState("Old", loaded = true, error = "Couldn't reach the server."))
        rule.onNodeWithTag("starter-choose").assertIsDisplayed(); rule.onNodeWithTag("starter-remove").assertIsDisplayed()
    }

    @Test fun withNoStarterTheRowSaysNoneAndTheRemoveIsNotOffered() {
        starter(StarterState(null, loaded = true))
        rule.onNodeWithTag("starter-remove").assertDoesNotExist()
        rule.onNodeWithTag("starter-choose").performClick()
    }

    // S3: AI off on the server: every write answers 404 ai_disabled, so the page is read only and says why.
    @Test fun withAiOffThePageIsReadOnlyWithANoteAndNoProviderSection() {
        rule.setContent { OpendeskTheme { AiPage(SpecSingletonState(features, 1, loaded = true, available = false), ProviderState(loaded = true), true, { _, _ -> null }, providerActions) } }
        rule.onNodeWithTag("ai-off").assertIsDisplayed()
        rule.onNodeWithTag("ai-form-save").assertDoesNotExist()
        rule.onNodeWithTag("ai-key-field").assertDoesNotExist()
        rule.onNodeWithTag("ai-form-auto_triage").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    // Round 2 A: the page is gated on its own read of `/v1/ai/config`, never on another store's copy of it.
    @Test fun aPageThatHasNotBeenReadYetOffersNothingAndDoesNotSayAiIsOff() {
        rule.setContent { OpendeskTheme { AiPage(SpecSingletonState(), ProviderState(loaded = true), true, { _, _ -> null }, providerActions) } }
        rule.onNodeWithTag("ai-off").assertDoesNotExist(); rule.onNodeWithTag("ai-key-field").assertDoesNotExist(); rule.onNodeWithTag("ai-form-save").assertDoesNotExist()
        rule.onNodeWithContentDescription("Loading").assertIsDisplayed()
    }

    @Test fun aFailedReadIsAnErrorRowAndNeverTheAiOffNote() {
        rule.setContent { OpendeskTheme { AiPage(SpecSingletonState(null, 0, loaded = true, error = "Couldn't reach the server."), ProviderState(loaded = true), true, { _, _ -> null }, providerActions) } }
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
        rule.onNodeWithTag("ai-off").assertDoesNotExist(); rule.onNodeWithTag("ai-key-field").assertDoesNotExist()
    }

    @Test fun aPageThatTheServerSaidIsOnIsLive() {
        ai()
        rule.onNodeWithTag("ai-off").assertDoesNotExist(); rule.onNodeWithTag("ai-key-field").assertIsDisplayed()
    }

    // Sec1: a typed key belongs to the store (the workspace) it was typed for.
    @Test fun aTypedKeyDoesNotSurviveAnotherWorkspacesStore() {
        var which by mutableStateOf("A")
        val sent = mutableListOf<String>()
        val actionsB = ProviderActions(test = { sent += "B:test"; null }, save = { sent += "B:" + it.apiKey; null }, remove = { null })
        rule.setContent { OpendeskTheme { AiPage(SpecSingletonState(features, 1, loaded = true, available = true), ProviderState(loaded = true), true, { _, _ -> null }, if (which == "A") providerActions else actionsB, providerKey = which) } }
        rule.onNodeWithTag("ai-key-field").performTextInput("sk-secret-of-A")
        rule.onNodeWithTag("ai-key-save").assertIsEnabled()
        which = "B"; rule.waitForIdle()
        rule.onNodeWithTag("ai-key-field").assertTextEquals("API key", "")
        rule.onNodeWithTag("ai-key-save").assertIsNotEnabled()
        assertTrue("nothing of A went to B", sent.isEmpty() && log.isEmpty())
    }

    // N5: a cap with cents is not cut.
    @Test fun aCapWithCentsKeepsItsCents() {
        ai()
        rule.onNodeWithTag("ai-form-widget_monthly_cap_usd").performTextClearance()
        rule.onNodeWithTag("ai-form-widget_monthly_cap_usd").performTextInput("1234.56")
        rule.onNodeWithTag("ai-form-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("widget_monthly_cap_usd=Real(value=1234.56)@1"), log)
    }

    // N3: what the server sends is drawn cleaned.
    @Test fun aStatusWithABidiOverrideIsDrawnCleaned() {
        val odd = obj("""{"id":"i1","name":"GitHub","host":"h","status":"conn\u202Eected","enabled":true,"tools":[]}""")
        rule.setContent { OpendeskTheme { IntegrationsPage(SpecListState(listOf(odd), loaded = true), SyncState(), true, IntegrationActions(ListActions({ }, { }, { null }, { _, _ -> null }, { null }, { _, _ -> null }), { null }, { null }, { })) } }
        rule.onNodeWithText("h · connected · 0 tools").assertIsDisplayed()
    }
}
