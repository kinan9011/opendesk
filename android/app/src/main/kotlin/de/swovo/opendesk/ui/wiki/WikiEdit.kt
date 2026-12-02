package de.swovo.opendesk.ui.wiki

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiRevision
import de.swovo.opendesk.core.model.WikiText
import de.swovo.opendesk.core.model.WikiTrashedPage
import de.swovo.opendesk.core.stores.SaverState
import de.swovo.opendesk.core.stores.SaverStatus
import de.swovo.opendesk.core.stores.WikiDeleteRule
import de.swovo.opendesk.core.stores.UndoToken
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.core.support.WikiEmoji
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.kb.KbBodyEditor
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** The emoji the picker offers: every one is a valid page icon (a test holds that). */
val WIKI_PICKER_EMOJI: List<String> = listOf(
    "📄", "📝", "📚", "📖", "📌", "📎", "📋", "📊", "📈", "🗂️", "🗒️", "🧾", "🛠️", "⚙️", "🔧", "🔒", "🔑", "🚨", "⚠️", "✅", "❌", "💡", "🎯", "🚀", "⭐", "❤️", "🔥", "🌱", "🧭", "🏷️", "👥", "🙋", "📞", "✉️", "💬", "🕐", "📅", "🧪", "🎓", "🏁",
)

@Composable
fun SaveStatusText(status: SaverStatus, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val (text, color) = when (status) {
        SaverStatus.Saved -> R.string.wiki_status_saved to c.fg3
        SaverStatus.Dirty -> R.string.wiki_status_dirty to c.fg3
        SaverStatus.Saving -> R.string.wiki_status_saving to c.fg3
        SaverStatus.Error -> R.string.wiki_status_error to c.warnText
        SaverStatus.Conflict -> R.string.wiki_status_conflict to c.warnText
        SaverStatus.Forbidden -> R.string.wiki_status_forbidden to c.dangerFg
        SaverStatus.Deleted -> R.string.wiki_status_deleted to c.dangerFg
    }
    Text(stringResource(text), style = MaterialTheme.typography.labelSmall, color = color, modifier = modifier.testTag("wiki-save-status"))
}

class EditorActions(val onTitle: (String) -> Unit, val onIcon: (String) -> Unit, val onBody: (String) -> Unit, val onKeepMine: () -> Unit, val onUseTheirs: () -> Unit, val onDone: () -> Unit)

/** The page being edited: its title, icon and body (markdown, when the stored body round-trips), a status of the autosave, and the choice after a conflict. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WikiPageEditor(state: SaverState, bodyEditable: Boolean, env: RichEnv, actions: EditorActions, modifier: Modifier = Modifier) {
    var pickIcon by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("wiki-editor"), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionChip(if (WikiEmoji.valid(state.draft.icon)) state.draft.icon else stringResource(R.string.wiki_icon), { pickIcon = !pickIcon }, tag = "wiki-icon-button")
            SaveStatusText(state.status, Modifier.weight(1f))
            ActionChip(stringResource(R.string.wiki_done), actions.onDone, tag = "wiki-done", emphasised = true)
        }
        if (pickIcon) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("wiki-icon-picker")) {
            Chip(stringResource(R.string.wiki_icon_none), state.draft.icon.isEmpty(), { actions.onIcon(""); pickIcon = false }, tag = "wiki-icon-none")
            WIKI_PICKER_EMOJI.forEach { e -> Chip(e, state.draft.icon == e, { actions.onIcon(e); pickIcon = false }, tag = "wiki-icon-$e") }
        }
        OutlinedTextField(state.draft.title, { actions.onTitle(it.take(WikiText.MAX_TITLE)) }, label = { Text(stringResource(R.string.wiki_title_field)) }, singleLine = true, modifier = Modifier.fillMaxWidth().trackTyping().testTag("wiki-title-field"))
        if (state.status == SaverStatus.Conflict) Column(Modifier.testTag("wiki-conflict"), Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.wiki_status_conflict), color = OpendeskTheme.colors.warnText, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.wiki_conflict_keep_mine), actions.onKeepMine, Modifier.weight(1f), tag = "wiki-keep-mine")
                SecondaryButton(stringResource(R.string.wiki_conflict_use_theirs), actions.onUseTheirs, Modifier.weight(1f), tag = "wiki-use-theirs")
            }
        }
        if (bodyEditable) KbBodyEditor(state.draft.body.orEmpty(), actions.onBody, env, "wiki-preview:${state.page.id}")
    }
}

/** Everything the page menu can do; an action the person may not take is null and is not shown. */
class PageMenuActions(
    val favorite: Boolean, val onFavorite: (() -> Unit)?, val onSubpage: (() -> Unit)?, val onDuplicate: (() -> Unit)?, val onTemplate: (() -> Unit)?, val onMove: (() -> Unit)?,
    val onCopyLink: () -> Unit, val onHistory: () -> Unit, val onArticle: (() -> Unit)?, val verified: Boolean, val onVerify: (() -> Unit)?, val following: Boolean, val onFollow: (() -> Unit)?,
    val onTrash: (() -> Unit)?, val onWeb: () -> Unit,
    /** Why Move to trash is not offered (the server's rule on who may delete, mirrored), or null. */
    val trashReason: String? = null,
    /** Moves the page (with its subpages) to the other area; null when not offered. */
    val onMoveArea: (() -> Unit)? = null,
    val moveAreaLabel: Int = R.string.wiki_menu_to_pages,
)

