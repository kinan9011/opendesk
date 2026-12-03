package de.swovo.opendesk.ui.settings

import de.swovo.opendesk.ui.components.OdSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.SavedReplyItem
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.stores.settings.Audience
import de.swovo.opendesk.core.stores.settings.ReplyDraft
import de.swovo.opendesk.core.stores.settings.ViewEdit
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

class SavedReplyActions(
    val save: suspend (ReplyDraft, SavedReplyItem?) -> String?,
    val delete: suspend (String) -> String?,
    /** The body typed so far, kept sealed under the account, mode, target and workspace. */
    val keepText: (target: String?, text: String) -> Unit,
    val savedText: suspend (target: String?) -> String?,
)

@Composable
fun SavedRepliesPage(replies: List<SavedReplyItem>, teams: List<Pair<String, String>>, canWrite: Boolean, loaded: Boolean, error: String?, actions: SavedReplyActions, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) } // "new" or a reply id
    EscapeCloses(editing != null) { editing = null }
    var deleting by remember { mutableStateOf<SavedReplyItem?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    SettingsPageScaffold("Saved replies", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can read saved replies. Changing them is for agents and above.")
        if (canWrite && editing != "new") SecondaryButton("New saved reply", { editing = "new" }, tag = "reply-new")
        if (editing == "new") ReplyForm(null, teams, actions, { editing = null }, key = "new")
        if (loaded && replies.isEmpty() && editing != "new") Text("No saved replies yet. Type / in a reply to use one.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("replies-empty"))
        for (r in replies) {
            if (editing == r.id && canWrite) ReplyForm(r, teams, actions, { editing = null }, key = r.id)
            else de.swovo.opendesk.ui.components.SwipeActionsRow(listOf(de.swovo.opendesk.ui.components.SwipeAction("Delete", de.swovo.opendesk.ui.components.SwipeIcon.Delete, de.swovo.opendesk.ui.components.SwipeTone.Delete, "reply-delete-${r.id}") { deleting = r }), enabled = canWrite, shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.OdRadius.Card)) { SettingsSection(null) {
                Row(Modifier.settingsBleed().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        SettingsRow(PlainText.clean(r.title, 80), subtitle = r.shortcut?.takeIf { it.isNotEmpty() }?.let { "/${PlainText.clean(it, 32)}" }, tag = "reply-${r.id}")
                    }
                    if (canWrite) TextLink("Edit", { editing = r.id }, tag = "reply-edit-${r.id}")
                }
            } }
        }
    }
    deleting?.let { r ->
        OdSheet({ deleting = null }) {
            ConfirmPlanContent(ConfirmPlan("Delete this saved reply?", listOf("The reply “${PlainText.clean(r.title, 60)}”, for everyone who can use it"), "Delete"), { deleting = null; scope.launch { notice = actions.delete(r.id) } }, { deleting = null })
        }
    }
}

