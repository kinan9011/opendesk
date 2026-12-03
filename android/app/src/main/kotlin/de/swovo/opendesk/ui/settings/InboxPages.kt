package de.swovo.opendesk.ui.settings

import de.swovo.opendesk.ui.components.OdSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** What a page may do with one list of records; each is the store's own call, so the page holds no state of its own about the records. */
class ListActions(
    val open: (String?) -> Unit,
    val close: () -> Unit,
    val save: suspend (Map<String, FieldValue>) -> String?,
    val change: suspend (id: String, Map<String, FieldValue>) -> String?,
    val delete: suspend (id: String) -> String?,
    val move: suspend (id: String, by: Int) -> String?,
    /** Moves among the records of a run only (the same group, the ones that are shown). */
    val moveIn: suspend (id: String, by: Int, within: (JsonObject) -> Boolean) -> String? = { id, by, _ -> move(id, by) },
)

private fun nameOf(o: JsonObject, max: Int = 50) = PlainText.clean(o.text("name"), max)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LabelsPage(
    tags: SpecListState,
    groups: SpecListState,
    canWrite: Boolean,
    tagActions: ListActions,
    groupActions: ListActions,
    merge: suspend (sourceId: String, intoId: String) -> String?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var showArchived by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Pair<Boolean, JsonObject>?>(null) } // (is a group, the record)
    var merging by remember { mutableStateOf<Pair<JsonObject, String?>?>(null) }  // (the label, the one it goes into)
    EscapeCloses(tags.open != null) { tagActions.close() }
    EscapeCloses(groups.open != null) { groupActions.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val groupChoices = groups.items.map { it.text("id") to nameOf(it) }
    val visible = tags.items.filter { showArchived || !it.flag("archived") }
    SettingsPageScaffold("Labels", modifier, onBack) {
        (notice ?: tags.error ?: groups.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the labels. Changing them is for admins.")
        if (canWrite && tags.open == null) SecondaryButton("New label", { tagActions.open(null) }, tag = "label-new")
        tags.open?.let { open ->
            SpecForm(
                InboxSpecs.tagPage, open, canWrite, if (open.id == null) "New label" else "Edit label", "label-form", tagActions.save, tagActions.close,
                extras = SpecFormExtras(choices = mapOf("group_id" to groupChoices, "applies_to" to InboxSpecs.scopes.map { it to it.replaceFirstChar { c -> c.uppercase() } })),
            )
        }
        if (tags.loaded && tags.items.isEmpty() && tags.open == null) Text("No labels yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("labels-empty"))
        if (tags.items.any { it.flag("archived") }) TextLink(if (showArchived) "Hide archived" else "Show archived", { showArchived = !showArchived }, tag = "labels-archived-toggle")
        for (t in visible) {
            val id = t.text("id")
            val groupName = groups.items.firstOrNull { it.text("id") == t.text("group_id") }?.let { nameOf(it) }
            val usage = (t["usage"] as? JsonObject)
            // The run it moves in: the labels of its group that are shown (the server lists a group's labels together, and an archived one is out of sight).
            val sameRun = { o: JsonObject -> o.text("group_id") == t.text("group_id") && (showArchived || !o.flag("archived")) }
            de.swovo.opendesk.ui.components.SwipeActionsRow(listOf(de.swovo.opendesk.ui.components.SwipeAction(if (t.flag("archived")) "Restore" else "Archive", de.swovo.opendesk.ui.components.SwipeIcon.Archive, de.swovo.opendesk.ui.components.SwipeTone.Archive, "label-archive-$id") { run { tagActions.change(id, mapOf("archived" to FieldValue.Flag(!t.flag("archived")))) } }, de.swovo.opendesk.ui.components.SwipeAction("Delete", de.swovo.opendesk.ui.components.SwipeIcon.Delete, de.swovo.opendesk.ui.components.SwipeTone.Delete, "label-delete-$id") { deleting = false to t }), enabled = canWrite, shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.OdRadius.Card)) { SettingsSection(null) {
                SettingsRow(
                    nameOf(t), subtitle = listOfNotNull(groupName, if (t.flag("archived")) "Archived" else null, usage?.let { "${it.number("tickets") ?: 0} tickets" }).joinToString(" · "), tag = "label-$id",
                )
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { tagActions.open(id) }, tag = "label-edit-$id")
                    if (tags.items.size > 1) TextLink("Merge", { merging = t to null }, tag = "label-merge-$id")
                    TextLink("Up", { run { tagActions.moveIn(id, -1, sameRun) } }, tag = "label-up-$id")
                    TextLink("Down", { run { tagActions.moveIn(id, 1, sameRun) } }, tag = "label-down-$id")
                }
            } }
        }
        SettingsSection("Groups", footer = "A group sorts labels. An exclusive group allows one of its labels per record.") {
            if (canWrite && groups.open == null) SecondaryButton("New group", { groupActions.open(null) }, tag = "group-new")
            groups.open?.let { open -> SpecForm(InboxSpecs.groupPage, open, canWrite, if (open.id == null) "New group" else "Edit group", "group-form", groupActions.save, groupActions.close) }
            if (groups.loaded && groups.items.isEmpty() && groups.open == null) Text("No groups yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("groups-empty"))
            for (g in groups.items) {
                val id = g.text("id")
                SettingsRow(nameOf(g), subtitle = listOfNotNull(if (g.flag("exclusive")) "Exclusive" else null, "${g.number("tag_count") ?: 0} labels").joinToString(" · "), tag = "group-$id")
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { groupActions.open(id) }, tag = "group-edit-$id")
                    TextLink("Up", { run { groupActions.move(id, -1) } }, tag = "group-up-$id")
                    TextLink("Down", { run { groupActions.move(id, 1) } }, tag = "group-down-$id")
                    TextLink("Delete", { deleting = true to g }, tag = "group-delete-$id")
                }
            }
        }
    }
    deleting?.let { (isGroup, record) ->
        val usage = record["usage"] as? JsonObject
        val plan = if (isGroup) ConfirmPlan("Delete this group?", listOf("The group “${nameOf(record, 40)}”", "Its ${record.number("tag_count") ?: 0} labels stay, without a group"), "Delete")
        else ConfirmPlan("Delete this label?", listOf("The label “${nameOf(record, 40)}”", "Its use on ${usage?.number("tickets") ?: 0} tickets, ${usage?.number("contacts") ?: 0} contacts and ${usage?.number("companies") ?: 0} companies"), "Delete")
        OdSheet({ deleting = null }) {
            ConfirmPlanContent(plan, { deleting = null; run { if (isGroup) groupActions.delete(record.text("id")) else tagActions.delete(record.text("id")) } }, { deleting = null })
        }
    }
    merging?.let { (source, target) ->
        OdSheet({ merging = null }) {
            val into = tags.items.firstOrNull { it.text("id") == target }
            if (into == null) {
                SettingsSection("Merge “${nameOf(source, 40)}” into", Modifier.padding(16.dp).testTag("merge-picker")) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (other in tags.items.filter { it.text("id") != source.text("id") }) ActionChip(nameOf(other, 30), { merging = source to other.text("id") }, tag = "merge-into-${other.text("id")}")
                    }
                    TextLink("Cancel", { merging = null }, tag = "merge-cancel")
                }
            } else {
                val uses = (source["usage"] as? JsonObject)
                ConfirmPlanContent(
                    ConfirmPlan("Merge into “${nameOf(into, 40)}”?", listOf("The label “${nameOf(source, 40)}”", "Its ${uses?.number("tickets") ?: 0} tickets, ${uses?.number("contacts") ?: 0} contacts and ${uses?.number("companies") ?: 0} companies move to “${nameOf(into, 40)}”"), "Merge"),
                    { merging = null; run { merge(source.text("id"), into.text("id")) } }, { merging = null },
                )
            }
        }
    }
}

