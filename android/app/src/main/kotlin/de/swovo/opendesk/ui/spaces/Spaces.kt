package de.swovo.opendesk.ui.spaces

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.ui.text.font.FontWeight
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.GlassCircleButton
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.directory.ListRow
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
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
    ChromeScreen(
        modifier = modifier.testTag("space-screen"),
        header = {
            GlassHeaderBar(
                title = space?.name ?: stringResource(R.string.spaces_title), subtitle = space?.let { s -> "${s.sections.sumOf { it.items.size }} rows" },
                trailing = {
                    GlassCircleButton(Icons.Outlined.Workspaces, stringResource(R.string.spaces_switch), cb.onSwitch, tag = "space-switch")
                    if (space != null) GlassCircleButton(Icons.Outlined.Edit, stringResource(R.string.spaces_edit), cb.onEdit, tag = "space-edit")
                },
            )
        },
    ) {
        if (space == null) EmptyState(stringResource(R.string.spaces_empty_title), stringResource(R.string.spaces_empty_body), icon = Icons.Outlined.Workspaces, action = { InkButton(stringResource(R.string.spaces_new), cb.onNew, fullWidth = false, tag = "space-new") })
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
            space.sections.forEach { sec ->
                item(key = "h-${sec.id}") {
                    Row(Modifier.fillMaxWidth().tap { cb.onCollapse(sec.id, !sec.collapsed) }.padding(horizontal = 16.dp, vertical = 8.dp).testTag("space-section-${sec.id}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(if (sec.collapsed) Icons.Outlined.ChevronRight else Icons.Outlined.ExpandMore, contentDescription = if (sec.collapsed) "Collapsed" else "Expanded", tint = c.fg3, modifier = Modifier.size(14.dp))
                        Text(sec.title.ifEmpty { " " }, style = OdType.mono(12f, FontWeight.Medium), color = c.fg3)
                    }
                }
                if (!sec.collapsed) items(sec.items.mapNotNull(rows), key = { "r-${sec.id}-${it.item.kind}-${it.item.workspaceId}-${it.item.id}" }) { r ->
                    Row(Modifier.fillMaxWidth().tap { cb.onRow(r.item) }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("space-row-${r.item.kind}-${r.item.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(r.label, style = OdType.text(15f, FontWeight.Medium), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        r.workspaceName?.let { Text(it, style = OdType.mono(11.5f), color = c.fg3, maxLines = 1) }
                        r.numbered?.takeIf { it > 0 }?.let { Text("$it", style = OdType.mono(12f), color = c.fg3) }
                    }
                    Hairline(inset = 16.dp)
                }
            }
        }
    }
}

/** The switcher: the person's Spaces, their workspaces, and the Everywhere lists. */
@Composable
fun SpaceSwitcherContent(spaces: List<Space>, activeId: String?, workspaces: List<Pair<String, String>>, currentWorkspaceId: String?, showEverywhere: Boolean, onSpace: (String) -> Unit, onWorkspace: (String) -> Unit, onEverywhere: (EverywhereList) -> Unit, onNew: () -> Unit) {
    val c = OpendeskTheme.colors
    Box(Modifier.fillMaxWidth().testTag("space-switcher")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            SheetHeader(stringResource(R.string.spaces_title))
            spaces.forEach { s -> MenuRow(s.name, icon = Icons.Outlined.Workspaces, checked = s.id == activeId, selected = s.id == activeId, tag = "switch-space-${s.id}", onClick = { onSpace(s.id) }) }
            MenuRow(stringResource(R.string.spaces_new), icon = Icons.Outlined.Add, tag = "switch-new", onClick = onNew)
            if (workspaces.size > 1) {
                SectionLabel(stringResource(R.string.spaces_workspaces), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
                workspaces.forEach { (id, name) -> MenuRow(name, icon = Icons.Outlined.Business, checked = id == currentWorkspaceId, selected = id == currentWorkspaceId, tag = "switch-workspace-$id", onClick = { onWorkspace(id) }) }
            }
            if (showEverywhere) {
                SectionLabel(stringResource(R.string.spaces_everywhere), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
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
    ChromeScreen(
        modifier = Modifier.testTag("everywhere"),
        header = {
            GlassHeaderBar(
                title = stringResource(if (list == EverywhereList.Mine) R.string.spaces_everywhere_mine else R.string.spaces_everywhere_mail), onMenu = null,
                trailing = { GlassCircleButton(Icons.Outlined.Close, stringResource(R.string.action_close), onClose, tag = "everywhere-close") },
            )
        },
    ) {
        if (failed > 0) Notice(stringResource(R.string.spaces_everywhere_failed, failed), Modifier.padding(16.dp).testTag("everywhere-failed"), hue = Hue.Red, icon = Icons.Outlined.ErrorOutline)
        if (loaded && tickets.isEmpty() && threads.isEmpty()) EmptyState(stringResource(R.string.spaces_everywhere_empty), "", icon = Icons.Outlined.Workspaces)
        else if (!loaded) SkeletonRows(rows = 4)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
            items(tickets, key = { "t-${it.workspaceId}-${it.item.id}" }) { r ->
                ListRow(tag = "everywhere-ticket-${r.item.id}", onClick = { onTicket(r) }) {
                    Text(r.item.displaySubject, style = OdType.text(15f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(workspaceName(r.workspaceId), style = OdType.mono(11.5f), color = c.fg3)
                }
                Hairline(inset = 16.dp)
            }
            items(threads, key = { "m-${it.workspaceId}-${it.item.id}" }) { r ->
                ListRow(tag = "everywhere-thread-${r.item.id}", onClick = { onThread(r) }) {
                    Text(r.item.displaySubject, style = OdType.text(15f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(workspaceName(r.workspaceId), style = OdType.mono(11.5f), color = c.fg3)
                }
                Hairline(inset = 16.dp)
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
    Box(Modifier.fillMaxWidth().testTag("space-editor")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(space.name, { space = space.copy(name = it) }, label = { Text(stringResource(R.string.spaces_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("space-name"))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { SpaceColor.entries.forEach { col -> Chip(col.name, space.color == col, { space = space.copy(color = col) }, tag = "space-color-${col.name}") } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { SelectBox(space.marks, { space = space.copy(marks = it) }, stringResource(R.string.spaces_marks), tag = "space-marks"); Text(stringResource(R.string.spaces_marks), style = OdType.callout, color = c.fg) }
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
            error?.let { Notice(it, Modifier.testTag("space-editor-error"), hue = Hue.Red) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(stringResource(R.string.action_cancel), cb.onCancel, Modifier.weight(1f), tag = "space-cancel")
                InkButton(stringResource(R.string.action_save), { cb.onSave(space) }, Modifier.weight(1f), tag = "space-save")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                cb.onDuplicate?.let { OutlineButton(stringResource(R.string.spaces_duplicate), it, Modifier.weight(1f), tag = "space-duplicate") }
                cb.onDelete?.let { OutlineButton(stringResource(R.string.spaces_delete), it, Modifier.weight(1f), tag = "space-delete") }
            }
        }
    }
}
