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
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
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
@Config(sdk = [35], qualifiers = "w400dp-h4000dp-xhdpi")
class InboxPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val billing = obj("""{"id":"t1","name":"Billing","color":"gray","description":"","group_id":"g1","position":0,"archived":false,"applies_to":["tickets"],"usage":{"tickets":3,"contacts":1,"companies":0}}""")
    private val area = obj("""{"id":"g1","name":"Area","color":null,"exclusive":false,"position":0,"tag_count":1}""")
    private fun actions(prefix: String) = ListActions(
        open = { log += "$prefix:open:$it" }, close = { log += "$prefix:close" }, save = { log += "$prefix:save:${it.entries.sortedBy { e -> e.key }.joinToString { (k, v) -> "$k=$v" }}"; null },
        change = { id, e -> log += "$prefix:change:$id:${e.entries.joinToString { (k, v) -> "$k=$v" }}"; null }, delete = { log += "$prefix:delete:$it"; null }, move = { id, by -> log += "$prefix:move:$id:$by"; null },
    )
    private fun page(tags: SpecListState = SpecListState(listOf(billing), loaded = true), groups: SpecListState = SpecListState(listOf(area), loaded = true), canWrite: Boolean = true) = rule.setContent {
        OpendeskTheme { LabelsPage(tags, groups, canWrite, actions("tag"), actions("group"), merge = { s, i -> log += "merge:$s:$i"; null }) }
    }

    @Test fun aViewerSeesTheNoteAndNoControls() {
        page(canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (tag in listOf("label-new", "label-edit-t1", "label-archive-t1", "label-delete-t1", "group-new", "group-edit-g1")) rule.onNodeWithTag(tag).assertDoesNotExist()
        rule.onNodeWithTag("label-t1").assertIsDisplayed()
    }

    @Test fun anAdminCreatesALabelThroughTheForm() {
        page(SpecListState(listOf(billing), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("label-form-save").assertIsNotEnabled()
        rule.onNodeWithTag("label-form-name").performTextInput("Bug")
        rule.onNodeWithTag("label-form-color-teal").performClick()
        rule.onNodeWithTag("label-form-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("tag:save:applies_to=Multi(values=[tickets, contacts, companies]), color=Pick(value=teal), name=Text(value=Bug)"), log)
    }

    @Test fun aLabelThatExistsHasNoAutomaticColour() {
        page(SpecListState(listOf(billing), loaded = true, open = OpenRecord("t1", 1, billing)))
        rule.onNodeWithTag("label-form-color-teal").assertExists(); rule.onNodeWithTag("label-form-color-auto").assertDoesNotExist()
    }

    @Test fun theFormRefusesAWrongLabelNameBeforeItIsSent() {
        page(SpecListState(listOf(billing), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("label-form-name").performTextInput("Bad@name")
        rule.onNodeWithTag("label-form-save").assertIsNotEnabled()
    }

    @Test fun anEditSendsNothingUntilSomethingChangesAndOnlyThat() {
        page(SpecListState(listOf(billing), loaded = true, open = OpenRecord("t1", 1, billing)))
        rule.onNodeWithTag("label-form-save").assertIsNotEnabled()
        rule.onNodeWithTag("label-form-archived").performClick()
        rule.onNodeWithTag("label-form-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("tag:save:archived=Flag(value=true)"), log)
    }

    @Test fun aFieldTheRoleCannotWriteIsNotAnInput() {
        page(SpecListState(listOf(billing), loaded = true, open = OpenRecord("t1", 1, billing)), canWrite = false)
        rule.onNodeWithTag("label-form-name").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))
        rule.onNodeWithTag("label-form-save").assertDoesNotExist()
        rule.onNodeWithTag("label-form-cancel").assertTextEquals("Close")
    }

    @Test fun aFormFollowsTheStoreWhenTheRecordArrivesLate() {
        var tags by mutableStateOf(SpecListState(listOf(billing), loaded = true, open = OpenRecord("t1", 1, billing)))
        rule.setContent { OpendeskTheme { LabelsPage(tags, SpecListState(loaded = true), true, actions("tag"), actions("group"), { _, _ -> null }) } }
        rule.onNodeWithTag("label-form-name").assertTextContains("Billing")
        val renamed = obj("""{"id":"t1","name":"Invoices","color":"gray","description":"","group_id":null,"position":0,"archived":false,"applies_to":["tickets"],"usage":{"tickets":3,"contacts":1,"companies":0}}""")
        tags = SpecListState(listOf(renamed), loaded = true, open = OpenRecord("t1", 2, renamed)) // the store read it again
        rule.waitForIdle()
        rule.onNodeWithTag("label-form-name").assertTextContains("Invoices")
    }

    @Test fun hostileNamesAreShownAsPlainText() {
        val hostile = obj("""{"id":"t2","name":"A‮B\u0007C","color":"gray","group_id":null,"position":1,"archived":false,"usage":{"tickets":0,"contacts":0,"companies":0}}""")
        page(SpecListState(listOf(hostile), loaded = true))
        rule.onNodeWithTag("label-t2").assertIsDisplayed()
        rule.onNodeWithText("AB C").assertIsDisplayed()
        rule.onNodeWithText("A\u202EB\u0007C").assertDoesNotExist()
    }

    @Test fun deletingAsksWhatGoesAndOnlyThenSends() {
        page()
        rule.onNodeWithTag("label-delete-t1").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.onNodeWithTag("confirm-plan-line-1").assertTextContains("3 tickets", substring = true)
        assertTrue(log.isEmpty())
        rule.onNodeWithTag("confirm-plan-ok").performClick()
        rule.waitForIdle()
        assertEquals(listOf("tag:delete:t1"), log)
    }

    @Test fun mergingPicksTheTargetThenConfirmsWithTheUsage() {
        val other = obj("""{"id":"t2","name":"Invoices","color":"gray","group_id":null,"position":1,"archived":false,"usage":{"tickets":0,"contacts":0,"companies":0}}""")
        page(SpecListState(listOf(billing, other), loaded = true))
        rule.onNodeWithTag("label-merge-t1").performClick()
        rule.onNodeWithTag("merge-picker").assertIsDisplayed()
        rule.onNodeWithTag("merge-into-t2").performClick()
        rule.onNodeWithTag("confirm-plan-line-1").assertTextContains("3 tickets", substring = true)
        rule.onNodeWithTag("confirm-plan-ok").performClick()
        rule.waitForIdle()
        assertEquals(listOf("merge:t1:t2"), log)
    }

    @Test fun moveAndArchiveAreTheStoresOwnCalls() {
        page()
        rule.onNodeWithTag("label-up-t1").performClick(); rule.onNodeWithTag("label-archive-t1").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf("tag:move:t1:-1", "tag:change:t1:archived=Flag(value=true)"), log)
    }

    @Test fun archivedLabelsAreHiddenUntilAsked() {
        val old = obj("""{"id":"t3","name":"Old","color":"gray","group_id":null,"position":2,"archived":true,"usage":{"tickets":0,"contacts":0,"companies":0}}""")
        page(SpecListState(listOf(billing, old), loaded = true))
        rule.onNodeWithTag("label-t3").assertDoesNotExist()
        rule.onNodeWithTag("labels-archived-toggle").performClick()
        rule.onNodeWithTag("label-t3").assertIsDisplayed()
    }

    @Test fun anEmptyListSaysSo() {
        page(SpecListState(emptyList(), loaded = true), SpecListState(emptyList(), loaded = true))
        rule.onNodeWithTag("labels-empty").assertIsDisplayed(); rule.onNodeWithTag("groups-empty").assertIsDisplayed()
    }

    @Test fun theLabelFormOffersTheGroupsByName() {
        page(SpecListState(listOf(billing), loaded = true, open = OpenRecord("t1", 1, billing)))
        rule.onNodeWithTag("label-form-group_id-g1").assertTextContains("Area")
        assertEquals(InboxSpecs.scopes, InboxSpecs.tagPage.edit.filterIsInstance<de.swovo.opendesk.core.settings.spec.MultiField>().single().options)
        rule.onNodeWithTag("label-form-group_id-none").performClick()
        rule.onNodeWithTag("label-form-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("tag:save:group_id=Pick(value=null)"), log)
    }

    // ---- custom fields ----
    private val tier = obj("""{"id":"f1","entity":"ticket","key":"tier","name":"Tier","type":"select","options":[{"id":"gold","label":"Gold","color":"amber"}],"required_on_solve":true,"description":"","position":0,"archived":false}""")
    private val note = obj("""{"id":"f2","entity":"ticket","key":"note","name":"Note","type":"text","options":[],"required_on_solve":false,"description":"","position":1,"archived":false}""")
    private fun fields(state: SpecListState, canWrite: Boolean = true, entity: String = "ticket") = rule.setContent {
        OpendeskTheme { CustomFieldsPage(entity, { log += "tab:$it" }, state, canWrite, actions("field")) }
    }

    @Test fun theFieldTabsAreTheThreeEntities() {
        fields(SpecListState(listOf(tier, note), loaded = true))
        rule.onNodeWithTag("fields-tab-contact").performClick(); rule.onNodeWithTag("fields-tab-company").performClick()
        assertEquals(listOf("tab:contact", "tab:company"), log)
        rule.onNodeWithTag("field-f1").assertIsDisplayed()
    }

    @Test fun aViewerSeesTheFieldsAndNoControls() {
        fields(SpecListState(listOf(tier), loaded = true), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (tag in listOf("field-new", "field-edit-f1", "field-delete-f1", "field-up-f1")) rule.onNodeWithTag(tag).assertDoesNotExist()
    }

    @Test fun theOptionsEditorIsDrawnForSelectFieldsOnly() {
        fields(SpecListState(listOf(tier, note), loaded = true, open = OpenRecord("f2", 1, note)))
        rule.onNodeWithTag("option-add").assertDoesNotExist()
    }

    @Test fun editingASelectFieldKeepsOptionIdsAndSendsTheWholeList() {
        fields(SpecListState(listOf(tier), loaded = true, open = OpenRecord("f1", 1, tier)))
        rule.onNodeWithTag("option-label-0").performTextInput("en")
        rule.onNodeWithTag("option-add").performClick()
        rule.onNodeWithTag("option-label-1").performTextInput("Silver")
        rule.onNodeWithTag("field-form-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(1, log.size)
        assertTrue(log.single().startsWith("field:save:options=Records(items=[{\"id\":\"gold\",\"label\":\"Golden\",\"color\":\"amber\"}, {\"label\":\"Silver\"}])") || log.single().contains("\"id\":\"gold\""))
        assertTrue("the new option has no id: the server makes one", !log.single().contains("\"label\":\"Silver\",\"id\""))
    }

    @Test fun anOptionWithoutANameStopsTheSave() {
        fields(SpecListState(listOf(tier), loaded = true, open = OpenRecord("f1", 1, tier)))
        rule.onNodeWithTag("option-add").performClick()
        rule.onNodeWithTag("field-form-save").assertIsNotEnabled()
    }

    @Test fun theTypeIsChosenOnCreateAndIsOnlyShownAfter() {
        fields(SpecListState(listOf(tier), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("field-form-type-select").performClick()
        rule.onNodeWithTag("option-add").assertIsDisplayed()
        rule.onNodeWithTag("field-form-name").performTextInput("Region")
        rule.onNodeWithTag("field-form-save").assertIsEnabled()
        rule.waitForIdle()
    }

    @Test fun editingAnExistingFieldShowsItsTypeAsAReadOnlyRow() {
        fields(SpecListState(listOf(note), loaded = true, open = OpenRecord("f2", 1, note)))
        rule.onNodeWithTag("field-form-type").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.SetText))
        rule.onNodeWithTag("field-form-type-text").assertDoesNotExist()
    }

    @Test fun deletingAFieldAsksWhatGoes() {
        fields(SpecListState(listOf(tier), loaded = true))
        rule.onNodeWithTag("field-delete-f1").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.onNodeWithTag("confirm-plan-line-1").assertTextContains("every record", substring = true)
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("field:delete:f1"), log)
    }

    // ---- SLA policies ----
    private val sla1 = obj("""{"id":"s1","name":"Urgent","priority":"urgent","first_response_minutes":30,"resolution_minutes":1440,"business_hours":true,"enabled":true,"position":0,"team_id":"team1"}""")
    private fun slas(state: SpecListState, canWrite: Boolean = true) = rule.setContent { OpendeskTheme { SlaPage(state, listOf("team1" to "Support"), canWrite, actions("sla")) } }

    @Test fun minutesAreShownInWords() {
        assertEquals("45 min", minutesInWords(45)); assertEquals("1 h", minutesInWords(60)); assertEquals("1 h 30 min", minutesInWords(90)); assertEquals("1 d", minutesInWords(1440)); assertEquals("3 d", minutesInWords(4320)); assertEquals("25 h 1 min", minutesInWords(1501))
    }

    @Test fun aPolicyRowSaysWhatItPromises() {
        slas(SpecListState(listOf(sla1), loaded = true))
        rule.onNodeWithTag("sla-s1").assertIsDisplayed()
        rule.onNodeWithText("Priority: urgent · Support · first reply 30 min · resolved 1 d · business hours", substring = true).assertIsDisplayed()
    }

    @Test fun aNewPolicyNeedsANameAndBothTimes() {
        slas(SpecListState(listOf(sla1), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("sla-form-save").assertIsNotEnabled()
        rule.onNodeWithTag("sla-form-name").performTextInput("Std")
        rule.onNodeWithTag("sla-form-first_response_minutes").performTextInput("30")
        rule.onNodeWithTag("sla-form-save").assertIsNotEnabled()
        rule.onNodeWithTag("sla-form-resolution_minutes").performTextInput("0")
        rule.onNodeWithTag("sla-form-save").assertIsNotEnabled()
        rule.onNodeWithTag("sla-form-resolution_minutes").performTextInput("60")
        rule.onNodeWithTag("sla-form-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("sla:save:enabled=Flag(value=true), first_response_minutes=Whole(value=30), name=Text(value=Std), resolution_minutes=Whole(value=60)"), log)
    }

    @Test fun theMinutesBoxTakesDigitsOnly() /* typed at the start of 30: "1x2" keeps 12 */ {
        slas(SpecListState(listOf(sla1), loaded = true, open = OpenRecord("s1", 1, sla1)))
        rule.onNodeWithTag("sla-form-first_response_minutes").performTextInput("1x2")
        rule.onNodeWithTag("sla-form-save").assertIsEnabled().performClick(); rule.waitForIdle()
        assertEquals(listOf("sla:save:first_response_minutes=Whole(value=1230)"), log)
    }

    @Test fun thePrioritySwitchAndTeamAreChoicesWithNone() {
        slas(SpecListState(listOf(sla1), loaded = true, open = OpenRecord("s1", 1, sla1)))
        rule.onNodeWithTag("sla-form-priority-none").performClick()
        rule.onNodeWithTag("sla-form-team_id-none").performClick()
        rule.onNodeWithTag("sla-form-save").performClick(); rule.waitForIdle()
        assertEquals(listOf("sla:save:priority=Pick(value=null), team_id=Pick(value=null)"), log)
    }

    @Test fun aPolicyCanBeTurnedOffAndDeletedAfterAsking() {
        slas(SpecListState(listOf(sla1), loaded = true))
        rule.onNodeWithTag("sla-toggle-s1").performClick()
        rule.onNodeWithTag("sla-delete-s1").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("sla:change:s1:enabled=Flag(value=false)", "sla:delete:s1"), log)
    }

    @Test fun anAgentSeesNoPolicyControls() {
        slas(SpecListState(listOf(sla1), loaded = true), canWrite = false)
        for (tag in listOf("sla-new", "sla-edit-s1", "sla-toggle-s1", "sla-delete-s1")) rule.onNodeWithTag(tag).assertDoesNotExist()
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
    }

    // S5: what the page hands the store as the run a label moves in: its group, and only what is shown.
    @Test fun aLabelMovesAmongTheLabelsOfItsGroupThatAreShown() {
        val a1 = obj("""{"id":"a1","name":"A1","group_id":"g1","archived":false,"usage":{}}""")
        val a2 = obj("""{"id":"a2","name":"A2","group_id":"g1","archived":true,"usage":{}}""")
        val b1 = obj("""{"id":"b1","name":"B1","group_id":"g2","archived":false,"usage":{}}""")
        val a3 = obj("""{"id":"a3","name":"A3","group_id":"g1","archived":false,"usage":{}}""")
        var run: ((JsonObject) -> Boolean)? = null
        val tagActions = ListActions({ }, { }, { null }, { _, _ -> null }, { null }, { _, _ -> null }, moveIn = { _, _, within -> run = within; null })
        rule.setContent { OpendeskTheme { LabelsPage(SpecListState(listOf(a1, a2, b1, a3), loaded = true), SpecListState(loaded = true), true, tagActions, actions("group"), { _, _ -> null }) } }
        rule.onNodeWithTag("label-down-a1").performClick(); rule.waitForIdle()
        val within = run!!
        assertTrue(within(a1) && within(a3))
        assertTrue("a hidden archived neighbour is not in the run", !within(a2))
        assertTrue("another group is not in the run", !within(b1))
    }
}
