package de.swovo.opendesk.ui.ticket

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.CustomFieldDef
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.Ref
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.fieldValue
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.core.support.SnoozePresets
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ConfirmContent
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.SheetHeader
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import de.swovo.opendesk.ui.components.PickerOption
import de.swovo.opendesk.ui.inbox.priorityChoices
import de.swovo.opendesk.ui.inbox.statusChoices
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.shortcuts.trackTyping
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId

/** Which dialog a ticket's change is in the middle of. */
sealed interface TicketDialog {
    data class Pick(val field: TicketActions.Field) : TicketDialog
    data class EditField(val def: CustomFieldDef) : TicketDialog
    data object Snooze : TicketDialog
    data object Merge : TicketDialog
    data object Delete : TicketDialog
}

/** Holds the open dialog and turns the details pane's taps and the keyboard's actions into one; the screen renders it with [TicketActionDialogs]. */
class TicketActionsController(private val onPatch: (TicketPatch) -> Unit, private val ticket: () -> Ticket?, private val meId: () -> String?) : TicketActions {
    var dialog by mutableStateOf<TicketDialog?>(null)

    override fun pick(field: TicketActions.Field) { dialog = TicketDialog.Pick(field) }
    override fun editField(def: CustomFieldDef) { dialog = TicketDialog.EditField(def) }
    override fun quick(action: TicketActions.Quick) {
        when (action) {
            TicketActions.Quick.Solve -> onPatch(TicketPatch(status = TicketStatus.Solved))
            TicketActions.Quick.Reopen -> onPatch(TicketPatch(status = TicketStatus.Open))
            TicketActions.Quick.AssignMe -> meId()?.let { onPatch(TicketPatch.assign(it)) }
            TicketActions.Quick.Snooze -> dialog = TicketDialog.Snooze
            TicketActions.Quick.Spam -> onPatch(TicketPatch(spam = true))
            TicketActions.Quick.NotSpam -> onPatch(TicketPatch(spam = false))
            TicketActions.Quick.Merge -> dialog = TicketDialog.Merge
            TicketActions.Quick.Delete -> dialog = TicketDialog.Delete
        }
    }

    /** A keyboard action on this ticket; true when it was one of ours. */
    fun handle(action: ShortcutAction): Boolean {
        when (action) {
            ShortcutAction.Solve -> quick(if (ticket()?.status?.isDone == true) TicketActions.Quick.Reopen else TicketActions.Quick.Solve)
            ShortcutAction.Spam -> quick(TicketActions.Quick.Spam)
            ShortcutAction.AssignMe -> quick(TicketActions.Quick.AssignMe)
            ShortcutAction.Snooze -> quick(TicketActions.Quick.Snooze)
            ShortcutAction.Assign -> pick(TicketActions.Field.Assignee)
            ShortcutAction.Status -> pick(TicketActions.Field.Status)
            ShortcutAction.Priority -> pick(TicketActions.Field.Priority)
            ShortcutAction.Team -> pick(TicketActions.Field.Team)
            else -> return false
        }
        return true
    }

    fun dismiss() { dialog = null }
}

