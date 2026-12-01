package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class RoutingRulePagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun r(id: String, name: String = "Refunds", on: Boolean = true, conditions: String = """[{"field":"subject","op":"contains","value":"refund"}]""") =
        obj("""{"id":"$id","name":"$name","enabled":$on,"match":"all","team_id":"t1","run_count":3,"conditions":$conditions}""")
    private val actions = ListActions({ log += "open:$it" }, { log += "close" }, { null }, { id, e -> log += "change:$id:${e.entries.joinToString { (k, v) -> "$k=$v" }}"; null }, { id -> log += "delete:$id"; null }, { id, by -> log += "move:$id:$by"; null })
    private fun page(items: List<JsonObject>, canWrite: Boolean = true) = rule.setContent {
        OpendeskTheme { RoutingRulesPage(SpecListState(items, loaded = true), listOf("t1" to "Billing team"), canWrite, actions, { log += "web" }, "s1") }
    }

    @Test fun aViewerOrAgentGetsNoControls() {
        page(listOf(r("r1")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("routing-web", "rule-edit-r1", "rule-toggle-r1", "rule-up-r1", "rule-down-r1", "rule-delete-r1")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun noNativeCreateIsOfferedAndTheWebRowOpensTheWeb() {
        page(listOf(r("r1")))
        rule.onNodeWithTag("rule-new").assertDoesNotExist()
        rule.onNodeWithTag("routing-web").performClick()
        assertEquals(listOf("web"), log)
    }

    @Test fun conditionsAreBoundedPlainText() {
        val many = (1..25).joinToString(",", "[", "]") { """{"field":"subject","op":"contains","value":"v$it"}""" }
        assertEquals("at most the server's 20", 20, conditionLines(r("r1", conditions = many)).size)
        page(listOf(r("r1", conditions = """[{"field":"subject","op":"contains","value":"re‮fund<b>x</b>"},{"field":"ai_decide","op":"gt","value":"0.8","question":"Is it\nabout refunds?"}]""")))
        rule.onNodeWithText("Subject contains “refund<b>x</b>”").assertIsDisplayed()
        rule.onNodeWithText("AI decides: Is it about refunds?").assertIsDisplayed()
    }

    @Test fun theSwitchTheMovesAndDeleteAreTheStoresCalls() {
        page(listOf(r("r1"), r("r2", on = false)))
        rule.onNodeWithTag("rule-toggle-r1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("rule-toggle-r2").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("rule-down-r1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("rule-up-r2").performClick(); rule.waitForIdle()
        assertEquals(listOf("change:r1:enabled=Flag(value=false)", "change:r2:enabled=Flag(value=true)", "move:r1:1", "move:r2:-1"), log)
        rule.onNodeWithTag("rule-delete-r1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("The rule “Refunds”", substring = true).assertIsDisplayed()
        assertTrue("nothing is deleted before the confirm", log.none { it.startsWith("delete") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertTrue(log.contains("delete:r1"))
    }

    @Test fun hostileNamesAreShownAsPlainText() {
        page(listOf(r("r1", name = "Ref‮unds​")))
        rule.onNodeWithText("Refunds", substring = true).assertIsDisplayed()
    }

    // ---- N1: a move that cannot happen is not drawn ----
    @Test fun theFirstRuleHasNoMoveUpAndTheLastNoMoveDown() {
        page(listOf(r("r1"), r("r2"), r("r3")))
        rule.onNodeWithTag("rule-up-r1").assertDoesNotExist(); rule.onNodeWithTag("rule-down-r1").assertIsDisplayed()
        rule.onNodeWithTag("rule-up-r2").assertIsDisplayed(); rule.onNodeWithTag("rule-down-r2").assertIsDisplayed()
        rule.onNodeWithTag("rule-up-r3").assertIsDisplayed(); rule.onNodeWithTag("rule-down-r3").assertDoesNotExist()
    }

    @Test fun aSingleRuleCanMoveNowhere() {
        page(listOf(r("r1")))
        rule.onNodeWithTag("rule-up-r1").assertDoesNotExist(); rule.onNodeWithTag("rule-down-r1").assertDoesNotExist()
    }
}