/** Title, shortcut, body and team of one reply: seeded from the current record (and a sealed unsent body), kept per record by [key]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReplyForm(existing: SavedReplyItem?, teams: List<Pair<String, String>>, actions: SavedReplyActions, onClose: () -> Unit, key: String) {
    val seed = remember(key, existing) { existing?.let { ReplyDraft.of(it) } ?: ReplyDraft() }
    var title by remember(key, existing) { mutableStateOf(seed.title) }
    var shortcut by remember(key, existing) { mutableStateOf(seed.shortcut) }
    var body by remember(key, existing) { mutableStateOf(seed.body) }
    var team by remember(key, existing) { mutableStateOf(seed.teamId) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    LaunchedEffect(key) { actions.savedText(existing?.id)?.let { if (it.isNotBlank() && it != seed.body) body = it } }
    val draft = ReplyDraft(title, shortcut, body, team)
    SettingsSection(if (existing == null) "New saved reply" else "Edit saved reply") {
        OdTextField("Title", title, { title = it.take(120) }, FieldKind.Name, tag = "reply-title")
        OdTextField("Shortcut (optional)", shortcut, { shortcut = it.take(40) }, FieldKind.Address, tag = "reply-shortcut")
        draft.shortcutProblem?.let { ErrorText(it) }
        OdTextField("Reply", body, { body = it.take(20_000); actions.keepText(existing?.id, body) }, FieldKind.Name, tag = "reply-body")
        if (teams.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Everyone", team == null, { team = null }, tag = "reply-team-all")
            for ((id, name) in teams) Chip(PlainText.clean(name, 30), team == id, { team = id }, tag = "reply-team-$id")
        }
        submit.error?.let { ErrorText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("Save", { scope.launch { submit.run { actions.save(draft, existing)?.let { throw UiMessage(it) }; onClose() } } }, enabled = draft.valid, busy = submit.busy, tag = "reply-save")
            TextLink("Cancel", onClose, tag = "reply-cancel")
        }
    }
}

class ViewActions(
    val save: suspend (SavedView, ViewEdit) -> String?,
    val copy: suspend (SavedView) -> String?,
    val delete: suspend (SavedView) -> String?,
    val move: suspend (id: String, up: Boolean) -> String?,
    val editFilters: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ViewsPage(views: List<SavedView>, teams: List<Pair<String, String>>, canEdit: (SavedView) -> Boolean, canShare: Boolean, loaded: Boolean, error: String?, actions: ViewActions, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    EscapeCloses(editing != null) { editing = null }
    var deleting by remember { mutableStateOf<SavedView?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    SettingsPageScaffold("Views", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        SettingsRow("Edit filters on the web", subtitle = "Choose what a view shows", tag = "views-web") { actions.editFilters() }
        if (loaded && views.isEmpty()) Text("No views yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("views-empty"))
        views.forEachIndexed { index, v ->
            val editable = canEdit(v)
            if (editing == v.id && editable) ViewForm(v, teams, canShare, { edit -> actions.save(v, edit) }, { editing = null })
            else de.swovo.opendesk.ui.components.SwipeActionsRow(buildList { add(de.swovo.opendesk.ui.components.SwipeAction("Copy", de.swovo.opendesk.ui.components.SwipeIcon.Copy, de.swovo.opendesk.ui.components.SwipeTone.Duplicate, "view-copy-${v.id}") { run { actions.copy(v) } }); if (editable) add(de.swovo.opendesk.ui.components.SwipeAction("Delete", de.swovo.opendesk.ui.components.SwipeIcon.Delete, de.swovo.opendesk.ui.components.SwipeTone.Delete, "view-delete-${v.id}") { deleting = v }) }, enabled = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(de.swovo.opendesk.ui.theme.OdRadius.Card)) { SettingsSection(null) {
                SettingsRow(PlainText.clean(v.name, 80), subtitle = listOfNotNull(if (v.teamId != null) "Team" else if (v.shared == true) "Everyone" else "Only you", v.section?.takeIf { it.isNotEmpty() }?.let { PlainText.clean(it, 40) }).joinToString(" · "), tag = "view-${v.id}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (editable) TextLink("Edit", { editing = v.id }, tag = "view-edit-${v.id}")
                    if (editable && index > 0) TextLink("Up", { run { actions.move(v.id, true) } }, tag = "view-up-${v.id}")
                    if (editable && index < views.lastIndex) TextLink("Down", { run { actions.move(v.id, false) } }, tag = "view-down-${v.id}")
                }
            } }
        }
    }
    deleting?.let { v ->
        OdSheet({ deleting = null }) {
            ConfirmPlanContent(ConfirmPlan("Delete this view?", listOf("The view “${PlainText.clean(v.name, 60)}”" + if (v.shared == true || v.teamId != null) ", for everyone who sees it" else ""), "Delete"), { deleting = null; run { actions.delete(v) } }, { deleting = null })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ViewForm(view: SavedView, teams: List<Pair<String, String>>, canShare: Boolean, onSave: suspend (ViewEdit) -> String?, onClose: () -> Unit) {
    var name by remember(view) { mutableStateOf(view.name) }
    var section by remember(view) { mutableStateOf(view.section.orEmpty()) }
    var audience by remember(view) { mutableStateOf(if (view.teamId != null) Audience.Team else if (view.shared == true) Audience.Everyone else Audience.Personal) }
    var team by remember(view) { mutableStateOf(view.teamId) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    SettingsSection("Edit view", footer = "Its filters are edited on the web.") {
        OdTextField("Name", name, { name = it.take(80) }, FieldKind.Name, tag = "view-name")
        OdTextField("Sidebar section (optional)", section, { section = it.take(60) }, FieldKind.Name, tag = "view-section")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Only me", audience == Audience.Personal, { audience = Audience.Personal }, tag = "view-aud-personal")
            if (canShare) { Chip("A team", audience == Audience.Team, { audience = Audience.Team }, tag = "view-aud-team"); Chip("Everyone", audience == Audience.Everyone, { audience = Audience.Everyone }, tag = "view-aud-everyone") }
        }
        if (audience == Audience.Team) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for ((id, n) in teams) Chip(PlainText.clean(n, 30), team == id, { team = id }, tag = "view-team-$id") }
        submit.error?.let { ErrorText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("Save", { scope.launch { submit.run { onSave(ViewEdit(name, audience, team, section))?.let { throw UiMessage(it) }; onClose() } } }, enabled = name.isNotBlank() && (audience != Audience.Team || team != null), busy = submit.busy, tag = "view-save")
            TextLink("Cancel", onClose, tag = "view-cancel")
        }
    }
}

class ShortcutRow(val id: String, val label: String, val defaultKeys: String, val keys: String?, val changed: Boolean)

@Composable
fun ShortcutsPage(rows: List<ShortcutRow>, loaded: Boolean, error: String?, onSet: suspend (id: String, keys: String?) -> String?, onReset: suspend (id: String) -> String?, onResetAll: suspend () -> String?, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    EscapeCloses(editing != null) { editing = null }
    var notice by remember { mutableStateOf<String?>(null) }
    SettingsPageScaffold("Keyboard shortcuts", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        Text("For a hardware keyboard. The same keys follow you to every device.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
        if (rows.any { it.changed }) SecondaryButton("Reset all to the defaults", { scope.launch { notice = onResetAll() } }, tag = "shortcuts-reset-all")
        for (r in rows) {
            if (editing == r.id) ShortcutEdit(r, { keys -> onSet(r.id, keys) }, { editing = null })
            else SettingsSection(null) { Row(Modifier.settingsBleed().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) { SettingsRow(r.label, subtitle = (r.keys ?: "Off") + if (r.changed) " (changed)" else "", tag = "shortcut-${r.id}") }
                TextLink("Change", { editing = r.id }, tag = "shortcut-change-${r.id}")
                if (r.changed) TextLink("Reset", { scope.launch { notice = onReset(r.id) } }, tag = "shortcut-reset-${r.id}")
            } }
        }
    }
}

@Composable
private fun ShortcutEdit(row: ShortcutRow, onSave: suspend (String?) -> String?, onClose: () -> Unit) {
    var text by remember(row.id) { mutableStateOf(row.keys.orEmpty()) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    SettingsSection(row.label, footer = "Examples: j, mod+k, shift+s, g i. Modifiers go in the order mod, alt, shift.") {
        OdTextField("Keys", text, { text = it.take(60) }, FieldKind.Address, tag = "shortcut-keys")
        submit.error?.let { ErrorText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("Save", { scope.launch { submit.run { onSave(text.trim())?.let { throw UiMessage(it) }; onClose() } } }, enabled = text.isNotBlank(), busy = submit.busy, tag = "shortcut-save")
            TextLink("Turn off", { scope.launch { submit.run { onSave(null)?.let { throw UiMessage(it) }; onClose() } } }, tag = "shortcut-off")
            TextLink("Cancel", onClose, tag = "shortcut-cancel")
        }
    }
}
