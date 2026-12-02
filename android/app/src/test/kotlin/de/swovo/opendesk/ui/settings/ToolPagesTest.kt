package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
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
class ToolPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private var answer: String? = null
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun tool(name: String, ro: Boolean = true, enabled: Boolean = ro, policy: String = if (ro) "auto" else "confirm", destructive: Boolean = false, description: String = "Does it", verified: Boolean = false) =
        """{"name":"$name","title":null,"description":"$description","read_only":$ro,"destructive":$destructive,"enabled":$enabled,"policy":"$policy","verified_only":$verified}"""
    private fun server(id: String, name: String = "Linear", status: String = "connected", error: String? = null, enabled: Boolean = true, kind: String = "none", hasSecret: Boolean = false, tools: List<String> = listOf(tool("search"), tool("create_issue", ro = false)), url: String = "https://mcp.example.com/sse") =
        obj("""{"id":"$id","name":"$name","url":"$url","enabled":$enabled,"auth":{"kind":"$kind","has_secret":$hasSecret},"status":"$status","error":${error?.let { "\"$it\"" } ?: "null"},"tools":[${tools.joinToString(",")}]}""")
    private val list = ListActions(
        { log += "open:$it" }, { log += "close" }, { e -> log += "save:" + e.entries.joinToString { (k, v) -> "$k=$v" }; null },
        { id, e -> log += "change:$id:" + e.entries.joinToString { (k, v) -> "$k=$v" }; null }, { id -> log += "delete:$id"; null }, { id, by -> log += "move:$id:$by"; null },
    )
    private val actions = ToolActions(list, { e -> log += "create:" + e.entries.joinToString { (k, v) -> "$k=$v" }; null }, { id -> log += "sync:$id"; answer }, { s, t, e, p, v -> log += "tool:$s:$t:$e:$p:$v"; null }, { log += "web" })
    private fun page(state: SpecListState, canWrite: Boolean = true) = rule.setContent { OpendeskTheme { ToolsPage(state, canWrite, actions, "s1") } }
    private fun items(vararg s: JsonObject) = SpecListState(s.toList(), loaded = true)

    @Test fun aViewerOrAgentGetsNoControlsButCanSeeTheTools() {
        page(items(server("m1")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("tools-new", "tools-web", "tool-server-edit-m1", "tool-server-toggle-m1", "tool-server-sync-m1", "tool-server-delete-m1")) rule.onNodeWithTag(t).assertDoesNotExist()
        rule.onNodeWithTag("tool-server-tools-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("tool-0".let { "tool-m1-0" }).assertIsDisplayed()
        for (t in listOf("tool-enable-m1-0", "tool-policy-m1-0", "tool-verified-m1-0")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun everyStatusHasLocalWordsAndTheServersErrorTextIsNeverShown() {
        page(items(server("a", status = "connected"), server("b", status = "needs_auth"), server("c", status = "error", error = "Couldn't connect to 10.1.2.3 as admin@acme.com"), server("d", status = "<script>")))
        rule.onNodeWithText("Connected", substring = true).assertExists()
        rule.onNodeWithText("Needs sign-in on the web", substring = true).assertExists()
        rule.onNodeWithText("Couldn't connect", substring = true).assertExists()
        rule.onNodeWithText("Unknown", substring = true).assertExists()
        rule.onNodeWithText("10.1.2.3", substring = true).assertDoesNotExist()
        rule.onNodeWithText("admin@acme.com", substring = true).assertDoesNotExist()
    }

    @Test fun aServerThatNeedsSignInOffersTheWebRowAndNothingElseOpensAnything() {
        page(items(server("m1", status = "needs_auth", kind = "oauth")))
        rule.onNodeWithTag("tools-web").performClick()
        assertEquals(listOf("web"), log)
    }

    @Test fun theAddressIsPlainTextAndNotAClick() {
        page(items(server("m1", url = "https://mcp.example.com/sse")))
        rule.onNodeWithText("https://mcp.example.com/sse", substring = true).assertHasNoClickAction()
    }

    @Test fun aSecretBoxIsAPasswordBoxKeyedByTheServerAndNeverShowsASavedSecret() {
        val a = server("m1", kind = "bearer", hasSecret = true); val b = server("m2", "Other", kind = "bearer", hasSecret = true)
        var state by androidx.compose.runtime.mutableStateOf(SpecListState(listOf(a, b), loaded = true, open = OpenRecord("m1", 1, a)))
        rule.setContent { OpendeskTheme { ToolsPage(state, true, actions, "s1") } }
        rule.onNodeWithTag("tool-secret-saved").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("tool-form-auth.token").performScrollTo().performTextInput("typed-secret-1")
        rule.waitForIdle()
        state = SpecListState(listOf(a, b), loaded = true, open = OpenRecord("m2", 2, b))
        rule.waitForIdle()
        rule.onNodeWithText("typed-secret-1", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("tool-form-auth.token").performScrollTo().assertIsDisplayed()
    }

    @Test fun aTypedSecretIsBlankedInTheFormAsItIsSentAndNeverComesBack() {
        val a = server("m1", kind = "bearer", hasSecret = true)
        page(SpecListState(listOf(a), loaded = true, open = OpenRecord("m1", 1, a)))
        rule.onNodeWithTag("tool-form-auth.token").performScrollTo().performTextInput("typed-secret-1")
        rule.onNodeWithTag("tool-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(log.single().contains("auth.token=Text(value=typed-secret-1)"))
        rule.onNodeWithText("typed-secret-1", substring = true).assertDoesNotExist()
    }

    @Test fun aToolSwitchSendsOnlyThatKey() {
        page(items(server("m1")))
        rule.onNodeWithTag("tool-server-tools-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("tool-enable-m1-1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("tool-policy-m1-0").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("tool-verified-m1-0").performClick(); rule.waitForIdle()
        assertEquals(listOf("tool:m1:create_issue:true:null:null", "tool:m1:search:null:confirm:null", "tool:m1:search:null:null:true"), log)
    }

    @Test fun readOnlyAndDestructiveToolsAreSaidSo() {
        page(items(server("m1", tools = listOf(tool("search"), tool("drop", ro = false, destructive = true)))))
        rule.onNodeWithTag("tool-server-tools-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Reads only", substring = true).assertExists()
        rule.onNodeWithText("Can change or delete things", substring = true).assertExists()
    }

    @Test fun hostileToolNamesAndDescriptionsArePlainText() {
        page(items(server("m1", name = "Li‮near<b>x</b>", tools = listOf(tool("search", description = "Find<b>x</b>\\u202E things\\nnow")))))
        rule.onNodeWithText("Linear<b>x</b>", substring = true).assertExists()
        rule.onNodeWithTag("tool-server-tools-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Find<b>x</b> things\nnow", substring = true).assertExists()
    }

    @Test fun aHugeToolListIsBounded() {
        val many = (1..150).map { tool("t$it") }
        assertEquals(100, toolsOf(server("m1", tools = many)).size)
    }

    @Test fun aFailedSyncShowsItsLine() {
        answer = "Couldn't reach the server."
        page(items(server("m1")))
        rule.onNodeWithTag("tool-server-sync-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Couldn't reach the server.").assertIsDisplayed()
    }

    @Test fun deleteConfirmNamesTheServerAndNothingIsDeletedBeforeIt() {
        page(items(server("m1", name = "Linear")))
        rule.onNodeWithTag("tool-server-delete-m1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("“Linear”", substring = true).assertIsDisplayed()
        assertTrue(log.none { it.startsWith("delete") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("delete:m1"), log)
    }

    @Test fun aNewServerSaysItConnectsAndStartsFromSignInNone() {
        page(SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("tool-connect-hint").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("tool-form-name").performScrollTo().performTextInput("Linear")
        rule.onNodeWithTag("tool-form-url").performScrollTo().performTextInput("https://mcp.linear.example/sse")
        rule.onNodeWithTag("tool-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(1, log.size)
        assertTrue(log[0], log[0].startsWith("create:") && log[0].contains("auth.kind=Pick(value=none)"))
    }

    @Test fun aSecondTapOnSaveWhileItConnectsSendsOnce() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = ToolActions(list, { e -> log += "create"; gate.await(); null }, { null }, { _, _, _, _, _ -> null }, {})
        rule.setContent { OpendeskTheme { ToolsPage(SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))), true, slow, "s1") } }
        rule.onNodeWithTag("tool-form-name").performScrollTo().performTextInput("Linear")
        rule.onNodeWithTag("tool-form-url").performScrollTo().performTextInput("https://mcp.linear.example/sse")
        rule.onNodeWithTag("tool-form-save").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("tool-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("create"), log)
        gate.complete(Unit)
        rule.waitForIdle()
    }

    @Test fun anEmptyListSaysSoOnlyWhenItLoaded() {
        page(SpecListState(emptyList(), loaded = false))
        rule.onNodeWithTag("tools-empty").assertDoesNotExist()
    }
}
