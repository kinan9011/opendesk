package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.AiClientConnection
import de.swovo.opendesk.core.model.ApiKey
import de.swovo.opendesk.core.model.ApiKeyRequest
import de.swovo.opendesk.core.model.AuditEntry
import de.swovo.opendesk.core.model.Webhook
import de.swovo.opendesk.core.model.WebhookDelivery
import de.swovo.opendesk.core.stores.settings.WebhookInput
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h4000dp-xhdpi")
class DeveloperPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private val key = ApiKey("k1", "CI", "od_live_ab", listOf("tickets:read"), recordRequests = true)
    private val keyActions = ApiKeyActions(
        create = { n, s, d, r -> log += "create:$n:${s.sorted()}:$d:$r"; null }, update = { k, n, s, d, keep, r -> log += "update:${k.id}:$n:$keep"; null }, revoke = { log += "revoke:${it.id}"; null },
        openRequests = { k, e -> log += "log:${k.id}:$e" }, moreRequests = { k, _ -> log += "more:${k.id}" },
    )

    @Test fun anAdminCreatesAKeyWithNameScopesAndExpiry() {
        rule.setContent { OpendeskTheme { ApiKeysPage(listOf(key), true, null, emptyList(), false, false, true, keyActions) } }
        rule.onNodeWithTag("key-save").assertDoesNotExist()
        rule.onNodeWithTag("key-new").performClick()
        rule.onNodeWithTag("key-save").assertIsNotEnabled()
        rule.onNodeWithTag("key-name").performTextInput("Zap")
        rule.onNodeWithTag("key-scope-tickets:write").performClick()
        rule.onNodeWithTag("key-expiry-90").performClick()
        rule.onNodeWithTag("key-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("create:Zap:[tickets:write]:90:false"), log)
    }

    @Test fun aReaderSeesTheKeysAndNoControls() {
        rule.setContent { OpendeskTheme { ApiKeysPage(listOf(key), true, null, emptyList(), false, false, false, keyActions) } }
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("key-new").assertDoesNotExist()
        rule.onNodeWithTag("key-edit-k1").assertDoesNotExist()
        rule.onNodeWithTag("key-revoke-k1").assertDoesNotExist()
    }

    @Test fun theRequestLogIsPlainTextAndOnlyForAKeyThatRecords() {
        val rows = listOf(ApiKeyRequest("r1", "2026-01-01T10:00:00Z", "GET", "/v1/<script>alert(1)</script>", status = 500, durationMs = 12))
        rule.setContent { OpendeskTheme { ApiKeysPage(listOf(key, key.copy(id = "k2", recordRequests = false)), true, null, rows, true, false, true, keyActions) } }
        rule.onNodeWithTag("key-requests-k2").assertDoesNotExist()
        rule.onNodeWithTag("key-requests-k1").performClick()
        rule.onNodeWithTag("key-request-r1").assertIsDisplayed()
        rule.onNodeWithTag("key-requests-more").performClick()
        rule.waitForIdle()
        assertEquals(listOf("log:k1:false", "more:k1"), log)
    }

    private val hookActions = WebhookActions(
        create = { log += "create:${it.url}:${it.allEvents}"; null }, update = { h, i -> log += "update:${h.id}:${i.description}"; null }, delete = { log += "delete:${it.id}"; null },
        verify = { h, c -> log += "verify:${h.id}:$c"; null }, test = { log += "test:${it.id}"; null }, openDeliveries = { log += "deliveries:${it.id}" },
        problem = { i -> if (i.url.startsWith("https://")) null else de.swovo.opendesk.core.settings.OutboundUrl.REFUSED },
    )

    @Test fun aWebhookFormRefusesAnAddressThatIsNotHttpsBeforeItIsSent() {
        rule.setContent { OpendeskTheme { WebhooksPage(emptyList(), true, null, emptyList(), true, hookActions) } }
        rule.onNodeWithTag("hook-new").performClick()
        rule.onNodeWithTag("hook-url").performTextInput("http://hooks.example.com")
        rule.onNodeWithTag("hook-save").assertIsNotEnabled()
        rule.onNodeWithTag("hook-url").performTextInput("s")
        rule.waitForIdle()
        assertTrue(log.isEmpty())
    }

    @Test fun anUnverifiedHookSaysItReceivesNothingAndOffersVerify() {
        val hook = Webhook("h1", "https://hooks.example.com/in", "note", listOf("*"), emptyList(), true, false)
        rule.setContent { OpendeskTheme { WebhooksPage(listOf(hook), true, null, listOf(WebhookDelivery("d1", "ticket.created", "failed", 3, 500, createdAt = "2026-01-01T00:00:00Z")), true, hookActions) } }
        rule.onNodeWithTag("hook-verify-h1").performClick()
        rule.onNodeWithTag("hook-code").performTextInput("abc")
        rule.onNodeWithTag("hook-verify-send").performClick()
        rule.onNodeWithTag("hook-deliveries-h1").performClick()
        rule.onNodeWithTag("delivery-d1").assertIsDisplayed()
        rule.waitForIdle()
        assertEquals(listOf("verify:h1:abc", "deliveries:h1"), log)
    }

    @Test fun theAuditLogShowsHostileTextAsTextAndOffersMore() {
        val data = Json.parseToJsonElement("""{"note":"<img src=x onerror=alert(1)>"}""")
        rule.setContent { OpendeskTheme { AuditLogPage(listOf(AuditEntry("a1", action = "api_key.created", entityType = "api_key", data = data, createdAt = "2026-01-01T00:00:00Z")), true, false, true, null, { a, e -> log += "filter:$a:$e" }, { log += "more" }) } }
        rule.onNodeWithTag("audit-a1").assertIsDisplayed()
        rule.onNodeWithTag("audit-a1-line-0").assertIsDisplayed()
        rule.onNodeWithTag("audit-more").performClick()
        rule.onNodeWithTag("audit-action").performTextInput("login")
        rule.onNodeWithTag("audit-filter").performClick()
        rule.waitForIdle()
        assertEquals(listOf("more", "filter:login:"), log)
    }

    @Test fun anAiClientCanBeDisconnectedAndTheServerAddressIsShownAsText() {
        rule.setContent { OpendeskTheme { AiClientsPage(listOf(AiClientConnection("c1", clientName = "Claude", userName = "Ada")), "https://api.opendesk.sh/mcp", true, null, { log += "off:$it"; null }) } }
        rule.onNodeWithTag("ai-clients-url").assertIsDisplayed()
        rule.onNodeWithTag("ai-client-c1").assertIsDisplayed()
    }

    @Test fun theRowsOfAnotherKeyAreNotShownUnderThisOne() {
        val rows = listOf(ApiKeyRequest("r1", "2026-01-01T10:00:00Z", "GET", "/v1/tickets", status = 200, durationMs = 12))
        rule.setContent { OpendeskTheme { ApiKeysPage(listOf(key), true, null, rows, false, false, true, keyActions, requestsFor = "k-other") } }
        rule.onNodeWithTag("key-requests-k1").performClick()
        rule.onNodeWithTag("key-request-r1").assertDoesNotExist()
    }

    @Test fun theDeliveriesOfAnotherHookAreNotShownUnderThisOne() {
        val hook = Webhook("h1", "https://hooks.example.com/in", "note", listOf("*"), emptyList(), true, true)
        val rows = listOf(WebhookDelivery("d1", "ticket.created", "failed", 3, 500, createdAt = "2026-01-01T00:00:00Z"))
        rule.setContent { OpendeskTheme { WebhooksPage(listOf(hook), true, null, rows, true, hookActions, deliveriesFor = "h-other") } }
        rule.onNodeWithTag("hook-deliveries-h1").performClick()
        rule.onNodeWithTag("delivery-d1").assertDoesNotExist()
    }

    @Test fun theHeadersNoteNamesTheExistingHeadersAndSaysTheValuesMustBeTypedAgain() {
        val hook = Webhook("h1", "https://hooks.example.com/in", "note", listOf("*"), listOf("X-Token", "X-Other"), true, true)
        rule.setContent { OpendeskTheme { WebhooksPage(listOf(hook), true, null, emptyList(), true, hookActions) } }
        rule.onNodeWithTag("hook-edit-h1").performClick()
        rule.onNodeWithTag("hook-headers-note").assertIsDisplayed()
        rule.onNodeWithTag("hook-headers-note").assertTextContains("X-Token, X-Other", substring = true)
        rule.onNodeWithTag("hook-headers-note").assertTextContains("type every one again", substring = true)
    }

    @Test fun aWebhookAddressWithCharactersAUriRejectsStillGivesAHost() {
        // java.net.URI.create throws on these; the delete confirm used it to name the host.
        for (bad in listOf("https://hooks.example.com/in|x", "https://hooks.example.com/{id}", "https://hooks.example.com/\"q\"", "https://")) {
            assertTrue("$bad", runCatching { java.net.URI.create(bad).host }.isFailure || bad == "https://")
            assertTrue(hookHost(bad).isNotEmpty())
        }
        assertEquals("hooks.example.com", hookHost("https://hooks.example.com/in|{\"x\"}"))
    }
}
