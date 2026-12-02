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
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.collab.Category
import de.swovo.opendesk.core.settings.collab.CategoryRules
import de.swovo.opendesk.core.settings.collab.CategorySet
import de.swovo.opendesk.core.settings.collab.CategorySettings
import de.swovo.opendesk.core.settings.collab.MailAccountRules
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.channels.CategoriesState
import de.swovo.opendesk.core.stores.settings.channels.CategoriesText
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextArea
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** What the categories page does. Every write returns the line to show, or null when it worked. */
class CategoryActions(
    val saveWorkspace: suspend (CategorySet, Boolean?) -> String?, val removeWorkspace: suspend () -> String?, val saveTeam: suspend (String, CategorySet) -> String?,
    val removeTeam: suspend (String) -> String?, val moveTeam: suspend (String, Int) -> String?, val retry: () -> Unit, val loadTeams: () -> Unit,
)

/**
 * The inbox categories: the workspace's default and each team's own set. Everyone reads what the server shows them; admins change them. A set is edited as a draft and sent whole; the order of the teams is sent whole.
 * Suggesting categories with the agent, and an account's own categories and sender rules, are on the web.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoriesPage(state: CategoriesState, canWrite: Boolean, actions: CategoryActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val colors = OpendeskTheme.colors
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var openTeam by remember(formKey) { mutableStateOf<String?>(null) }
    var confirming by remember(formKey) { mutableStateOf<Pair<String, String?>?>(null) }
    val scope = rememberCoroutineScope()
    EscapeCloses(openTeam != null) { openTeam = null }
    fun run(block: suspend () -> String?) { scope.launch { notice = block()?.takeIf { it != SettingsText.BUSY } } }
    SettingsPageScaffold("Inbox categories", modifier, onBack) {
        Text("Split an inbox into tabs such as Primary, Updates and Newsletters. New mail is sorted as it arrives, and nothing leaves the inbox.", style = MaterialTheme.typography.bodyMedium, color = colors.fg3)
        notice?.let { ErrorText(it) }
        val settings = state.settings
        when {
            !state.loaded -> Busy(Modifier.testTag("categories-loading"))
            state.error != null -> { ErrorText(state.error); TextLink("Try again", actions.retry, tag = "categories-retry") }
            state.mailOff -> EmptyState("Mail isn't on", CategoriesText.MAIL_OFF)
            settings == null -> ErrorText("This couldn't be loaded.")
            else -> {
                if (!canWrite) ReadOnlyNote("You can see what your workspace set. Changing it is for admins.")
                WorkspaceSection(settings, canWrite, "workspace" in state.busy, actions, { confirming = "workspace" to null }, ::run)
                TeamsSection(settings, state, canWrite, openTeam, { openTeam = it }, actions, { id -> confirming = "team" to id }, ::run)
            }
        }
    }
    confirming?.let { (kind, id) ->
        Dialog(onDismissRequest = { confirming = null }) {
            val plan = if (kind == "workspace") ConfirmPlan("Remove the workspace default?", listOf("Accounts that follow it go back to one inbox"), "Remove") else ConfirmPlan("Should this team follow the workspace?", listOf("Its members' accounts follow the workspace default again"), "Follow the workspace")
            ConfirmPlanContent(plan, { confirming = null; run { if (kind == "workspace") actions.removeWorkspace() else actions.removeTeam(id!!) } }, { confirming = null })
        }
    }
}

private fun summary(set: CategorySet) = if (!set.enabled) "Off: the inbox stays one list" else set.categories.joinToString(", ") { it.name }

@Composable
private fun WorkspaceSection(settings: CategorySettings, canWrite: Boolean, busy: Boolean, actions: CategoryActions, remove: () -> Unit, run: (suspend () -> String?) -> Unit) {
    val colors = OpendeskTheme.colors
    val current = settings.workspace
    SettingsSection("Workspace default", footer = "Everyone's accounts follow these, unless their team has its own or they choose their own.") {
        if (!canWrite) {
            SettingsRow(if (current == null) "No default set" else summary(current), subtitle = if (current != null && settings.locked) "Everyone follows the workspace or their team." else null, tag = "categories-workspace-read")
            return@SettingsSection
        }
        val start = current ?: CategorySet(false, emptyList())
        var enabled by remember(current) { mutableStateOf(start.enabled) }
        var list by remember(current) { mutableStateOf(start.categories) }
        var members by remember(current, settings.locked) { mutableStateOf(!settings.locked) }
        var line by remember(current) { mutableStateOf<String?>(null) }
        ToggleRow("Split inboxes into categories", enabled, { on -> enabled = on; if (on && list.isEmpty()) list = CategoryRules.defaultSet(settings.presets).categories }, subtitle = if (enabled) "New mail is sorted into these tabs as it arrives." else "Inboxes stay one list.", tag = "categories-ws-enabled")
        if (enabled) SetEditor("ws", list, { list = it }, settings.presets)
        ToggleRow("Members choose their own", members, { members = it }, subtitle = if (members) "Members may split their own inbox from an account's settings." else "Everyone follows the workspace or their team.", tag = "categories-ws-members")
        val set = CategorySet(enabled, list)
        val changed = set != start || members == settings.locked
        val problem = CategoryRules.problem(set)
        (line ?: problem?.takeIf { changed })?.let { ErrorText(it) }
        if (changed) PrimaryButton("Save", { run { val r = actions.saveWorkspace(set, if (members == settings.locked) !members else null); line = r?.takeIf { it != SettingsText.BUSY }; null } }, enabled = problem == null, busy = busy, tag = "categories-ws-save")
        if (current != null) TextLink("Remove the default", { if (!busy) remove() }, tag = "categories-ws-remove")
        Text("Sorting: " + if (settings.sorting == "ai") "the agent sorts new mail by each category's description." else "new mail is sorted by simple rules.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamsSection(settings: CategorySettings, state: CategoriesState, canWrite: Boolean, openTeam: String?, setOpen: (String?) -> Unit, actions: CategoryActions, remove: (String) -> Unit, run: (suspend () -> String?) -> Unit) {
    val colors = OpendeskTheme.colors
    SettingsSection("Teams", footer = if (settings.teams.size > 1) "Someone in several teams gets the first team's categories. Move a team up or down to change the order." else "A team can have categories of its own.") {
        if (settings.teams.isEmpty()) Text("No team has its own categories.", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("categories-teams-empty"))
        for ((i, t) in settings.teams.withIndex()) {
            SettingsRow(t.teamName.ifEmpty { "Team" }, subtitle = summary(t.set), tag = "categories-team-${t.teamId}")
            if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextLink(if (openTeam == t.teamId) "Close" else "Edit", { setOpen(if (openTeam == t.teamId) null else t.teamId) }, tag = "categories-team-edit-${t.teamId}")
                if (i > 0) TextLink("Move up", { run { actions.moveTeam(t.teamId, -1) } }, tag = "categories-team-up-${t.teamId}")
                if (i < settings.teams.size - 1) TextLink("Move down", { run { actions.moveTeam(t.teamId, 1) } }, tag = "categories-team-down-${t.teamId}")
                TextLink("Follow the workspace", { remove(t.teamId) }, tag = "categories-team-remove-${t.teamId}")
            }
            if (canWrite && openTeam == t.teamId) TeamEditor(t.teamId, t.teamName, t.set, settings, t.teamId in state.busy, actions, { setOpen(null) }, run)
        }
        if (canWrite) {
            val free = state.teams.teams.filter { team -> settings.teams.none { it.teamId == team.id } }
            TextLink(if (openTeam == "new") "Close" else "Add a team's own categories", { setOpen(if (openTeam == "new") null else "new"); if (openTeam != "new") actions.loadTeams() }, tag = "categories-team-add")
            if (openTeam == "new") {
                state.teams.teamsError?.let { ErrorText("The teams couldn't be loaded. $it") }
                if (state.teams.loaded && state.teams.teamsError == null && free.isEmpty()) Text("Every team has its own categories already.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (team in free) ActionChip(team.name.ifEmpty { "Team" }, { setOpen(team.id) }, tag = "categories-team-new-${team.id}") }
            }
            val chosen = openTeam?.takeIf { it != "new" && settings.teams.none { t -> t.teamId == it } }
            if (chosen != null) TeamEditor(chosen, state.teams.teams.firstOrNull { it.id == chosen }?.name.orEmpty(), CategoryRules.defaultSet(settings.presets), settings, chosen in state.busy, actions, { setOpen(null) }, run)
        }
    }
}

@Composable
private fun TeamEditor(teamId: String, name: String, set: CategorySet, settings: CategorySettings, busy: Boolean, actions: CategoryActions, close: () -> Unit, run: (suspend () -> String?) -> Unit) {
    var enabled by remember(teamId) { mutableStateOf(set.enabled) }
    var list by remember(teamId) { mutableStateOf(set.categories) }
    var line by remember(teamId) { mutableStateOf<String?>(null) }
    ToggleRow("Split ${name.ifEmpty { "this team" }}'s inboxes", enabled, { on -> enabled = on; if (on && list.isEmpty()) list = CategoryRules.defaultSet(settings.presets).categories }, subtitle = if (enabled) "New mail is sorted into these tabs as it arrives." else "This team's inboxes stay one list, whatever the workspace sets.", tag = "categories-team-enabled-$teamId")
    if (enabled) SetEditor("team-$teamId", list, { list = it }, settings.presets)
    val edited = CategorySet(enabled, list)
    val problem = CategoryRules.problem(edited)
    (line ?: problem)?.let { ErrorText(it) }
    PrimaryButton("Save", { run { val r = actions.saveTeam(teamId, edited); line = r?.takeIf { it != SettingsText.BUSY }; if (r == null) close(); null } }, enabled = problem == null, busy = busy, tag = "categories-team-save-$teamId")
    SecondaryButton("Cancel", close, tag = "categories-team-cancel-$teamId")
}

/** The categories of one set: add (from the presets the server offers, or blank), rename, colour, describe, move and remove. Primary is first, never moves and is never removed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetEditor(tag: String, list: List<Category>, onChange: (List<Category>) -> Unit, presets: List<Category>) {
    val colors = OpendeskTheme.colors
    for ((i, c) in list.withIndex()) {
        val at = "$tag-$i"
        OdTextField(if (i == 0) "Name (primary)" else "Name", c.name, { onChange(list.mapIndexed { k, x -> if (k == i) x.copy(name = it.take(60)) else x }) }, FieldKind.Name, tag = "cat-name-$at")
        OdTextArea("What belongs in it (for the agent)", c.description, { onChange(list.mapIndexed { k, x -> if (k == i) x.copy(description = it.take(CategoryRules.DESC_MAX)) else x }) }, tag = "cat-desc-$at", minLines = 1, maxLines = 3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (col in MailAccountRules.COLORS) Chip(MailAccountRules.colorTitle(col), c.color == col, { onChange(list.mapIndexed { k, x -> if (k == i) x.copy(color = col) else x }) }, tag = "cat-color-$at-$col") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (CategoryRules.canMoveUp(list, i)) TextLink("Move up", { onChange(CategoryRules.move(list, i, -1)) }, tag = "cat-up-$at")
            if (CategoryRules.canMoveDown(list, i)) TextLink("Move down", { onChange(CategoryRules.move(list, i, 1)) }, tag = "cat-down-$at")
            if (i > 0) TextLink("Remove ${c.name.ifEmpty { "this category" }}", { onChange(list.filterIndexed { k, _ -> k != i }) }, tag = "cat-remove-$at")
        }
    }
    val taken = list.map { it.name.trim().lowercase() }.toSet()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (list.size < CategoryRules.MAX) {
            for ((p, preset) in presets.withIndex()) if (preset.name.trim().lowercase() !in taken && preset.key != CategoryRules.PRIMARY && list.none { it.key != null && it.key == preset.key }) ActionChip("Add ${preset.name}", { onChange(list + preset) }, tag = "cat-preset-$tag-$p")
            ActionChip("Add a category", { onChange(list + Category(null, "", "", "gray")) }, tag = "cat-add-$tag")
        }
    }
    Text("${list.size} of ${CategoryRules.MAX} categories", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
}
