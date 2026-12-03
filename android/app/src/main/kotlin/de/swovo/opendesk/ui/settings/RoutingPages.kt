package de.swovo.opendesk.ui.settings

import de.swovo.opendesk.ui.components.OdSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.Holiday
import de.swovo.opendesk.core.stores.settings.Hours
import de.swovo.opendesk.core.stores.settings.HoursEdit
import de.swovo.opendesk.core.stores.settings.HoursState
import de.swovo.opendesk.core.stores.settings.OpenRange
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A singleton's record as the open record of a form: the generation moves when the record is replaced, so a form of an earlier one starts clean. */
private fun SpecSingletonState.asOpen(id: String) = record?.let { OpenRecord(id, generation, it) }

@Composable
private fun Loading(loaded: Boolean, error: String?) {
    if (error != null) ErrorText(error) else if (!loaded) SettingsLoading()
}

@Composable
fun AssignmentPage(
    state: SpecSingletonState,
    mailboxes: List<Pair<String, String>>,
    teams: List<Pair<String, String>>,
    canWrite: Boolean,
    onSave: suspend (Map<String, FieldValue>, generation: Int) -> String?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    SettingsPageScaffold("Assignment", modifier, onBack) {
        Loading(state.loaded, state.error)
        if (!canWrite) ReadOnlyNote("You can see how tickets are assigned. Changing it is for admins.")
        val open = state.asOpen("assignment") ?: return@SettingsPageScaffold
        SpecForm(
            InboxSpecs.assignmentPage, open, canWrite, "How tickets are assigned", "assignment-form", { e -> onSave(e, open.generation) }, null,
            extras = SpecFormExtras(custom = mapOf("rules" to { value, onChange, _, _ -> RulesEditor((value as FieldValue.Records).items, mailboxes, teams) { onChange(FieldValue.Records(it)) } })),
        )
    }
}