/** The page menu: a popover that closes on a tap outside and on Escape. */
@Composable
fun WikiPageMenu(expanded: Boolean, onDismiss: () -> Unit, a: PageMenuActions) {
    DropdownMenu(expanded, onDismiss, modifier = Modifier.testTag("wiki-menu")) {
        @Composable fun item(label: Int, tag: String, run: (() -> Unit)?) { if (run != null) DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { onDismiss(); run() }, modifier = Modifier.testTag(tag)) }
        item(if (a.favorite) R.string.wiki_menu_unfavorite else R.string.wiki_menu_favorite, "menu-favorite", a.onFavorite)
        item(R.string.wiki_menu_subpage, "menu-subpage", a.onSubpage); item(R.string.wiki_menu_duplicate, "menu-duplicate", a.onDuplicate); item(R.string.wiki_menu_template, "menu-template", a.onTemplate)
        item(R.string.wiki_menu_move, "menu-move", a.onMove); item(a.moveAreaLabel, "menu-move-area", a.onMoveArea); item(R.string.wiki_menu_copy_link, "menu-copy-link", a.onCopyLink); item(R.string.wiki_menu_history, "menu-history", a.onHistory)
        item(R.string.wiki_menu_article, "menu-article", a.onArticle)
        item(if (a.verified) R.string.wiki_menu_unverify else R.string.wiki_menu_verify, "menu-verify", a.onVerify)
        item(if (a.following) R.string.wiki_menu_unfollow else R.string.wiki_menu_follow, "menu-follow", a.onFollow)
        item(R.string.wiki_menu_web, "menu-web", a.onWeb); item(R.string.wiki_menu_trash, "menu-trash", a.onTrash)
        a.trashReason?.let { DropdownMenuItem(text = { Text(it, style = MaterialTheme.typography.bodySmall) }, enabled = false, onClick = {}, modifier = Modifier.testTag("menu-trash-reason")) }
    }
}

