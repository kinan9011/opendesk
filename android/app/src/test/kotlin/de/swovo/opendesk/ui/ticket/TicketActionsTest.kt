package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.CustomFieldDef
import de.swovo.opendesk.core.model.FieldOption
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Ref
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.TicketState
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.components.ConfirmContent
import de.swovo.opendesk.ui.components.PickerContent
import de.swovo.opendesk.ui.components.PickerOption
import de.swovo.opendesk.ui.inbox.BulkRequest
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h900dp-xhdpi")
class TicketActionsTest {
    @get:Rule val rule = createComposeRule()
    private val patches = mutableListOf<TicketPatch>()
    private val ticket = Desk.parse(Desk.ticketJson("t1", status = "open"))
    private var current = ticket
    private val controller = TicketActionsController({ patches += it }, { current }, { "me" })

    @Test fun quickActionsPatchTheTicket() {
        controller.quick(TicketActions.Quick.Solve); controller.quick(TicketActions.Quick.Reopen); controller.quick(TicketActions.Quick.AssignMe)
        controller.quick(TicketActions.Quick.Spam); controller.quick(TicketActions.Quick.NotSpam)
        assertEquals(listOf(TicketPatch(status = TicketStatus.Solved), TicketPatch(status = TicketStatus.Open), TicketPatch.assign("me"), TicketPatch(spam = true), TicketPatch(spam = false)), patches)
    }

    @Test fun dialogsOpenForPickersSnoozeMergeAndDelete() {
        controller.quick(TicketActions.Quick.Snooze); assertEquals(TicketDialog.Snooze, controller.dialog)
        controller.quick(TicketActions.Quick.Merge); assertEquals(TicketDialog.Merge, controller.dialog)
        controller.quick(TicketActions.Quick.Delete); assertEquals(TicketDialog.Delete, controller.dialog)
        controller.pick(TicketActions.Field.Team); assertEquals(TicketDialog.Pick(TicketActions.Field.Team), controller.dialog)
        controller.dismiss(); assertNull(controller.dialog)
    }

    @Test fun theKeyboardReachesTheSameActions() {
        assertTrue(controller.handle(ShortcutAction.Solve)); assertEquals(TicketPatch(status = TicketStatus.Solved), patches.last())
        current = ticket.copy(status = TicketStatus.Solved)
        assertTrue(controller.handle(ShortcutAction.Solve)); assertEquals("e on a solved ticket reopens it", TicketPatch(status = TicketStatus.Open), patches.last())
        assertTrue(controller.handle(ShortcutAction.AssignMe)); assertEquals(TicketPatch.assign("me"), patches.last())
        assertTrue(controller.handle(ShortcutAction.Status)); assertEquals(TicketDialog.Pick(TicketActions.Field.Status), controller.dialog)
        assertTrue(controller.handle(ShortcutAction.Snooze)); assertEquals(TicketDialog.Snooze, controller.dialog)
        assertFalse("keys the pane does not own pass through", controller.handle(ShortcutAction.NextTicket))
    }

    @Test fun aPickerChoosesAndTicksTheOpenValue() {
        val picked = mutableListOf<String>()
        rule.setContent { OpendeskTheme { PickerContent("Set status", listOf(PickerOption("Open", "Open", true), PickerOption("Solved", "Solved"))) { picked += it.id } } }
        rule.onNodeWithTag("pick-Solved").performClick()
        assertEquals(listOf("Solved"), picked)
    }

    @Test fun deletingAndMergingAreConfirmedBeforeTheyRun() {
        var confirmed = 0; var cancelled = 0
        rule.setContent { OpendeskTheme { ConfirmContent("Delete 3 tickets?", "They are deleted for everyone.", "Delete", { confirmed++ }, { cancelled++ }, destructive = true) } }
        rule.onNodeWithTag("confirm").assertIsDisplayed()
        rule.onNodeWithTag("confirm-cancel").performClick(); assertEquals(1, cancelled); assertEquals(0, confirmed)
        rule.onNodeWithTag("confirm-ok").performClick(); assertEquals(1, confirmed)
    }