/** A time in minutes in words: `45 min`, `2 h`, `1 h 30 min`, `3 d`. */
fun minutesInWords(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 1440 == 0 -> "${minutes / 1440} d"
    minutes % 60 == 0 -> "${minutes / 60} h"
    minutes > 1440 -> "${minutes / 60} h ${minutes % 60} min"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

private val entityTitles = mapOf("ticket" to "Tickets", "contact" to "Contacts", "company" to "Companies")
private val selectTypes = setOf("select", "multi_select")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomFieldsPage(
    entity: String,
    onEntity: (String) -> Unit,
    state: SpecListState,
    canWrite: Boolean,
    actions: ListActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(entity) { mutableStateOf<String?>(null) }
    var showArchived by remember(entity) { mutableStateOf(false) }
    var deleting by remember(entity) { mutableStateOf<JsonObject?>(null) }
    EscapeCloses(state.open != null) { actions.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val extras = SpecFormExtras(
        choices = mapOf("type" to InboxSpecs.fieldTypes.map { it to it.replace('_', ' ').replaceFirstChar { c -> c.uppercase() } }),
        custom = mapOf("options" to { value, onChange, edited, seed ->
            val type = (edited["type"] as? FieldValue.Pick)?.value ?: seed.text("type")
            if (type in selectTypes) OptionsEditor((value as FieldValue.Records).items, { onChange(FieldValue.Records(it)) })
        }),
    )
    SettingsPageScaffold("Custom fields", modifier, onBack) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (e in InboxSpecs.entities) Chip(entityTitles.getValue(e), e == entity, { onEntity(e) }, tag = "fields-tab-$e")
        }
        (notice ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the fields. Changing them is for admins.")
        if (canWrite && state.open == null) SecondaryButton("New field", { actions.open(null) }, tag = "field-new")
        state.open?.let { open -> SpecForm(InboxSpecs.fieldPage(entity), open, canWrite, if (open.id == null) "New field" else "Edit field", "field-form", actions.save, actions.close, extras = extras) }
        if (state.loaded && state.items.isEmpty() && state.open == null) Text("No fields yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("fields-empty"))
        if (state.items.any { it.flag("archived") }) TextLink(if (showArchived) "Hide archived" else "Show archived", { showArchived = !showArchived }, tag = "fields-archived-toggle")
        for (f in state.items.filter { showArchived || !it.flag("archived") }) {
            val id = f.text("id")
            val shown = { o: JsonObject -> showArchived || !o.flag("archived") }
            de.swovo.opendesk.ui.components.SwipeActionsRow(listOf(de.swovo.opendesk.ui.components.SwipeAction(if (f.flag("archived")) "Restore" else "Archive", de.swovo.opendesk.ui.components.SwipeIcon.Archive, de.swovo.opendesk.ui.components.SwipeTone.Archive, "field-archive-$id") { run { actions.change(id, mapOf("archived" to FieldValue.Flag(!f.flag("archived")))) } }, de.swovo.opendesk.ui.components.SwipeAction("Delete", de.swovo.opendesk.ui.components.SwipeIcon.Delete, de.swovo.opendesk.ui.components.SwipeTone.Delete, "field-delete-$id") { deleting = f }), enabled = canWrite, shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.OdRadius.Card)) { SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(f.text("name"), 60), tag = "field-$id",
                    subtitle = listOfNotNull(PlainText.clean(f.text("type"), 20).replace('_', ' '), if (f.flag("required_on_solve")) "Required to solve" else null, if (f.flag("archived")) "Archived" else null).joinToString(" · "),
                )
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.open(id) }, tag = "field-edit-$id")
                    TextLink("Up", { run { actions.moveIn(id, -1, shown) } }, tag = "field-up-$id")
                    TextLink("Down", { run { actions.moveIn(id, 1, shown) } }, tag = "field-down-$id")
                }
            } }
        }
    }
    deleting?.let { f ->
        OdSheet({ deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this field?", listOf("The field “${PlainText.clean(f.text("name"), 40)}”", "Its value on every record that has one"), "Delete"),
                { deleting = null; run { actions.delete(f.text("id")) } }, { deleting = null },
            )
        }
    }
}