/** The new page sheet: a title, what kind, and where it goes (the workspace, the person's own, or a teamspace; a subpage lives where its parent does). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewPageContent(parentTitle: String?, teams: List<Pair<String, String>>, area: WikiArea, creating: Boolean, error: String?, onCreate: (title: String, kind: String, space: String, teamId: String?) -> Unit, onCancel: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("page") }
    var space by remember { mutableStateOf("workspace") }
    var team by remember { mutableStateOf<String?>(null) }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("wiki-new-page")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.wiki_new_title) + (parentTitle?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(title, { title = it.take(WikiText.MAX_TITLE) }, singleLine = true, label = { Text(stringResource(R.string.wiki_title_field)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("new-title"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(stringResource(R.string.wiki_new_kind_page), kind == "page", { kind = "page" }, tag = "new-kind-page")
                Chip(stringResource(R.string.wiki_new_kind_database), kind == "database", { kind = "database" }, tag = "new-kind-database")
                Chip(stringResource(R.string.wiki_new_kind_canvas), kind == "canvas", { kind = "canvas" }, tag = "new-kind-canvas")
            }
            if (parentTitle == null) {
                Text(stringResource(R.string.wiki_new_where), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(stringResource(R.string.wiki_section_workspace), space == "workspace", { space = "workspace"; team = null }, tag = "new-space-workspace")
                    Chip(stringResource(R.string.wiki_section_private), space == "private", { space = "private"; team = null }, tag = "new-space-private")
                    teams.forEach { (id, name) -> Chip(name, space == "team" && team == id, { space = "team"; team = id }, tag = "new-space-$id") }
                }
            }
            error?.let { Text(it, color = OpendeskTheme.colors.dangerFg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("new-error")) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.wiki_new_create), { onCreate(title, kind, space, team) }, Modifier.weight(1f), enabled = !creating, tag = "new-create")
                SecondaryButton(stringResource(R.string.kb_form_cancel), onCancel, Modifier.weight(1f), tag = "new-cancel")
            }
        }
    }
}

/** The versions of a page, newest first; restoring one puts its title, icon and body back as a new version. */
@Composable
fun HistoryContent(revisions: List<WikiRevision>?, nowMs: Long, onRestore: ((String) -> Unit)?, onClose: () -> Unit) {
    val c = OpendeskTheme.colors
    Surface(shape = RoundedCornerShape(Radius.Panel), color = c.raised, modifier = Modifier.testTag("wiki-history")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wiki_history_title), style = MaterialTheme.typography.titleMedium)
            when {
                revisions == null -> Text("…")
                revisions.isEmpty() -> Text(stringResource(R.string.wiki_history_empty), color = c.fg3, modifier = Modifier.testTag("wiki-history-empty"))
                else -> LazyColumn(Modifier.fillMaxWidth()) {
                    items(revisions, key = { it.id }) { r ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("revision-${r.id}"), Arrangement.spacedBy(2.dp)) {
                            Text(WikiText.title(r.title), style = MaterialTheme.typography.bodyMedium)
                            Text("${r.author?.displayName.orEmpty()} ${RelativeTime.ago(r.updatedAt, nowMs)}".trim(), style = MaterialTheme.typography.labelSmall, color = c.fg3)
                            onRestore?.let { restore -> ActionChip(stringResource(R.string.wiki_history_restore), { restore(r.id) }, tag = "restore-${r.id}") }
                        }
                        HorizontalDivider(color = c.line)
                    }
                }
            }
            SecondaryButton(stringResource(R.string.action_close), onClose, tag = "wiki-history-close")
        }
    }
}