/** The pickers, the field editor, snooze, merge and the delete confirmation for one ticket. Every dialog closes on a tap outside and on Back or Escape. */
@Composable
fun TicketActionDialogs(
    controller: TicketActionsController,
    ticket: Ticket,
    lookups: WorkspaceLookups,
    onPatch: (TicketPatch) -> Unit,
    onMerge: (Ticket) -> Unit,
    onDelete: () -> Unit,
    search: suspend (String) -> List<Ticket>,
    now: () -> Instant = Instant::now,
) {
    val which = controller.dialog ?: return
    OdSheet(controller::dismiss) {
        when (which) {
            is TicketDialog.Pick -> PickContent(which.field, ticket, lookups, onPatch, controller::dismiss)
            is TicketDialog.EditField -> FieldEditorContent(which.def, ticket.fields[which.def.key], { value -> controller.dismiss(); onPatch(TicketPatch(fields = JsonObject(mapOf(which.def.key to value)))) }, controller::dismiss)
            TicketDialog.Snooze -> {
                val options = SnoozePresets.options(now(), ZoneId.systemDefault())
                val labels = mapOf("later" to stringResource(R.string.snooze_later), "tomorrow" to stringResource(R.string.snooze_tomorrow), "monday" to stringResource(R.string.snooze_monday))
                SheetPick(stringResource(R.string.pick_snooze), options.map { PickerOption(it.id, labels[it.id].orEmpty()) }) { o ->
                    controller.dismiss(); options.firstOrNull { it.id == o.id }?.let { onPatch(TicketPatch(snoozedUntil = Ref.Set(it.until.toString()))) }
                }
            }
            TicketDialog.Merge -> MergeContent(ticket, search, { target -> controller.dismiss(); onMerge(target) }, controller::dismiss)
            TicketDialog.Delete -> ConfirmContent(
                stringResource(R.string.ticket_delete_title), stringResource(R.string.ticket_delete_body), stringResource(R.string.bulk_delete),
                { controller.dismiss(); onDelete() }, controller::dismiss, destructive = true,
            )
        }
    }
}

@Composable
private fun SheetPick(title: String, options: List<PickerOption>, onPick: (PickerOption) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SheetHeader(title)
        Box(Modifier.testTag("picker").padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)) {
            Panel {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(options, key = { it.id }) { o -> MenuRow(o.label, checked = o.selected, selected = o.selected, tag = "pick-${o.id}", onClick = { onPick(o) }) }
                }
            }
        }
    }
}

@Composable
private fun PickContent(field: TicketActions.Field, ticket: Ticket, lookups: WorkspaceLookups, onPatch: (TicketPatch) -> Unit, dismiss: () -> Unit) {
    when (field) {
        TicketActions.Field.Status -> SheetPick(stringResource(R.string.pick_status), statusChoices().map { PickerOption(it.first.name, it.second, it.first == ticket.status) }) { o ->
            dismiss(); TicketStatus.entries.firstOrNull { it.name == o.id }?.let { onPatch(TicketPatch(status = it)) }
        }
        TicketActions.Field.Priority -> SheetPick(stringResource(R.string.pick_priority), priorityChoices().map { PickerOption(it.first.name, it.second, it.first == ticket.priority) }) { o ->
            dismiss(); Priority.entries.firstOrNull { it.name == o.id }?.let { onPatch(TicketPatch(priority = it)) }
        }
        TicketActions.Field.Assignee -> SheetPick(
            stringResource(R.string.pick_assignee),
            listOf(PickerOption("none", stringResource(R.string.pick_unassigned), ticket.assignee == null)) + lookups.members.map { PickerOption(it.id, it.user.name.ifEmpty { it.user.email ?: it.id }, it.id == ticket.assignee?.id) },
        ) { o -> dismiss(); onPatch(TicketPatch.assign(o.id.takeIf { it != "none" })) }
        TicketActions.Field.Team -> SheetPick(
            stringResource(R.string.pick_team),
            listOf(PickerOption("none", stringResource(R.string.pick_no_team), ticket.teamId == null)) + lookups.teams.map { PickerOption(it.id, it.name, it.id == ticket.teamId) },
        ) { o -> dismiss(); onPatch(TicketPatch(teamId = if (o.id == "none") Ref.Clear else Ref.Set(o.id))) }
        // Labels stay open: each tap adds or removes one, and the ticket's own labels tick as it answers.
        TicketActions.Field.Labels -> SheetPick(stringResource(R.string.details_labels), lookups.tags.map { t -> PickerOption(t.id, t.name, ticket.tags.any { it.name.equals(t.name, true) }) }) { o ->
            val tag = lookups.tags.firstOrNull { it.id == o.id } ?: return@SheetPick
            onPatch(if (o.selected) TicketPatch(removeTags = listOf(tag.name)) else TicketPatch(addTags = listOf(tag.name)))
        }
    }
}