/** The rules of a mailbox or a team: each its own way to assign. A rule is made for a target from the list that has none yet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RulesEditor(rules: List<JsonObject>, mailboxes: List<Pair<String, String>>, teams: List<Pair<String, String>>, onChange: (List<JsonObject>) -> Unit) {
    fun key(o: JsonObject) = o.text("target_type") + ":" + o.text("target_id")
    SettingsSection("Rules", footer = "A rule for a mailbox or a team beats the default.") {
        rules.forEachIndexed { i, o ->
            val name = (if (o.text("target_type") == "mailbox") mailboxes else teams).firstOrNull { it.first == o.text("target_id") }?.second
            Text("${if (o.text("target_type") == "mailbox") "Mailbox" else "Team"}: ${PlainText.clean(name ?: "not in your list", 40)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("rule-$i"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (mode in InboxSpecs.assignModes) Chip(mode.replace('_', ' ').replaceFirstChar { it.uppercase() }, o.text("mode") == mode, { onChange(rules.mapIndexed { j, x -> if (j == i) JsonObject(x + ("mode" to JsonPrimitive(mode))) else x }) }, tag = "rule-$i-$mode")
                TextLink("Remove", { onChange(rules.filterIndexed { j, _ -> j != i }) }, tag = "rule-remove-$i")
            }
        }
        val used = rules.map(::key).toSet()
        val free = mailboxes.filter { "mailbox:${it.first}" !in used }.map { "mailbox" to it } + teams.filter { "team:${it.first}" !in used }.map { "team" to it }
        if (free.isNotEmpty() && rules.size < 200) {
            Text("Add a rule for", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((type, target) in free) ActionChip(PlainText.clean(target.second, 30), { onChange(rules + JsonObject(mapOf("target_type" to JsonPrimitive(type), "target_id" to JsonPrimitive(target.first), "mode" to JsonPrimitive("round_robin")))) }, tag = "rule-add-$type-${target.first}")
            }
        }
    }
}

@Composable
fun TriagePage(
    state: SpecSingletonState,
    canWrite: Boolean,
    onSave: suspend (Map<String, FieldValue>, generation: Int) -> String?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    SettingsPageScaffold("Triage", modifier, onBack) {
        Loading(state.loaded, state.error)
        val open = state.asOpen("triage") ?: return@SettingsPageScaffold
        // Triage that cannot run offers no switch: the engine is the server's, so the page says so instead of drawing controls that do nothing.
        val available = (open.seed["available"] as? JsonPrimitive)?.content == "true"
        if (!available) Text("Triage can't run here: AI is off for this workspace or no engine is set up.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("triage-unavailable"))
        else if (!canWrite) ReadOnlyNote("You can see how triage is set. Changing it is for admins.")
        SpecForm(InboxSpecs.triagePage, open, canWrite && available, "Triage", "triage-form", { e -> onSave(e, open.generation) }, null)
    }
}

private val triggerTitles = mapOf(
    "ticket_created" to "A ticket is created", "customer_replied" to "A customer replies", "agent_replied" to "An agent replies", "ticket_updated" to "A ticket is updated", "call_ended" to "A call ends",
)

/** What an automation does, as plain bounded lines: its conditions then its actions (never HTML, never a link; the rules are edited on the web). */
fun ruleSummary(record: JsonObject, maxLines: Int = 6): List<String> {
    fun lines(key: String, make: (JsonObject) -> String): List<String> =
        ((record[key] as? kotlinx.serialization.json.JsonArray) ?: kotlinx.serialization.json.JsonArray(emptyList())).filterIsInstance<JsonObject>().map { PlainText.clean(make(it), 80) }
    val all = lines("conditions") { "If ${it.text("field")} ${it.text("op").replace('_', ' ')} ${it.text("value")}".trim() } + lines("actions") { "Then ${it.text("type").replace('_', ' ')} ${it.text("value")}".trim() }
    return if (all.size > maxLines) all.take(maxLines) + "and ${all.size - maxLines} more" else all
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationsPage(
    state: SpecListState,
    canWrite: Boolean,
    actions: ListActions,
    onWeb: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<JsonObject?>(null) }
    EscapeCloses(state.open != null) { actions.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    SettingsPageScaffold("Automations", modifier, onBack) {
        (notice ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the automations. Changing them is for admins.")
        if (canWrite) SecondaryButton("New automation on the web", onWeb, tag = "automation-new-web")
        state.open?.let { open -> SpecForm(InboxSpecs.automationPage, open, canWrite, "Edit automation", "automation-form", actions.save, actions.close, extras = SpecFormExtras(choices = mapOf("trigger" to triggerTitles.toList()))) }
        if (state.loaded && state.items.isEmpty() && state.open == null) Text("No automations yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("automations-empty"))
        for (a in state.items) {
            val id = a.text("id")
            de.swovo.opendesk.ui.components.SwipeActionsRow(listOf(de.swovo.opendesk.ui.components.SwipeAction("Delete", de.swovo.opendesk.ui.components.SwipeIcon.Delete, de.swovo.opendesk.ui.components.SwipeTone.Delete, "automation-delete-$id") { deleting = a }), enabled = canWrite, shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.OdRadius.Card)) { SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(a.text("name"), 80), tag = "automation-$id",
                    subtitle = listOfNotNull(triggerTitles[a.text("trigger")] ?: "A trigger", if (!a.flag("enabled")) "Off" else null, "ran ${a.number("run_count") ?: 0} times").joinToString(" · "),
                )
                for ((i, line) in ruleSummary(a).withIndex()) Text(line, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("automation-$id-rule-$i"))
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.open(id) }, tag = "automation-edit-$id")
                    TextLink(if (a.flag("enabled")) "Turn off" else "Turn on", { run { actions.change(id, mapOf("enabled" to FieldValue.Flag(!a.flag("enabled")))) } }, tag = "automation-toggle-$id")
                    TextLink("Edit rules on the web", onWeb, tag = "automation-rules-web-$id")
                }
            } }
        }
    }
    deleting?.let { a ->
        OdSheet({ deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this automation?", listOf("The automation “${PlainText.clean(a.text("name"), 40)}” and its rules", "It stops running on new tickets"), "Delete"),
                { deleting = null; run { actions.delete(a.text("id")) } }, { deleting = null },
            )
        }
    }
}