/** The trash of an area: each page with what went with it and when it is purged, Restore and Delete for good (the latter only where the rules allow it). */
@Composable
fun TrashContent(items: List<WikiTrashedPage>?, rule: (WikiTrashedPage) -> WikiDeleteRule, onRestore: (String) -> Unit, onDelete: (String) -> Unit, onClose: () -> Unit, message: String? = null) {
    val c = OpendeskTheme.colors
    Surface(shape = RoundedCornerShape(Radius.Panel), color = c.raised, modifier = Modifier.testTag("wiki-trash-list")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wiki_trash), style = MaterialTheme.typography.titleMedium)
            message?.let { Text(it, color = c.warnText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("trash-message")) }
            when {
                items == null -> Text("…")
                items.isEmpty() -> EmptyState(stringResource(R.string.wiki_trash_empty_title), stringResource(R.string.wiki_trash_empty_body))
                else -> LazyColumn(Modifier.fillMaxWidth()) {
                    items(items, key = { it.id }) { page ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("trashed-${page.id}"), Arrangement.spacedBy(2.dp)) {
                            Text(page.displayTitle, style = MaterialTheme.typography.bodyMedium)
                            if (page.subpages > 0) Text(stringResource(R.string.wiki_trash_subpages, page.subpages), style = MaterialTheme.typography.labelSmall, color = c.fg3)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ActionChip(stringResource(R.string.wiki_trash_restore), { onRestore(page.id) }, tag = "trash-restore-${page.id}")
                                val r = rule(page)
                                if (r == WikiDeleteRule.Yes) ActionChip(stringResource(R.string.wiki_trash_delete), { onDelete(page.id) }, tag = "trash-delete-${page.id}")
                                else if (r != WikiDeleteRule.No) Text(stringResource(R.string.wiki_trash_cannot_delete), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("trash-cannot-${page.id}"))
                            }
                        }
                        HorizontalDivider(color = c.line)
                    }
                }
            }
            SecondaryButton(stringResource(R.string.action_close), onClose, tag = "wiki-trash-close")
        }
    }
}

/** What follows a move to the trash: a line and Undo for exactly the page that was moved (the token names it), until it is used or dismissed. */
@Composable
fun UndoBanner(token: UndoToken?, message: String?, onUndo: (UndoToken) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (token == null && message == null) return
    val c = OpendeskTheme.colors
    Surface(shape = RoundedCornerShape(Radius.Control), color = c.inverse, modifier = modifier.fillMaxWidth().padding(12.dp).testTag("wiki-undo")) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(message ?: stringResource(R.string.wiki_trashed), color = c.inverseFg, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (token != null) Text(stringResource(R.string.wiki_undo), color = c.inverseFg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.tap { onUndo(token) }.padding(8.dp).testTag("wiki-undo-button"))
            Text("×", color = c.inverseFg, modifier = Modifier.tap(onClick = onDismiss).padding(8.dp).testTag("wiki-undo-dismiss"))
        }
    }
}

/** A comment box: the text stays until the comment was sent (a failed send keeps it for a retry), and Send is off while one is out. */
@Composable
fun CommentComposer(text: String, onText: (String) -> Unit, sending: Boolean, onSend: () -> Unit, modifier: Modifier = Modifier, tag: String = "wiki-comment") {
    Column(modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(text, onText, minLines = 2, placeholder = { Text(stringResource(R.string.wiki_comment_hint)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("$tag-field"))
        PrimaryButton(stringResource(if (sending) R.string.wiki_comment_sending else R.string.wiki_comment_send), onSend, enabled = text.isNotBlank() && !sending, tag = "$tag-send")
    }
}

/** The templates the person may use: each can start a new page (a copy with its subpages). */
@Composable
fun TemplatesContent(items: List<de.swovo.opendesk.core.model.WikiNode>?, onUse: (String) -> Unit, onClose: () -> Unit) {
    val c = OpendeskTheme.colors
    Surface(shape = RoundedCornerShape(Radius.Panel), color = c.raised, modifier = Modifier.testTag("wiki-templates-list")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wiki_templates_title), style = MaterialTheme.typography.titleMedium)
            when {
                items == null -> Text("…")
                items.isEmpty() -> Text(stringResource(R.string.wiki_templates_empty), color = c.fg3, modifier = Modifier.testTag("wiki-templates-empty"))
                else -> LazyColumn(Modifier.fillMaxWidth()) {
                    items(items, key = { it.id }) { t ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("template-${t.id}"), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(t.displayTitle, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            ActionChip(stringResource(R.string.wiki_template_use), { onUse(t.id) }, tag = "template-use-${t.id}")
                        }
                        HorizontalDivider(color = c.line)
                    }
                }
            }
            SecondaryButton(stringResource(R.string.action_close), onClose, tag = "wiki-templates-close")
        }
    }
}
