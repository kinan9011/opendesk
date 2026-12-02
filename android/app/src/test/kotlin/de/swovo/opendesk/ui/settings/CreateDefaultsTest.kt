package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.stores.settings.InboxServer
import de.swovo.opendesk.core.stores.settings.LabelsStore
import de.swovo.opendesk.core.stores.settings.StoreTestBase
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every create page saved with its defaults untouched, through the real store and the model server: what the form draws is what the POST carries (M1, lesson 41).
 * The model server makes what the Go handlers make of a key that is left out, so a form that draws one thing and omits the key would show up as a difference here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class CreateDefaultsTest : StoreTestBase() {
    @get:Rule val rule = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = InboxServer(desk)
    private val gate = Gate { Role.Admin }
    private fun actions(store: SpecListStore) = ListActions(
        open = { store.open(it) }, close = store::close, save = { store.save(it) }, change = { id, e -> store.change(id, e) }, delete = { store.delete(it) }, move = { _, _ -> null },
    )
    private fun postedBody() = Json.parseToJsonElement(server.writes.single().substringAfter(" ").substringAfter(" ")).jsonObject
    private fun save(tag: String) { rule.waitForIdle(); rule.onNodeWithTag(tag).assertIsEnabled().performClick(); desk.await { server.writes.isNotEmpty() } }

    @Test fun aNewSlaPolicyIsShownOnAndSavedOn() {
        val store = SpecListStore(desk.client, bound, gate, scope, InboxSpecs.sla)
        runBlocking { store.load() }; store.open(null)
        rule.setContent { OpendeskTheme { val s by store.state.collectAsState(); SlaPage(s, emptyList(), true, actions(store)) } }
        rule.onNodeWithTag("sla-form-enabled").assertIsOn()
        rule.onNodeWithTag("sla-form-name").performTextInput("Std")
        rule.onNodeWithTag("sla-form-first_response_minutes").performTextInput("30")
        rule.onNodeWithTag("sla-form-resolution_minutes").performTextInput("60")
        save("sla-form-save")
        assertEquals(Json.parseToJsonElement("""{"name":"Std","first_response_minutes":30,"resolution_minutes":60,"enabled":true}""").jsonObject, postedBody())
        assertEquals("and the policy is on, as it was drawn", "true", server.sla.values.single()["enabled"].toString())
    }

    // Round 2 E (NIT-9): the switch is the person's: turned off on a new form, the POST says off.
    @Test fun aNewSlaPolicyTurnedOffIsSavedOff() {
        val store = SpecListStore(desk.client, bound, gate, scope, InboxSpecs.sla)
        runBlocking { store.load() }; store.open(null)
        rule.setContent { OpendeskTheme { val s by store.state.collectAsState(); SlaPage(s, emptyList(), true, actions(store)) } }
        rule.onNodeWithTag("sla-form-enabled").assertIsOn().performClick()
        rule.onNodeWithTag("sla-form-enabled").assertIsOff()
        rule.onNodeWithTag("sla-form-name").performTextInput("Quiet")
        rule.onNodeWithTag("sla-form-first_response_minutes").performTextInput("30")
        rule.onNodeWithTag("sla-form-resolution_minutes").performTextInput("60")
        save("sla-form-save")
        assertEquals(Json.parseToJsonElement("""{"name":"Quiet","first_response_minutes":30,"resolution_minutes":60,"enabled":false}""").jsonObject, postedBody())
        assertEquals("and the policy is off, as it was drawn", "false", server.sla.values.single()["enabled"].toString())
    }

    @Test fun aNewLabelIsShownAndSavedAsApplyingToEverything() {
        val labels = LabelsStore(desk.client, bound, gate, scope)
        runBlocking { labels.load() }; labels.tags.open(null)
        rule.setContent { OpendeskTheme { val t by labels.tags.state.collectAsState(); val g by labels.groups.state.collectAsState(); LabelsPage(t, g, true, actions(labels.tags), actions(labels.groups), { _, _ -> null }) } }
        rule.onNodeWithTag("label-form-applies_to-tickets").assertIsDisplayedOnCompat()
        rule.onNodeWithTag("label-form-name").performTextInput("Bug")
        save("label-form-save")
        assertEquals(Json.parseToJsonElement("""{"name":"Bug","applies_to":["tickets","contacts","companies"]}""").jsonObject, postedBody())
    }

    // Round 2 E (NIT-6): a new label draws "Automatic" for the colour the server will pick, and leaving it sends no colour; a chosen colour can be given up again.
    @Test fun aNewLabelOffersAutomaticAndSendsNoColourUntilOneIsChosen() {
        val labels = LabelsStore(desk.client, bound, gate, scope)
        runBlocking { labels.load() }; labels.tags.open(null)
        rule.setContent { OpendeskTheme { val t by labels.tags.state.collectAsState(); val g by labels.groups.state.collectAsState(); LabelsPage(t, g, true, actions(labels.tags), actions(labels.groups), { _, _ -> null }) } }
        rule.onNodeWithTag("label-form-color-auto").assertExists()
        rule.onNodeWithTag("label-form-name").performTextInput("Bug")
        rule.onNodeWithTag("label-form-color-teal").performClick()
        rule.onNodeWithTag("label-form-color-auto").performClick()
        save("label-form-save")
        assertEquals(Json.parseToJsonElement("""{"name":"Bug","applies_to":["tickets","contacts","companies"]}""").jsonObject, postedBody())
    }

    @Test fun aNewLabelWithAChosenColourSendsIt() {
        val labels = LabelsStore(desk.client, bound, gate, scope)
        runBlocking { labels.load() }; labels.tags.open(null)
        rule.setContent { OpendeskTheme { val t by labels.tags.state.collectAsState(); val g by labels.groups.state.collectAsState(); LabelsPage(t, g, true, actions(labels.tags), actions(labels.groups), { _, _ -> null }) } }
        rule.onNodeWithTag("label-form-name").performTextInput("Bug")
        rule.onNodeWithTag("label-form-color-teal").performClick()
        save("label-form-save")
        assertEquals("teal", postedBody()["color"]!!.toString().trim('"'))
    }

    @Test fun aNewGroupIsSavedWithItsName() {
        val labels = LabelsStore(desk.client, bound, gate, scope)
        runBlocking { labels.load() }; labels.groups.open(null)
        rule.setContent { OpendeskTheme { val t by labels.tags.state.collectAsState(); val g by labels.groups.state.collectAsState(); LabelsPage(t, g, true, actions(labels.tags), actions(labels.groups), { _, _ -> null }) } }
        rule.onNodeWithTag("group-form-name").performTextInput("Area")
        save("group-form-save")
        assertEquals(Json.parseToJsonElement("""{"name":"Area"}""").jsonObject, postedBody())
    }

    @Test fun aNewCustomFieldIsSavedWithItsEntityNameAndType() {
        val store = SpecListStore(desk.client, bound, gate, scope, InboxSpecs.fields("ticket"))
        runBlocking { store.load() }; store.open(null)
        rule.setContent { OpendeskTheme { val s by store.state.collectAsState(); CustomFieldsPage("ticket", { }, s, true, actions(store)) } }
        rule.onNodeWithTag("field-form-name").performTextInput("Plan")
        rule.onNodeWithTag("field-form-type-text").performClick()
        save("field-form-save")
        assertEquals(Json.parseToJsonElement("""{"entity":"ticket","name":"Plan","type":"text"}""").jsonObject, postedBody())
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertIsDisplayedOnCompat() = this.assertExists()
