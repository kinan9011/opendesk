package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.agent.AgentSpecs
import de.swovo.opendesk.core.stores.settings.agent.ModelsState
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class BehaviourPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val features = obj("""{"enabled":true,"widget_answers":false,"widget_model":"","widget_max_replies":20,"widget_blocked_topics":[],"widget_monthly_cap_usd":0.0,"widget_collect_email":true}""")
    private val models = ModelsState(loaded = true, items = listOf("fast-1" to "Fast one", "big-2" to "Big two"))
    private fun page(
        state: SpecSingletonState = SpecSingletonState(features, 1, loaded = true, available = true), m: ModelsState = models, canWrite: Boolean = true,
        mailboxes: Boolean = true,
    ) = rule.setContent {
        val spec = AgentSpecs.behaviourPage { m.items.map { it.first } }
        OpendeskTheme {
            BehaviourPage(state, m, spec, canWrite, { e, g -> log += "save:g$g:" + e.entries.joinToString { (k, v) -> "$k=$v" }; null }, { log += "reload" }, if (mailboxes) ({ log += "mailboxes" }) else null, { log += "ai" })
        }
    }

    @Test fun fourDifferentStatesHaveFourDifferentLines() {
        page(SpecSingletonState(null, 0, loaded = true, error = "Couldn't reach the server."))
        rule.onNodeWithTag("behaviour-error").assertIsDisplayed()
        for (t in listOf("behaviour-unavailable", "behaviour-workspace-off", "read-only-note", "bhv-form-save")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun aServerWithoutAiSaysSoAndOffersNoControls() {
        page(SpecSingletonState(features, 1, loaded = true, available = false))
        rule.onNodeWithTag("behaviour-unavailable").assertIsDisplayed()
        for (t in listOf("behaviour-error", "behaviour-workspace-off", "bhv-form-save")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun aWorkspaceThatTurnedAiOffSaysSoAndStaysEditable() {
        page(SpecSingletonState(JsonObject(features + ("enabled" to kotlinx.serialization.json.JsonPrimitive(false))), 1, loaded = true, available = true))
        rule.onNodeWithTag("behaviour-workspace-off").assertIsDisplayed()
        rule.onNodeWithTag("behaviour-unavailable").assertDoesNotExist()
        rule.onNodeWithTag("bhv-form-widget_answers").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("bhv-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("save:g1:widget_answers=Flag(value=true)"), log)
        rule.onNodeWithTag("behaviour-open-ai").performClick()
        assertEquals("ai", log.last())
    }

    @Test fun aViewerGetsANoteAndNoControls() {
        page(canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("bhv-form-save", "behaviour-error", "behaviour-unavailable")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun aFailedConfigReadOffersARetryAndNeverSaysAiIsOff() {
        page(SpecSingletonState(null, 0, loaded = true, error = "boom"))
        rule.onNodeWithTag("behaviour-retry").performClick()
        assertEquals(listOf("reload"), log)
        rule.onNodeWithTag("behaviour-unavailable").assertDoesNotExist()
    }

    @Test fun theModelPickerOffersTheDefaultAndEachModelAndSendsTheChoice() {
        page()
        rule.onNodeWithTag("bhv-form-widget_model-").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("bhv-form-widget_model-fast-1").assertIsDisplayed()
        rule.onNodeWithTag("behaviour-models-error").assertDoesNotExist()
        rule.onNodeWithTag("bhv-form-widget_model-big-2").performScrollTo().performClick(); rule.waitForIdle()
        rule.onNodeWithTag("bhv-form-save").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("save:g1:widget_model=Pick(value=big-2)"), log)
    }

    @Test fun aFailedModelsReadSaysSoAndOffersNoPickerNotADefault() {
        page(m = ModelsState(loaded = true, error = "boom"))
        rule.onNodeWithTag("behaviour-models-error").assertIsDisplayed()
        for (t in listOf("bhv-form-widget_model-", "bhv-form-widget_model-big-2")) rule.onNodeWithTag(t).assertDoesNotExist()
    }

    @Test fun theMailboxesRowOpensTheMailboxesPage() {
        page()
        rule.onNodeWithTag("behaviour-mailboxes").performScrollTo().performClick()
        assertEquals(listOf("mailboxes"), log)
    }

    @Test fun noMailboxesRowWhenTheWorkspaceHasNoTickets() {
        page(mailboxes = false)
        rule.onNodeWithTag("behaviour-mailboxes").assertDoesNotExist()
    }
}
