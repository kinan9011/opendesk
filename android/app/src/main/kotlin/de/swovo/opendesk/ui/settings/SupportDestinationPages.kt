package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.channels.Destination
import de.swovo.opendesk.core.settings.channels.DestinationDraft
import de.swovo.opendesk.core.settings.channels.DestinationEdit
import de.swovo.opendesk.core.settings.channels.DestinationRules
import de.swovo.opendesk.core.settings.channels.DestinationRules.Who
import de.swovo.opendesk.core.settings.channels.FoundChannel
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.channels.DestinationsState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.OdTextArea
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** What the destinations section does; each is the store's own call, so the page holds no state about the destinations beyond what its forms hold. */
class DestinationActions(
    val open: (String?) -> Unit, val discover: (String) -> Unit, val loadPeople: () -> Unit,
    val create: suspend (DestinationDraft) -> String?, val save: suspend (String, DestinationEdit, Destination) -> String?, val delete: suspend (String) -> String?,
    val retry: () -> Unit,
    /** The instance's own web page: the conditions of a route are edited there. */
    val onWeb: () -> Unit,
)

/**
 * The destinations of one connection: the channels its tickets are mirrored to. Adding one picks a channel the provider lists (read by the server with the stored credentials), an optional public team and priority;
 * everything else is the server's default and is edited after. The conditions of a route are shown as a count and edited on the web: they are never sent from here. [formKey] is the store: a form, and what was typed in it,
 * is dropped when the store is another one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DestinationsSection(connectionId: String, state: DestinationsState, canWrite: Boolean, actions: DestinationActions, formKey: Any) {
    val colors = OpendeskTheme.colors
    val scope = rememberCoroutineScope()
    var adding by remember(formKey, connectionId) { mutableStateOf(false) }
    var removing by remember(formKey, connectionId) { mutableStateOf<Destination?>(null) }
    var notice by remember(formKey, connectionId) { mutableStateOf<String?>(null) }
    EscapeCloses(adding || state.open?.let { id -> state.items.any { it.id == id && it.connectionId == connectionId } } == true) { adding = false; actions.open(null) }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val mine = state.items.filter { it.connectionId == connectionId }
    Text("Destinations", style = MaterialTheme.typography.labelMedium, color = colors.fg3, modifier = Modifier.testTag("dest-title-$connectionId"))
    notice?.let { ErrorText(it) }
    when {
        !state.loaded -> Busy(Modifier.testTag("dest-loading-$connectionId"))
        state.error != null -> { ErrorText(state.error); TextLink("Try again", actions.retry, tag = "dest-retry-$connectionId") }
        mine.isEmpty() && !adding -> Text("No channel gets this connection's tickets yet.", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("dest-empty-$connectionId"))
    }
    if (state.loaded && state.error == null) for (d in mine) DestinationRow(d, state, canWrite, actions, { removing = d }, ::run)
    if (canWrite && state.loaded && state.error == null) {
        if (adding) NewDestination(connectionId, state, actions, formKey, { adding = false })
        else TextLink("Add a destination", { adding = true; actions.discover(connectionId); actions.loadPeople() }, tag = "dest-add-$connectionId")
    }
    removing?.let { d ->
        Dialog(onDismissRequest = { removing = null }) {
            ConfirmPlanContent(
                ConfirmPlan(
                    "Remove this destination?",
                    listOf("“${PlainText.clean(d.channelName.ifEmpty { d.channelId }, 40)}” stops getting this connection's tickets", "Its thread links in opendesk are removed", "Nothing is deleted at the provider"), "Remove",
                ),
                // A remove that the store turned away because another change is running leaves the dialog open and says why: it never closes having done nothing.
                { scope.launch { val r = actions.delete(d.id); if (r == SettingsText.BUSY) notice = r else { removing = null; notice = r } } }, { removing = null },
            )
        }
    }
}

private fun teamName(state: DestinationsState, id: String?) = id?.let { t -> state.people.teams.firstOrNull { it.id == t }?.name?.ifEmpty { null } ?: "A team" }

private fun summary(d: Destination, state: DestinationsState): String = listOfNotNull(
    teamName(state, d.teamId), d.priority?.let { DestinationRules.priorityTitle(it) + " priority" }, if (d.mode == "copy") "Copy" else "Route",
    d.conditions.takeIf { it > 0 }?.let { if (it == 1) "1 condition" else "$it conditions" },
    when (DestinationRules.who(d.minRole, d.allowed)) { Who.AdminsOnly -> "Admins only"; Who.Chosen -> "${d.allowed.size} chosen"; Who.Everyone -> null },
).joinToString(" · ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DestinationRow(d: Destination, state: DestinationsState, canWrite: Boolean, actions: DestinationActions, remove: () -> Unit, run: (suspend () -> String?) -> Unit) {
    val open = state.open == d.id
    val busy = d.id in state.busy
    SettingsRow(PlainText.clean(d.channelName.ifEmpty { d.channelId }, 60), subtitle = summary(d, state).ifEmpty { null }, tag = "dest-${d.id}")
    if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextLink(if (open) "Close" else "Edit", { actions.open(if (open) null else d.id); if (!open) actions.loadPeople() }, tag = "dest-edit-${d.id}")
        TextLink("Remove", { if (!busy) remove() }, tag = "dest-remove-${d.id}")
    }
    if (open && canWrite) DestinationForm(d, state, busy, actions, run)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DestinationForm(d: Destination, state: DestinationsState, busy: Boolean, actions: DestinationActions, run: (suspend () -> String?) -> Unit) {
    val colors = OpendeskTheme.colors
    // Seeded from the record as it is NOW and keyed by it: another destination, or a store that started over, never shows what was typed for this one.
    val base = remember(d.id) { d }
    var edit by remember(d.id) { mutableStateOf(DestinationEdit.of(d)) }
    var line by remember(d.id) { mutableStateOf<String?>(null) }
    val problem = DestinationRules.problem(d, edit)
    // Judged against the row the form opened from: a row read again meanwhile is not an edit.
    val dirty = DestinationRules.body(base, edit).isNotEmpty()
    ToggleRow("Include internal notes", edit.includeNotes, { edit = edit.copy(includeNotes = it) }, subtitle = "Off: only customer and agent replies are posted.", tag = "dest-notes-${d.id}")
    Text("How tickets reach this channel", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Route", edit.mode == "route", { edit = edit.copy(mode = "route") }, tag = "dest-mode-route-${d.id}")
        Chip("Copy", edit.mode == "copy", { edit = edit.copy(mode = "copy") }, tag = "dest-mode-copy-${d.id}")
    }
    Text(if (edit.mode == "route") "The most specific matching route on the connection posts the ticket." else "This channel posts every matching ticket as well, such as an escalation channel.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    Text("What its threads show", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (m in DestinationRules.MIRROR) Chip(DestinationRules.mirrorTitle(m), m in edit.mirror, { edit = edit.copy(mirror = if (m in edit.mirror) edit.mirror - m else edit.mirror + m) }, tag = "dest-mirror-$m-${d.id}")
    }
    Text("Who may act from its threads", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Agents and admins", edit.who == Who.Everyone, { edit = edit.copy(who = Who.Everyone) }, tag = "dest-who-everyone-${d.id}")
        Chip("Admins only", edit.who == Who.AdminsOnly, { edit = edit.copy(who = Who.AdminsOnly) }, tag = "dest-who-admins-${d.id}")
        Chip("Chosen people", edit.who == Who.Chosen, { edit = edit.copy(who = Who.Chosen) }, tag = "dest-who-chosen-${d.id}")
    }
    if (edit.who == Who.Chosen) AudiencePicker(
        state.people.copy(people = state.people.people.filter { it.role != Role.Viewer }), edit.allowed.toSet(), emptySet(), { edit = edit.copy(allowed = it.toList()) }, {},
        tag = "dest-aud-${d.id}", teams = false,
    )
    ToggleRow("Post a summary when a thread opens", edit.ollieSummary, { edit = edit.copy(ollieSummary = it) }, tag = "dest-summary-${d.id}")
    ToggleRow("Post SLA and sentiment warnings", edit.ollieWarnings, { edit = edit.copy(ollieWarnings = it) }, tag = "dest-warnings-${d.id}")
    OdTextArea("How the agent sounds here", edit.personality, { edit = edit.copy(personality = it.take(DestinationRules.MAX_PERSONALITY + 20)) }, tag = "dest-personality-${d.id}", minLines = 2, maxLines = 5)
    Text("Length of its answers", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (l in DestinationRules.LENGTHS) Chip(DestinationRules.lengthTitle(l), edit.length == l, { edit = edit.copy(length = l) }, tag = "dest-length-$l-${d.id}")
    }
    Text(if (d.conditions == 0) "No conditions: every ticket this route reaches is posted." else "${d.conditions} condition" + (if (d.conditions == 1) "" else "s") + " decide which tickets are posted.", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("dest-conditions-${d.id}"))
    TextLink("Edit conditions on the web", actions.onWeb, tag = "dest-conditions-web-${d.id}")
    (line ?: problem?.takeIf { dirty })?.let { ErrorText(it) }
    PrimaryButton("Save", { run { val r = actions.save(d.id, edit, base); line = r; if (r == null) actions.open(null); null } }, enabled = dirty && problem == null, busy = busy, tag = "dest-save-${d.id}")
    SecondaryButton("Cancel", { actions.open(null) }, tag = "dest-cancel-${d.id}")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NewDestination(connectionId: String, state: DestinationsState, actions: DestinationActions, formKey: Any, close: () -> Unit) {
    val colors = OpendeskTheme.colors
    val scope = rememberCoroutineScope()
    val found = state.discovery[connectionId]
    var channelId by remember(formKey, connectionId) { mutableStateOf<String?>(null) }
    var team by remember(formKey, connectionId) { mutableStateOf<String?>(null) }
    var priority by remember(formKey, connectionId) { mutableStateOf<String?>(null) }
    var notes by remember(formKey, connectionId) { mutableStateOf(false) }
    val submit = rememberSubmit()
    val used = state.items.filter { it.connectionId == connectionId }.map { it.channelId }.toSet()
    val channel = found?.items?.firstOrNull { it.id == channelId }
    val draft = DestinationDraft(connectionId, channel, team, priority, notes)
    val publicTeams = state.people.teams.filter { !it.private }
    val problem = DestinationRules.createProblem(draft, state.items, publicTeams.map { it.id }.toSet())
    Text("Pick a channel", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    when {
        found == null || found.loading -> Busy(Modifier.testTag("dest-found-loading-$connectionId"))
        found.error != null -> { ErrorText(found.error); TextLink("Try again", { actions.discover(connectionId) }, tag = "dest-found-retry-$connectionId") }
        found.items.isEmpty() -> Text("The provider lists no channel this connection can post to.", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("dest-found-empty-$connectionId"))
        else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c: FoundChannel in found.items) {
                // A channel that already has a destination is told, never offered: there is no button to tap.
                if (c.id in used) Text("${PlainText.clean(c.name, 40)} (already added)", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("dest-used-${c.id}"))
                else Chip(PlainText.clean(c.name, 40), channelId == c.id, { channelId = c.id }, tag = "dest-channel-${c.id}")
            }
        }
    }
    Text("Team (optional)", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    state.people.teamsError?.let { ErrorText("The teams couldn't be loaded. $it") }
    if (state.people.teamsError == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Any team", team == null, { team = null }, tag = "dest-team-none")
        for (t in publicTeams) Chip(t.name.ifEmpty { "Team" }, team == t.id, { team = t.id }, tag = "dest-team-${t.id}")
    }
    Text("Priority (optional)", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Any priority", priority == null, { priority = null }, tag = "dest-priority-none")
        for (p in DestinationRules.PRIORITIES) Chip(DestinationRules.priorityTitle(p), priority == p, { priority = p }, tag = "dest-priority-$p")
    }
    ToggleRow("Include internal notes", notes, { notes = it }, subtitle = "Off: only customer and agent replies are posted.", tag = "dest-new-notes")
    (submit.error ?: problem?.takeIf { channel != null })?.let { ErrorText(it) }
    PrimaryButton("Add destination", { scope.launch { submit.run { actions.create(draft)?.takeIf { it != SettingsText.BUSY }?.let { throw UiMessage(it) }; close() } } }, enabled = problem == null, busy = submit.busy, tag = "dest-create")
    SecondaryButton("Cancel", close, tag = "dest-create-cancel")
}