/** The options of a select field: rename, recolour (tap the colour for the next one), remove, add. An option keeps its id, so a value stored for it survives a rename. */
@Composable
private fun OptionsEditor(options: List<JsonObject>, onChange: (List<JsonObject>) -> Unit) {
    SettingsSection("Options") {
        options.forEachIndexed { i, o ->
            val color = o.text("color").ifEmpty { "gray" }
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                de.swovo.opendesk.ui.auth.OdTextField("Option", o.text("label"), { t -> onChange(options.mapIndexed { j, x -> if (j == i) JsonObject(x + ("label" to kotlinx.serialization.json.JsonPrimitive(t.take(60)))) else x }) }, de.swovo.opendesk.ui.auth.FieldKind.Name, Modifier.weight(1f), tag = "option-label-$i")
                ActionChip(color, emphasised = true, onClick = { val next = InboxSpecs.colors[(InboxSpecs.colors.indexOf(color) + 1).mod(InboxSpecs.colors.size)]; onChange(options.mapIndexed { j, x -> if (j == i) JsonObject(x + ("color" to kotlinx.serialization.json.JsonPrimitive(next))) else x }) }, tag = "option-color-$i")
                TextLink("Remove", { onChange(options.filterIndexed { j, _ -> j != i }) }, tag = "option-remove-$i")
            }
        }
        SecondaryButton("Add option", { onChange(options + JsonObject(mapOf("label" to kotlinx.serialization.json.JsonPrimitive("")))) }, tag = "option-add")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SlaPage(
    state: SpecListState,
    teams: List<Pair<String, String>>,
    canWrite: Boolean,
    actions: ListActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<JsonObject?>(null) }
    EscapeCloses(state.open != null) { actions.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    SettingsPageScaffold("SLA policies", modifier, onBack) {
        (notice ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the policies. Changing them is for admins.")
        if (canWrite && state.open == null) SecondaryButton("New policy", { actions.open(null) }, tag = "sla-new")
        state.open?.let { open -> SpecForm(InboxSpecs.slaPage, open, canWrite, if (open.id == null) "New policy" else "Edit policy", "sla-form", actions.save, actions.close, extras = SpecFormExtras(choices = mapOf("team_id" to teams))) }
        if (state.loaded && state.items.isEmpty() && state.open == null) Text("No policies yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("sla-empty"))
        for (p in state.items) {
            val id = p.text("id")
            val team = teams.firstOrNull { it.first == p.text("team_id") }?.second
            de.swovo.opendesk.ui.components.SwipeActionsRow(listOf(de.swovo.opendesk.ui.components.SwipeAction("Delete", de.swovo.opendesk.ui.components.SwipeIcon.Delete, de.swovo.opendesk.ui.components.SwipeTone.Delete, "sla-delete-$id") { deleting = p }), enabled = canWrite, shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.OdRadius.Card)) { SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(p.text("name"), 80), tag = "sla-$id",
                    subtitle = listOfNotNull(
                        PlainText.clean(p.text("priority"), 12).ifEmpty { "any" }.let { "Priority: $it" }, team?.let { PlainText.clean(it, 30) }, "first reply ${minutesInWords(p.number("first_response_minutes") ?: 0)}",
                        "resolved ${minutesInWords(p.number("resolution_minutes") ?: 0)}", if (p.flag("business_hours")) "business hours" else null, if (!p.flag("enabled")) "Off" else null,
                    ).joinToString(" · "),
                )
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.open(id) }, tag = "sla-edit-$id")
                    TextLink(if (p.flag("enabled")) "Turn off" else "Turn on", { run { actions.change(id, mapOf("enabled" to FieldValue.Flag(!p.flag("enabled")))) } }, tag = "sla-toggle-$id")
                }
            } }
        }
    }
    deleting?.let { p ->
        OdSheet({ deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this policy?", listOf("The policy “${PlainText.clean(p.text("name"), 40)}”", "Its due times on tickets that follow it"), "Delete"),
                { deleting = null; run { actions.delete(p.text("id")) } }, { deleting = null },
            )
        }
    }
}
