package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.stores.settings.agent.AgentSpecs
import de.swovo.opendesk.core.stores.settings.agent.BotChoices
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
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
class ProcedurePagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun proc(id: String, name: String = "Refunds", on: Boolean = true, channels: String = """["chat","email"]""", bots: String = "[]", instructions: String = "Ask for the order number.") =
        obj("""{"id":"$id","name":"$name","when":"A customer asks for a refund","instructions":"$instructions","enabled":$on,"channels":$channels,"bot_ids":$bots}""")
    private val bots = BotChoices(loaded = true, items = listOf("b1" to "Ollie", "b2" to "Support"))
    private var gate: CompletableDeferred<Unit>? = null
    private val actions = ListActions(
        { log += "open:$it" }, { log += "close" }, { e -> log += "save:" + e.keys.joinToString(","); gate?.await(); null },
        { id, e -> log += "change:$id:" + e.entries.joinToString { (k, v) -> "$k=$v" }; null }, { id -> log += "delete:$id"; null }, { id, by -> log += "move:$id:$by"; null },
    )
    private fun page(state: SpecListState, b: BotChoices = bots, canWrite: Boolean = true) = rule.setContent { OpendeskTheme { ProceduresPage(state, b, AgentSpecs.procedurePage { b.items.map { it.first } }, canWrite, actions, "s1") } }

    @Test fun aViewerOrAgentGetsNoControls() {
        page(SpecListState(listOf(proc("p1")), loaded = true), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("procedure-new", "procedure-edit-p1", "procedure-toggle-p1", "procedure-delete-p1")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun whereAProcedureAppliesIsInWords() {
        assertEquals("Chat and email", procedureChannels(proc("a")))
        assertEquals("Chat", procedureChannels(proc("a", channels = """["chat"]""")))
        assertEquals("Email", procedureChannels(proc("a", channels = """["email"]""")))
        assertEquals("Only when an automation runs it", procedureChannels(proc("a", channels = "[]")))
        assertEquals("a hostile value is not a channel", "Only when an automation runs it", procedureChannels(proc("a", channels = """["<script>"]""")))
        assertEquals("Every bot", procedureBots(proc("a"), mapOf("b1" to "Ollie")))
        assertEquals("Support", procedureBots(proc("a", bots = """["b2"]"""), mapOf("b2" to "Support")))
        assertEquals("1 bot", procedureBots(proc("a", bots = """["gone"]"""), emptyMap()))
    }

    @Test fun theSwitchTheEditAndTheDeleteAreTheStoresCalls() {
        page(SpecListState(listOf(proc("p1"), proc("p2", on = false)), loaded = true))
        rule.onNodeWithTag("procedure-toggle-p1").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("procedure-toggle-p2").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("procedure-edit-p1").performClick(); rule.waitForIdle()
        assertEquals(listOf("change:p1:enabled=Flag(value=false)", "change:p2:enabled=Flag(value=true)", "open:p1"), log)
        rule.onNodeWithTag("procedure-delete-p1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("“Refunds”", substring = true).assertIsDisplayed()
        assertTrue(log.none { it.startsWith("delete") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertTrue(log.contains("delete:p1"))
    }

    @Test fun hostileNamesAndWhenLinesArePlainText() {
        page(SpecListState(listOf(proc("p1", name = "Re‮f<b>und</b>")), loaded = true))
        rule.onNodeWithText("Ref<b>und</b>", substring = true).assertExists()
    }

    @Test fun aBotsListThatFailedToLoadSaysSoAndOffersNoBotChoices() {
        val record = proc("p1")
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("p1", 1, record)), b = BotChoices(loaded = true, error = "boom"))
        rule.onNodeWithTag("procedures-bots-error").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("proc-form-bot_ids-b1").assertDoesNotExist()
    }

    @Test fun theBotsAreChoicesByName() {
        val record = proc("p1")
        page(SpecListState(listOf(record), loaded = true, open = OpenRecord("p1", 1, record)))
        rule.onNodeWithTag("proc-form-bot_ids-b2").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("proc-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("save:bot_ids"), log)
    }

    @Test fun typedInstructionsDoNotSurviveAnotherProcedure() {
        var state by androidx.compose.runtime.mutableStateOf(SpecListState(listOf(proc("p1"), proc("p2", "Other")), loaded = true, open = OpenRecord("p1", 1, proc("p1"))))
        rule.setContent { OpendeskTheme { ProceduresPage(state, bots, AgentSpecs.procedurePage { listOf("b1", "b2") }, true, actions, "s1") } }
        rule.onNodeWithTag("proc-form-instructions").performScrollTo().performTextInput("secret playbook")
        rule.waitForIdle()
        rule.onNodeWithText("secret playbook", substring = true).assertExists()
        state = SpecListState(listOf(proc("p1"), proc("p2", "Other")), loaded = true, open = OpenRecord("p2", 2, proc("p2", "Other")))
        rule.waitForIdle()
        rule.onNodeWithText("secret playbook", substring = true).assertDoesNotExist()
    }

    @Test fun aSecondTapOnSaveWhileItRunsDoesNothing() {
        gate = CompletableDeferred()
        page(SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("proc-form-name").performScrollTo().performTextInput("Refunds")
        rule.onNodeWithTag("proc-form-when").performScrollTo().performTextInput("A customer asks for a refund")
        rule.onNodeWithTag("proc-form-instructions").performScrollTo().performTextInput("Ask for the order number.")
        rule.onNodeWithTag("proc-form-save").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("proc-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals("only one save was sent", 1, log.count { it.startsWith("save:") })
        runBlocking { gate!!.complete(Unit) }
        rule.waitForIdle()
    }

    @Test fun aNewProcedureStartsFromTheDefaultsItWillSend() {
        page(SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("proc-form-name").performScrollTo().performTextInput("Refunds")
        rule.onNodeWithTag("proc-form-when").performScrollTo().performTextInput("A customer asks for a refund")
        rule.onNodeWithTag("proc-form-instructions").performScrollTo().performTextInput("Ask.")
        rule.onNodeWithTag("proc-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(setOf("enabled", "channels", "bot_ids", "name", "when", "instructions"), log.single { it.startsWith("save:") }.removePrefix("save:").split(',').toSet())
    }

    @Test fun anEmptyListSaysSoOnlyWhenItLoaded() {
        page(SpecListState(emptyList(), loaded = false))
        rule.onNodeWithTag("procedures-empty").assertDoesNotExist()
    }
}