private val dayTitles = mapOf("mon" to "Monday", "tue" to "Tuesday", "wed" to "Wednesday", "thu" to "Thursday", "fri" to "Friday", "sat" to "Saturday", "sun" to "Sunday")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BusinessHoursPage(
    state: HoursState,
    canWrite: Boolean,
    onSave: suspend (HoursEdit, generation: Int) -> String?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    SettingsPageScaffold("Business hours", modifier, onBack) {
        Loading(state.loaded, state.error)
        val hours = state.hours ?: return@SettingsPageScaffold
        if (!canWrite) ReadOnlyNote("You can see the opening hours. Changing them is for admins.")
        HoursForm(hours, state.generation, canWrite, onSave)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HoursForm(hours: Hours, generation: Int, canWrite: Boolean, onSave: suspend (HoursEdit, Int) -> String?) {
    // Keyed by the record's generation: a record that was read again starts clean (never an unkeyed state of the first one).
    var edit by remember(generation) { mutableStateOf(HoursEdit()) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    val enabled = edit.enabled ?: hours.enabled
    val timezone = edit.timezone ?: hours.timezone
    val schedule = hours.schedule + edit.days
    val holidays = edit.holidays ?: hours.holidays
    val candidate = Hours(enabled, timezone.trim(), schedule, holidays)
    val changed = edit != HoursEdit()
    val problem = if (changed) Hours.problem(candidate, edit) else null
    SettingsSection("Opening hours") {
        ToggleRow("Count only open hours for due times", enabled, { edit = edit.copy(enabled = it) }, enabled = canWrite, tag = "hours-enabled")
        if (canWrite) OdTextField("Time zone", timezone, { edit = edit.copy(timezone = it.take(60)) }, FieldKind.Address, tag = "hours-timezone")
        else SettingsRow("Time zone", trailing = PlainText.clean(timezone, 64), tag = "hours-timezone")
        if (canWrite) TextLink("Use this phone's zone", { edit = edit.copy(timezone = java.time.ZoneId.systemDefault().id) }, tag = "hours-timezone-phone")
    }
    for (day in Hours.WEEKDAYS) {
        val ranges = schedule[day].orEmpty()
        SettingsSection(dayTitles.getValue(day)) {
            if (ranges.isEmpty()) Text("Closed", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("hours-$day-closed"))
            ranges.forEachIndexed { i, r ->
                if (canWrite) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OdTextField("From", r.start, { t -> edit = edit.copy(days = edit.days + (day to ranges.mapIndexed { j, x -> if (j == i) x.copy(start = t.take(5)) else x })) }, FieldKind.Address, Modifier.weight(1f), tag = "hours-$day-$i-start")
                    OdTextField("To", r.end, { t -> edit = edit.copy(days = edit.days + (day to ranges.mapIndexed { j, x -> if (j == i) x.copy(end = t.take(5)) else x })) }, FieldKind.Address, Modifier.weight(1f), tag = "hours-$day-$i-end")
                    TextLink("Remove", { edit = edit.copy(days = edit.days + (day to ranges.filterIndexed { j, _ -> j != i })) }, tag = "hours-$day-$i-remove")
                } else SettingsRow("${r.start} to ${r.end}", tag = "hours-$day-$i")
            }
            if (canWrite && ranges.size < 3) TextLink("Add hours", { edit = edit.copy(days = edit.days + (day to ranges + OpenRange("09:00", "17:00"))) }, tag = "hours-$day-add")
        }
    }
    SettingsSection("Days closed") {
        holidays.forEachIndexed { i, h ->
            if (canWrite) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OdTextField("Date (YYYY-MM-DD)", h.date, { t -> edit = edit.copy(holidays = holidays.mapIndexed { j, x -> if (j == i) x.copy(date = t.take(10)) else x }) }, FieldKind.Address, Modifier.weight(1f), tag = "holiday-$i-date")
                OdTextField("Name", h.name, { t -> edit = edit.copy(holidays = holidays.mapIndexed { j, x -> if (j == i) x.copy(name = t.take(100)) else x }) }, FieldKind.Name, Modifier.weight(1f), tag = "holiday-$i-name")
                TextLink("Remove", { edit = edit.copy(holidays = holidays.filterIndexed { j, _ -> j != i }) }, tag = "holiday-$i-remove")
            } else SettingsRow(PlainText.clean(h.name, 60), trailing = h.date, tag = "holiday-$i")
        }
        if (holidays.isEmpty() && !canWrite) Text("None", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        if (canWrite && holidays.size < 100) TextLink("Add a day", { edit = edit.copy(holidays = holidays + Holiday("", "")) }, tag = "holiday-add")
    }
    submit.error?.let { ErrorText(it) }
    SettingsSaveBar(
        dirty = canWrite && changed, saving = submit.busy, problem = problem, canSave = problem == null, saveTag = "hours-save",
        onSave = { scope.launch { submit.run { onSave(edit, generation)?.let { throw UiMessage(it) } } } }, onDiscard = { edit = HoursEdit() },
    )
}
