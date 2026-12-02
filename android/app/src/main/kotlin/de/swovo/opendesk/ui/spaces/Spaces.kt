package de.swovo.opendesk.ui.spaces

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.EverywhereList
import de.swovo.opendesk.core.model.MailThread
import de.swovo.opendesk.core.model.Space
import de.swovo.opendesk.core.model.SpaceColor
import de.swovo.opendesk.core.model.SpaceItem
import de.swovo.opendesk.core.model.SpaceKinds
import de.swovo.opendesk.core.model.SpaceSection
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.stores.EverywhereRow
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.SelectBox
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** A row of a Space as the screen shows it: a label from what the app knows (or the person's own name for it), and the workspace it belongs to. */
data class SpaceRowView(val item: SpaceItem, val label: String, val workspaceName: String?, val numbered: Int?)

class SpaceScreenCallbacks(val onSwitch: () -> Unit, val onEdit: () -> Unit, val onNew: () -> Unit, val onRow: (SpaceItem) -> Unit, val onCollapse: (String, Boolean) -> Unit)

/** The picked Space: its sections and rows. A row the app cannot name or reach is skipped, never an error. */
@Composable
fun SpaceScreenContent(space: Space?, rows: (SpaceItem) -> SpaceRowView?, cb: SpaceScreenCallbacks, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxSize().testTag("space-screen")) {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(space?.name ?: stringResource(R.string.spaces_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            ActionChip(stringResource(R.string.spaces_switch), cb.onSwitch, tag = "space-switch")
            if (space != null) ActionChip(stringResource(R.string.spaces_edit), cb.onEdit, tag = "space-edit")
        }
        if (space == null) EmptyState(stringResource(R.string.spaces_empty_title), stringResource(R.string.spaces_empty_body), action = { PrimaryButton(stringResource(R.string.spaces_new), cb.onNew, tag = "space-new") })
        else LazyColumn(Modifier.fillMaxSize()) {
            space.sections.forEach { sec ->
                item(key = "h-${sec.id}") {
                    Text(sec.title.ifEmpty { " " }, style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.fillMaxWidth().tap { cb.onCollapse(sec.id, !sec.collapsed) }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("space-section-${sec.id}"))
                }
                if (!sec.collapsed) items(sec.items.mapNotNull(rows), key = { "r-${sec.id}-${it.item.kind}-${it.item.workspaceId}-${it.item.id}" }) { r ->
                    Row(Modifier.fillMaxWidth().tap { cb.onRow(r.item) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("space-row-${r.item.kind}-${r.item.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(r.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        r.workspaceName?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.fg3, maxLines = 1) }
                        r.numbered?.takeIf { it > 0 }?.let { Text("$it", style = MaterialTheme.typography.labelSmall, color = c.fg3) }
                    }
                    HorizontalDivider(color = c.line)
                }
            }
        }
    }
}

/** The switcher: the person's Spaces, their workspaces, and the Everywhere lists. */
@Composable
fun SpaceSwitcherContent(spaces: List<Space>, activeId: String?, workspaces: List<Pair<String, String>>, currentWorkspaceId: String?, showEverywhere: Boolean, onSpace: (String) -> Unit, onWorkspace: (String) -> Unit, onEverywhere: (EverywhereList) -> Unit, onNew: () -> Unit) {
    val c = OpendeskTheme.colors
    Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(Radius.Panel), color = c.raised, modifier = Modifier.testTag("space-switcher")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            Text(stringResource(R.string.spaces_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            spaces.forEach { s -> MenuRow(s.name, icon = Icons.Outlined.Workspaces, checked = s.id == activeId, selected = s.id == activeId, tag = "switch-space-${s.id}", onClick = { onSpace(s.id) }) }
            MenuRow(stringResource(R.string.spaces_new), icon = Icons.Outlined.Add, tag = "switch-new", onClick = onNew)
            if (workspaces.size > 1) {
                Text(stringResource(R.string.spaces_workspaces), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() })
                workspaces.forEach { (id, name) -> MenuRow(name, icon = Icons.Outlined.Business, checked = id == currentWorkspaceId, selected = id == currentWorkspaceId, tag = "switch-workspace-$id", onClick = { onWorkspace(id) }) }
            }
            if (showEverywhere) {
                Text(stringResource(R.string.spaces_everywhere), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() })
                MenuRow(stringResource(R.string.spaces_everywhere_mine), icon = Icons.Outlined.Inbox, tag = "switch-everywhere-mine", onClick = { onEverywhere(EverywhereList.Mine) })
                MenuRow(stringResource(R.string.spaces_everywhere_mail), icon = Icons.Outlined.Mail, tag = "switch-everywhere-mail", onClick = { onEverywhere(EverywhereList.Mail) })
            }
        }
    }
}

/** The Everywhere list: rows from every workspace, newest first; a row opens in its own workspace. */
@Composable
fun EverywhereContent(list: EverywhereList, tickets: List<EverywhereRow<Ticket>>, threads: List<EverywhereRow<MailThread>>, workspaceName: (String) -> String, failed: Int, loaded: Boolean, onTicket: (EverywhereRow<Ticket>) -> Unit, onThread: (EverywhereRow<MailThread>) -> Unit, onClose: () -> Unit) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxSize().testTag("everywhere")) {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(stringResource(if (list == EverywhereList.Mine) R.string.spaces_everywhere_mine else R.string.spaces_everywhere_mail), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            ActionChip(stringResource(R.string.action_close), onClose, tag = "everywhere-close")
        }
        if (failed > 0) Text(stringResource(R.string.spaces_everywhere_failed, failed), style = MaterialTheme.typography.labelMedium, color = c.dangerFg, modifier = Modifier.padding(horizontal = 16.dp).testTag("everywhere-failed"))
        if (loaded && tickets.isEmpty() && threads.isEmpty()) EmptyState(stringResource(R.string.spaces_everywhere_empty), "")
        LazyColumn(Modifier.fillMaxSize()) {
            items(tickets, key = { "t-${it.workspaceId}-${it.item.id}" }) { r ->
                Column(Modifier.fillMaxWidth().tap { onTicket(r) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("everywhere-ticket-${r.item.id}")) {
                    Text(r.item.displaySubject, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(workspaceName(r.workspaceId), style = MaterialTheme.typography.labelSmall, color = c.fg3)
                }
                HorizontalDivider(color = c.line)
            }
            items(threads, key = { "m-${it.workspaceId}-${it.item.id}" }) { r ->
                Column(Modifier.fillMaxWidth().tap { onThread(r) }.padding(horizontal = 16.dp, vertical = 10.dp).testTag("everywhere-thread-${r.item.id}")) {
                    Text(r.item.displaySubject, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(workspaceName(r.workspaceId), style = MaterialTheme.typography.labelSmall, color = c.fg3)
                }
                HorizontalDivider(color = c.line)
            }
        }
    }
}

/** A row the person can add to a Space, offered by the editor. */
data class AddableRow(val item: SpaceItem, val label: String)

class SpaceEditorCallbacks(val onSave: (Space) -> Unit, val onCancel: () -> Unit, val onDelete: (() -> Unit)?, val onDuplicate: (() -> Unit)?)

/**
 * Edits a copy of a Space in memory (nothing is kept until Save): its name, colour, sections and rows, with up and down in place of dragging.
 * The limits of contracts/spaces.md are enforced by the store when it saves.
 */
@Composable
fun SpaceEditorContent(initial: Space, addable: List<AddableRow>, error: String?, cb: SpaceEditorCallbacks) {
    var space by remember(initial.id) { mutableStateOf(initial) }
    var adding by remember { mutableStateOf<String?>(null) }
    val c = OpendeskTheme.colors
    Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(Radius.Panel), color = c.raised, modifier = Modifier.testTag("space-editor")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(space.name, { space = space.copy(name = it) }, label = { Text(stringResource(R.string.spaces_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("space-name"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { SpaceColor.entries.forEach { col -> Chip(col.name, space.color == col, { space = space.copy(color = col) }, tag = "space-color-${col.name}") } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { SelectBox(space.marks, { space = space.copy(marks = it) }, stringResource(R.string.spaces_marks), tag = "space-marks"); Text(stringResource(R.string.spaces_marks), style = MaterialTheme.typography.bodySmall) }
            space.sections.forEachIndexed { si, sec ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("editor-section-${sec.id}"), Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(sec.title, { t -> space = space.copy(sections = space.sections.mapIndexed { i, s -> if (i == si) s.copy(title = t.take(40)) else s }) }, label = { Text(stringResource(R.string.spaces_section)) }, singleLine = true, modifier = Modifier.weight(1f))
                        ActionChip(stringResource(R.string.spaces_up), { if (si > 0) space = space.copy(sections = space.sections.toMutableList().also { java.util.Collections.swap(it, si, si - 1) }) }, tag = "section-up-${sec.id}")
                        ActionChip(stringResource(R.string.spaces_down), { if (si < space.sections.lastIndex) space = space.copy(sections = space.sections.toMutableList().also { java.util.Collections.swap(it, si, si + 1) }) }, tag = "section-down-${sec.id}")
                        ActionChip(stringResource(R.string.spaces_remove), { space = space.copy(sections = space.sections.filterIndexed { i, _ -> i != si }) }, tag = "section-remove-${sec.id}")
                    }
                    sec.items.forEachIndexed { ii, item ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(item.name ?: addable.firstOrNull { it.item.kind == item.kind && it.item.id == item.id && it.item.workspaceId == item.workspaceId }?.label ?: item.kind, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            ActionChip(stringResource(R.string.spaces_up), { if (ii > 0) space = space.copy(sections = space.sections.mapIndexed { i, s -> if (i == si) s.copy(items = s.items.toMutableList().also { l -> java.util.Collections.swap(l, ii, ii - 1) }) else s }) }, tag = "item-up-${sec.id}-$ii")
                            ActionChip(stringResource(R.string.spaces_down), { if (ii < sec.items.lastIndex) space = space.copy(sections = space.sections.mapIndexed { i, s -> if (i == si) s.copy(items = s.items.toMutableList().also { l -> java.util.Collections.swap(l, ii, ii + 1) }) else s }) }, tag = "item-down-${sec.id}-$ii")
                            ActionChip(stringResource(R.string.spaces_remove), { space = space.copy(sections = space.sections.mapIndexed { i, s -> if (i == si) s.copy(items = s.items.filterIndexed { j, _ -> j != ii }) else s }) }, tag = "item-remove-${sec.id}-$ii")
                        }
                    }
                    Chip(stringResource(R.string.spaces_add_row), adding == sec.id, { adding = if (adding == sec.id) null else sec.id }, tag = "section-add-row-${sec.id}")
                    if (adding == sec.id) addable.forEach { a ->
                        Text(a.label, modifier = Modifier.fillMaxWidth().tap { space = space.copy(sections = space.sections.mapIndexed { i, s -> if (i == si) s.copy(items = s.items + a.item) else s }); adding = null }.padding(8.dp).testTag("addable-${a.item.kind}-${a.item.id}"))
                    }
                }
            }
            ActionChip(stringResource(R.string.spaces_add_section), { space = space.copy(sections = space.sections + SpaceSection("s-" + java.util.UUID.randomUUID().toString().take(8))) }, tag = "space-add-section")
            error?.let { Text(it, color = c.dangerFg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("space-editor-error")) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_cancel), cb.onCancel, Modifier.weight(1f), tag = "space-cancel")
                PrimaryButton(stringResource(R.string.action_save), { cb.onSave(space) }, Modifier.weight(1f), tag = "space-save")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cb.onDuplicate?.let { SecondaryButton(stringResource(R.string.spaces_duplicate), it, Modifier.weight(1f), tag = "space-duplicate") }
                cb.onDelete?.let { SecondaryButton(stringResource(R.string.spaces_delete), it, Modifier.weight(1f), tag = "space-delete") }
            }
        }
    }
}