/** A custom field's value: choose for a select or a checkbox, type for text, a number or a date; clearing sends a JSON null. */
@Composable
fun FieldEditorContent(def: CustomFieldDef, current: JsonElement?, onSave: (JsonElement) -> Unit, onDismiss: () -> Unit) {
    val text = (current as? JsonPrimitive)?.content.orEmpty()
    when {
        def.isCheckbox -> SheetPick(
            def.name.ifEmpty { def.key },
            listOf(PickerOption("yes", stringResource(R.string.field_yes), text == "true"), PickerOption("no", stringResource(R.string.field_no), text == "false"), PickerOption("clear", stringResource(R.string.field_clear))),
        ) { o -> onSave(when (o.id) { "yes" -> JsonPrimitive(true); "no" -> JsonPrimitive(false); else -> JsonNull }) }
        def.type == "select" -> SheetPick(
            def.name.ifEmpty { def.key },
            def.options.map { PickerOption(it.id, it.label.ifEmpty { it.id }, it.id == text) } + PickerOption("clear", stringResource(R.string.field_clear)),
        ) { o -> onSave(if (o.id == "clear") JsonNull else JsonPrimitive(o.id)) }
        def.type == "multiselect" -> {
            val chosen = (current as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
            SheetPick(
                def.name.ifEmpty { def.key },
                def.options.map { PickerOption(it.id, it.label.ifEmpty { it.id }, it.id in chosen) } + PickerOption("clear", stringResource(R.string.field_clear)),
            ) { o ->
                if (o.id == "clear") onSave(JsonNull)
                else onSave(JsonArray((if (o.id in chosen) chosen - o.id else chosen + o.id).map(::JsonPrimitive)))
            }
        }
        else -> {
            var value by remember { mutableStateOf(text) }
            run {
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 20.dp).testTag("field-editor"), Arrangement.spacedBy(12.dp)) {
                    SheetHeader(def.name.ifEmpty { def.key }, modifier = Modifier.padding(horizontal = 0.dp))
                    OutlinedTextField(
                        value, { value = it }, singleLine = def.type != "textarea",
                        // A number is typed on a number keyboard; the app has no spinner.
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = if (def.type == "number") KeyboardType.Decimal else KeyboardType.Text),
                        modifier = Modifier.fillMaxWidth().trackTyping().testTag("field-input"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton(stringResource(R.string.field_clear), { onSave(JsonNull) }, Modifier.weight(1f), tag = "field-clear")
                        PrimaryButton(stringResource(R.string.action_save), { onSave(fieldValue(if (def.type == "number") value.toDoubleOrNull()?.let { if (it % 1.0 == 0.0) it.toLong() else it } ?: value else value)) }, Modifier.weight(1f), tag = "field-save")
                    }
                }
            }
        }
    }
}

/** Search for the ticket to merge into, then confirm: this ticket closes and points to the one chosen. */
@Composable
fun MergeContent(from: Ticket, search: suspend (String) -> List<Ticket>, onMerge: (Ticket) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<Ticket?>(null) }
    val target = chosen
    if (target != null) {
        ConfirmContent(
            stringResource(R.string.merge_title, target.number), stringResource(R.string.merge_body, from.number, target.number),
            stringResource(R.string.action_merge), { onMerge(target) }, { chosen = null },
        )
        return
    }
    val results by produceState(emptyList<Ticket>(), query) {
        value = if (query.trim().length < 2) emptyList() else { kotlinx.coroutines.delay(250); runCatching { search(query) }.getOrDefault(emptyList()) }
    }
    run {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).testTag("merge"), Arrangement.spacedBy(8.dp)) {
            SheetHeader(stringResource(R.string.merge_pick), modifier = Modifier.padding(horizontal = 0.dp))
            OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.inbox_search_hint)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("merge-input"))
            for (t in results.filter { it.id != from.id }.take(6)) {
                Text("#${t.number} ${t.displaySubject}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.fillMaxWidth().androidxClick { chosen = t }.padding(vertical = 10.dp).testTag("merge-result-${t.id}"))
            }
        }
    }
}

private fun Modifier.androidxClick(onClick: () -> Unit): Modifier = this.tap(onClick = onClick)