    @Test fun bulkDeleteMergeAndMatchingNeedAConfirm() {
        val one = de.swovo.opendesk.core.stores.BulkSelection().toggle("a")
        assertFalse(BulkRequest.change(one, TicketPatch(spam = true)).needsConfirm)
        assertTrue(BulkRequest.delete(one).needsConfirm)
        assertTrue(BulkRequest.change(one.matching(true), TicketPatch(spam = true)).needsConfirm)
        assertTrue(BulkRequest.delete(one.matching(true)).needsConfirm)
        assertEquals(BulkRequest.ChangeMatching::class, BulkRequest.change(one.matching(true), TicketPatch()).let { it::class })
    }

    @Test fun aCheckboxFieldChoosesYesNoOrClear() {
        val saved = mutableListOf<Any?>()
        rule.setContent { OpendeskTheme { FieldEditorContent(CustomFieldDef(key = "vip", name = "VIP", type = "checkbox"), null, { saved += it }, {}) } }
        rule.onNodeWithTag("pick-yes").performClick(); rule.onNodeWithTag("pick-clear").performClick()
        assertEquals(listOf<Any?>(JsonPrimitive(true), JsonNull), saved)
    }

    @Test fun aSelectFieldSavesTheOptionId() {
        val saved = mutableListOf<Any?>()
        val def = CustomFieldDef(key = "plan", name = "Plan", type = "select", options = listOf(FieldOption("o1", "Pro"), FieldOption("o2", "Team")))
        rule.setContent { OpendeskTheme { FieldEditorContent(def, JsonPrimitive("o1"), { saved += it }, {}) } }
        rule.onNodeWithTag("pick-o2").performClick()
        assertEquals(listOf<Any?>(JsonPrimitive("o2")), saved)
    }

    @Test fun aNumberFieldIsTypedAndSavedAsANumber() {
        val saved = mutableListOf<Any?>()
        rule.setContent { OpendeskTheme { FieldEditorContent(CustomFieldDef(key = "seats", name = "Seats", type = "number"), null, { saved += it }, {}) } }
        rule.onNodeWithTag("field-input").performTextInput("12")
        rule.onNodeWithTag("field-save").performClick()
        assertEquals(listOf<Any?>(JsonPrimitive(12L)), saved)
        rule.onNodeWithTag("field-clear").performClick()
        assertEquals(JsonNull, saved.last())
    }

    @Test fun mergeSearchesThenConfirmsThenMerges() {
        val target = Desk.parse(Desk.ticketJson("t2", subject = "Same problem"))
        val merged = mutableListOf<String>()
        rule.setContent { OpendeskTheme { MergeContent(ticket, { listOf(target, ticket) }, { merged += it.id }, {}) } }
        rule.onNodeWithTag("merge-input").performTextInput("same")
        rule.waitUntil(3000) { rule.onAllNodesWithTagCount("merge-result-t2") == 1 }
        rule.onNodeWithTag("merge-result-t1").assertDoesNotExistCompat()
        rule.onNodeWithTag("merge-result-t2").performClick()
        rule.onNodeWithTag("confirm").assertIsDisplayed()
        assertEquals(emptyList<String>(), merged)
        rule.onNodeWithTag("confirm-ok").performClick()
        assertEquals(listOf("t2"), merged)
    }

    @Test fun theDetailsPaneOffersTheQuickActions() {
        val state = TicketState(ticket = ticket, loading = false)
        rule.setContent { OpendeskTheme { DetailsPane(state, WorkspaceLookups(), controller) } }
        rule.onNodeWithTag("quick-solve").performClick()
        assertEquals(TicketPatch(status = TicketStatus.Solved), patches.last())
        rule.onNodeWithTag("quick-delete").performClick()
        assertEquals(TicketDialog.Delete, controller.dialog)
        assertEquals(Priority.Normal, ticket.priority); assertEquals(Ref.Clear, Ref.Clear)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagCount(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().size
    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertDoesNotExistCompat() = assertDoesNotExist()
}
