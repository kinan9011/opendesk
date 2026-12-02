package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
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
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.stores.settings.WorkspaceForm
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

class GeneralActions(
    val save: suspend (WorkspaceForm) -> String?,
    val chooseLogo: () -> Unit,
    val transfer: suspend (userId: String) -> String?,
    val delete: suspend (typedName: String) -> String?,
)

private val statusNames = mapOf("open" to "Open", "pending" to "Pending", "on_hold" to "On hold", "solved" to "Solved", "closed" to "Closed")
private val priorityNames = mapOf("low" to "Low", "normal" to "Normal", "high" to "High", "urgent" to "Urgent")

/** The workspace's name, look, products, sending and labels; its owner also gets handing it over and deleting it. A role below admin sees the values and no controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeneralPage(
    workspace: Workspace?,
    canWrite: Boolean,
    isOwner: Boolean,
    otherMembers: List<Pair<String, String>>,
    error: String?,
    actions: GeneralActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    uploadProblem: String? = null,
    /** Drawn at the end of the page: the starter Space (for people who may not change the page too, as a row). */
    starter: (@Composable () -> Unit)? = null,
) {
    val colors = OpendeskTheme.colors
    SettingsPageScaffold("General", modifier, onBack) {
        if (workspace == null) { Text(error ?: "Loading", style = MaterialTheme.typography.bodyMedium, color = colors.fg3); return@SettingsPageScaffold }
        if (!canWrite) {
            ReadOnlyNote()
            SettingsSection(null) {
                SettingsRow("Name", trailing = PlainText.clean(workspace.name, 80), tag = "general-name-ro")
                workspace.settings?.timezone?.let { SettingsRow("Time zone", trailing = PlainText.clean(it, 64), tag = "general-tz-ro") }
            }
            starter?.invoke()
            return@SettingsPageScaffold
        }
        uploadProblem?.let { ErrorText(it) }
        GeneralForm(workspace, actions)
        starter?.invoke()
        if (isOwner) OwnerZone(workspace, otherMembers, actions)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeneralForm(ws: Workspace, actions: GeneralActions) {
    // A workspace event brings a new record: what the person already changed stays, the rest follows the record.
    val fresh = WorkspaceForm.of(ws)
    var seeded by remember { mutableStateOf(fresh) }
    var form by remember { mutableStateOf(fresh) }
    androidx.compose.runtime.LaunchedEffect(fresh) {
        if (fresh != seeded) { form = WorkspaceForm.reseed(seeded, form, fresh); seeded = fresh }
    }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    val problem = form.problem(ws.mailAvailable == true)
    val changed = form.diff(ws).isNotEmpty()
    SettingsSection("Workspace") {
        OdTextField("Name", form.name, { form = form.copy(name = it.take(80)) }, FieldKind.Name, tag = "general-name")
        OdTextField("Brand colour", form.brandColor, { form = form.copy(brandColor = it.take(7)) }, FieldKind.Address, placeholder = "#1a2b3c", tag = "general-color")
        SettingsRow("Time zone", subtitle = form.timezone.ifEmpty { "Not set" }, tag = "general-tz")
        TextLink("Use this phone's time zone", { form = form.copy(timezone = java.util.TimeZone.getDefault().id) }, tag = "general-tz-device")
        SettingsRow("Change the logo", tag = "general-logo") { actions.chooseLogo() }
    }
    SettingsSection("Products", footer = "At least one has to stay on.") {
        ToggleRow("Tickets", form.tickets, { form = form.copy(tickets = it) }, tag = "general-tickets")
        ToggleRow("Mail", form.mail, { form = form.copy(mail = it) }, subtitle = if (ws.mailAvailable == false) "Not available for this workspace right now" else null, tag = "general-mail")
        ToggleRow("Pages", form.pages, { form = form.copy(pages = it) }, tag = "general-pages")
    }
    SettingsSection("Sending") {
        Text("Hold a reply before it is sent, with Undo", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in WorkspaceForm.UNDO_SEND) Chip(if (s == 0) "Send at once" else "$s seconds", form.undoSendSeconds == s, { form = form.copy(undoSendSeconds = s) }, tag = "general-undo-$s")
        }
        ToggleRow("Show \u201CSend and solve\u201D beside Send", form.sendAndFinish, { form = form.copy(sendAndFinish = it) }, tag = "general-finish")
        ToggleRow("Agents may reply to tickets from their own mail account", form.collabReplies, { form = form.copy(collabReplies = it) }, tag = "general-collab")
    }
    SettingsSection("Agents") {
        ToggleRow("Record agents' online time for reports", form.onlineTime, { form = form.copy(onlineTime = it) }, tag = "general-online")
        Text("Agents may delete", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((value, label) in listOf("off" to "Nothing", "own" to "Their own notes", "all" to "Any note or reply")) Chip(label, form.messageDelete == value, { form = form.copy(messageDelete = value) }, tag = "general-delete-$value")
        }
    }
    SettingsSection("Status names", footer = "Display only. Leave empty for the default.") {
        for (key in WorkspaceForm.STATUSES) OdTextField(statusNames[key] ?: key, form.statusLabels[key].orEmpty(), { form = form.copy(statusLabels = form.statusLabels + (key to it.take(40))) }, FieldKind.Name, tag = "general-status-$key")
    }
    SettingsSection("Priority names", footer = "Display only. Leave empty for the default.") {
        for (key in WorkspaceForm.PRIORITIES) OdTextField(priorityNames[key] ?: key, form.priorityLabels[key].orEmpty(), { form = form.copy(priorityLabels = form.priorityLabels + (key to it.take(40))) }, FieldKind.Name, tag = "general-priority-$key")
    }
    (problem ?: submit.error)?.let { ErrorText(it) }
    PrimaryButton("Save", { scope.launch { submit.run { actions.save(form)?.let { throw UiMessage(it) } } } }, enabled = changed && problem == null, busy = submit.busy, tag = "general-save")
}

/** Owner only: hand the workspace to a member, or delete it with everything in it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OwnerZone(ws: Workspace, members: List<Pair<String, String>>, actions: GeneralActions) {
    var sheet by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    SettingsSection("Owner", footer = "Only the owner can do these. They ask you to sign in again.") {
        if (members.isNotEmpty()) SettingsRow("Transfer ownership", tag = "owner-transfer") { picked = null; error = null; sheet = "transfer" }
        SettingsRow("Delete this workspace", tag = "owner-delete") { error = null; sheet = "delete" }
    }
    when (sheet) {
        "transfer" -> Dialog(onDismissRequest = { sheet = null }) {
            val who = members.firstOrNull { it.first == picked }
            androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (who == null) PickerPeople(members) { picked = it }
                else ConfirmPlanContent(
                    ConfirmPlan("Transfer ownership to ${PlainText.clean(who.second, 60)}?", listOf("Your place as the owner of \u201C${PlainText.clean(ws.name, 60)}\u201D: they become the owner"), "Transfer"),
                    { scope.launch { error = actions.transfer(who.first); if (error == null) sheet = null } }, { sheet = null }, error = error,
                )
            }
        }
        "delete" -> Dialog(onDismissRequest = { sheet = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this workspace?", listOf("The workspace \u201C${PlainText.clean(ws.name, 60)}\u201D", "All its tickets, contacts, mail, pages and settings", "Everyone's access to it"), "Delete workspace", typed = ws.name, typedLabel = "Type the workspace name to confirm"),
                { typed -> scope.launch { error = actions.delete(typed); if (error == null) sheet = null } }, { sheet = null }, error = error,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PickerPeople(members: List<Pair<String, String>>, onPick: (String) -> Unit) {
    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.Radius.Panel), color = OpendeskTheme.colors.raised) {
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Who becomes the owner?", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((id, name) in members) ActionChip(PlainText.clean(name, 40), { onPick(id) }, tag = "transfer-pick-$id")
            }
        }
    }
}
