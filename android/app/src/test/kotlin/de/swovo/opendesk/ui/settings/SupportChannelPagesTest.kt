package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.CredentialSpec
import de.swovo.opendesk.core.stores.settings.channels.SupportProvider
import de.swovo.opendesk.core.stores.settings.channels.SupportProviders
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
class SupportChannelPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun conn(id: String, provider: String = "slackco", name: String = "Support Slack") =
        obj("""{"id":"$id","provider":"$provider","name":"$name","external_account_name":"Acme HQ","external_account_handle":"","health_status":"healthy","health_detail":"","webhook_url":"https://api.test/hooks/$provider/$id"}""")
    private val providers = SupportProviders(listOf(
        SupportProvider("slackco", "SlackCo", listOf(CredentialSpec("bot_token", "Bot token", true), CredentialSpec("workspace", "Workspace", false, discovered = true)), true),
        SupportProvider("tgco", "TgCo", listOf(CredentialSpec("bot_token", "Bot token", true), CredentialSpec("webhook_secret", "Webhook secret", true, generated = true)), false),
    ), loaded = true)
    private val actions = SupportChannelActions({ id, n, v -> log += "rename:$id:$n:" + v.entries.sortedBy { it.key }.joinToString { "${it.key}=${it.value}" }; null }, { id -> log += "test:$id"; null }, { id -> log += "delete:$id"; null }, { log += "copy:$it" }, { log += "web" })
    private fun page(items: List<JsonObject>, canWrite: Boolean = true, key: Any = "s1") = rule.setContent { OpendeskTheme { SupportChannelsPage(SpecListState(items, loaded = true), providers, canWrite, actions, key) } }

    @Test fun aViewerOrAgentHasNoControls() {
        page(listOf(conn("sc1"), conn("sc2", "tgco")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("support-web", "support-rename-sc1", "support-test-sc1", "support-delete-sc1", "support-url-sc2", "support-url-copy-sc2")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun connectOpensTheOwnOriginWebPage() {
        page(listOf(conn("sc1")))
        rule.onNodeWithTag("support-web").performClick()
        assertEquals(listOf("web"), log)
    }

    @Test fun renameAsksForTheCredentialsAgainAndNeverDrawsGeneratedOrDiscoveredFields() {
        page(listOf(conn("sc1"), conn("sc2", "tgco", "Telegram")))
        rule.onNodeWithTag("support-rename-sc2").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("support-rename-bot_token").assertIsDisplayed()
        rule.onNodeWithTag("support-rename-webhook_secret").assertDoesNotExist()
        rule.onNodeWithTag("support-rename-name").performTextClearance()
        rule.onNodeWithTag("support-rename-name").performTextInput("Telegram 2")
        rule.onNodeWithTag("support-rename-bot_token").performTextInput("123:secret")
        rule.onNodeWithTag("support-rename-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("rename:sc2:Telegram 2:bot_token=123:secret"), log)
    }

    @Test fun typedCredentialsDoNotSurviveAnotherStore() {
        var key by mutableStateOf<Any>("s1")
        rule.setContent { OpendeskTheme { SupportChannelsPage(SpecListState(listOf(conn("sc1")), loaded = true), providers, true, actions, key) } }
        rule.onNodeWithTag("support-rename-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("support-rename-bot_token").performTextInput("typed-in-A")
        key = "s2"; rule.waitForIdle()
        rule.onNodeWithTag("support-rename-bot_token").assertDoesNotExist()
    }

    @Test fun theWebhookAddressIsPlainTextOnlyWhenTheProviderNeedsItPasted() {
        page(listOf(conn("sc1"), conn("sc2", "tgco")))
        rule.onNodeWithTag("support-url-sc1").assertDoesNotExist()
        rule.onNodeWithTag("support-url-sc2").assertIsDisplayed()
        rule.onNodeWithTag("support-url-copy-sc2").performClick()
        assertEquals(listOf("copy:https://api.test/hooks/tgco/sc2"), log)
    }

    @Test fun testAndDisconnectAreTheStoresCallsAndDisconnectAsksFirst() {
        page(listOf(conn("sc1")))
        rule.onNodeWithTag("support-test-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("support-delete-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Tickets stop being mirrored to it", substring = true).assertIsDisplayed()
        assertEquals(listOf("test:sc1"), log)
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertTrue(log.contains("delete:sc1"))
    }

    @Test fun hostileNamesAreShownAsPlainText() {
        page(listOf(conn("sc1", name = "Hel\u202Epdesk\u200B")))
        rule.onNodeWithText("Helpdesk", substring = true).assertExists()
        rule.onAllNodesWithText("\u202E", substring = true).assertCountEquals(0)
    }

    // ---- B: the rename form belongs to the connection it was opened for ----
    @Test fun switchingTheRenameTargetDropsWhatWasTypedAndSeedsTheNewName() {
        page(listOf(conn("sc1", name = "First channel"), conn("sc2", name = "Second channel")))
        rule.onNodeWithTag("support-rename-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("support-rename-bot_token").performTextInput("token-of-sc1")
        rule.onNodeWithTag("support-rename-sc2").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("support-rename-bot_token").assertTextEquals("Bot token", "")
        rule.onNodeWithTag("support-rename-name").assertTextEquals("Name", "Second channel")
        rule.onNodeWithTag("support-rename-bot_token").performTextInput("tok2")
        rule.onNodeWithTag("support-rename-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("rename:sc2:Second channel:bot_token=tok2"), log)
    }

    // ---- F ----
    @Test fun aSecondTapOnSaveWhileItRunsDoesNothing() {
        val gate = kotlinx.coroutines.CompletableDeferred<String?>()
        var renames = 0
        val slow = SupportChannelActions({ _, _, _ -> renames++; gate.await() }, { null }, { null }, {}, {})
        rule.setContent { OpendeskTheme { SupportChannelsPage(SpecListState(listOf(conn("sc1")), loaded = true), providers, true, slow, "s1") } }
        rule.onNodeWithTag("support-rename-sc1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("support-rename-bot_token").performTextInput("t")
        rule.onNodeWithTag("support-rename-save").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("support-rename-save").performClick(); rule.waitForIdle()
        assertEquals(1, renames)
        gate.complete(null); rule.waitForIdle()
    }
}
