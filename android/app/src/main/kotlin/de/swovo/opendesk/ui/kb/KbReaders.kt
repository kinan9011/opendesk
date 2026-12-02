package de.swovo.opendesk.ui.kb

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.stores.RecordState
import de.swovo.opendesk.core.support.KbMarkdown
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuItems
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.MenuTone
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.directory.ChipFlow
import de.swovo.opendesk.ui.directory.DetailScreen
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.richhtml.RichHtml
import de.swovo.opendesk.ui.richhtml.RichKind
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

class RecordActions(
    val onClose: (() -> Unit)?,
    val onEdit: (() -> Unit)?,
    val onEditOnWeb: (() -> Unit)?,
    val onDelete: (() -> Unit)?,
    val onOpenPublic: (() -> Unit)?,
    val onRetry: () -> Unit,
)

/** What a gone, loading or failed record shows (nothing of the record is kept in the gone case), under the page header with its back circle. */
@Composable
internal fun RecordStatus(loading: Boolean, gone: Boolean, error: String?, hasRecord: Boolean, retry: () -> Unit, title: String = "", onBack: (() -> Unit)? = null, content: @Composable () -> Unit) {
    when {
        gone -> DetailScreen(title, onBack) { EmptyState(stringResource(R.string.kb_gone_title), stringResource(R.string.kb_gone_body), Modifier.testTag("kb-gone"), icon = Icons.Outlined.MenuBook) }
        !hasRecord && error != null -> DetailScreen(title, onBack) { EmptyState(error, "", icon = Icons.Outlined.MenuBook, action = { OutlineButton(stringResource(R.string.action_try_again), retry, fullWidth = false, height = 38.dp, tag = "kb-detail-retry") }) }
        !hasRecord -> DetailScreen(title, onBack) { if (loading) SkeletonRows(rows = 3) }
        else -> content()
    }
}

/** The title, the pills and the facts of a record: the top of an article or an entry. */
@Composable
private fun RecordHead(title: String, pills: @Composable () -> Unit, meta: String, excerpt: String) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        Text(title, style = OdType.text(24f, FontWeight.SemiBold, -0.02f), color = c.fg, modifier = Modifier.semantics { heading() })
        ChipFlow { pills() }
        Text(meta, style = OdType.footnote, color = c.fg3)
        if (excerpt.isNotBlank()) Text(excerpt, style = OdType.body, color = c.fg2)
    }
}

/** One article read-only: its facts, then the stored body in the sandboxed view. Editing needs a body that survives the text editor exactly, else it is the web's. */
@Composable
fun KbArticleContent(state: RecordState<KbArticle>, collection: KbCollection?, env: RichEnv, nowMs: Long, canWrite: Boolean, actions: RecordActions, modifier: Modifier = Modifier) {
    RecordStatus(state.loading, state.gone, state.error, state.record != null, actions.onRetry, "Article", actions.onClose) {
        val a = state.record!!
        val who = a.author?.displayName
        val ago = RelativeTime.ago(a.updatedAt, nowMs)
        DetailScreen("Article", actions.onClose, modifier, tag = "kb-article") {
            RecordHead(
                a.displayTitle,
                {
                    TonePill(stringResource(if (a.status == KbStatus.Published) R.string.kb_status_published else R.string.kb_status_draft), if (a.status == KbStatus.Published) Hue.Green else Hue.Amber)
                    collection?.let { TonePill(it.name, Hue.Gray) }
                    TonePill(stringResource(R.string.kb_views, a.views), Hue.Gray)
                },
                if (who != null) stringResource(R.string.kb_author_updated, who, ago) else stringResource(R.string.kb_updated, ago),
                a.excerpt,
            )
            Column(Modifier.padding(horizontal = 16.dp)) { Panel { Column(Modifier.padding(14.dp)) { RichHtml(a.bodyHtml, "kb:${a.id}", env, RichKind.Article) } } }
            Actions(canWrite, KbMarkdown.toMarkdown(a.bodyHtml) != null, stringResource(R.string.kb_articles).lowercase().removeSuffix("s"), actions)
        }
    }
}

/** One changelog entry, as an article. */
@Composable
fun ChangelogEntryContent(state: RecordState<ChangelogEntry>, env: RichEnv, nowMs: Long, canWrite: Boolean, actions: RecordActions, modifier: Modifier = Modifier) {
    RecordStatus(state.loading, state.gone, state.error, state.record != null, actions.onRetry, "Update", actions.onClose) {
        val e = state.record!!
        val entryState = e.state(nowMs)
        DetailScreen("Update", actions.onClose, modifier, tag = "log-entry") {
            RecordHead(
                e.displayTitle,
                {
                    TonePill(stateLabel(entryState), changelogHue(entryState))
                    e.categories.forEach { TonePill(it, Hue.Gray) }
                },
                stringResource(R.string.kb_dated, e.sortDate.take(10)),
                e.excerpt,
            )
            Column(Modifier.padding(horizontal = 16.dp)) { Panel { Column(Modifier.padding(14.dp)) { RichHtml(e.bodyHtml, "log:${e.id}", env, RichKind.Article) } } }
            Actions(canWrite, KbMarkdown.toMarkdown(e.bodyHtml) != null, "update", actions)
        }
    }
}

private class ActionItem(val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val tag: String, val tone: MenuTone, val chevron: Boolean, val go: () -> Unit)

@Composable
private fun Actions(canWrite: Boolean, editable: Boolean, noun: String, a: RecordActions) {
    val items = buildList {
        a.onOpenPublic?.let { add(ActionItem(stringResource(R.string.kb_open_public), Icons.Outlined.OpenInNew, "kb-open-public", MenuTone.Neutral, true, it)) }
        if (canWrite) {
            if (editable) a.onEdit?.let { add(ActionItem(stringResource(R.string.action_edit), Icons.Outlined.Edit, "kb-edit", MenuTone.Neutral, true, it)) }
            else a.onEditOnWeb?.let { add(ActionItem(stringResource(R.string.kb_edit_on_web), Icons.Outlined.OpenInNew, "kb-edit-web", MenuTone.Neutral, true, it)) }
            a.onDelete?.let { add(ActionItem(stringResource(R.string.bulk_delete), Icons.Outlined.Delete, "kb-delete", MenuTone.Danger, false, it)) }
        }
    }
    if (canWrite && !editable) Notice(stringResource(R.string.kb_edit_on_web_note, noun), Modifier.padding(horizontal = 16.dp).testTag("kb-web-note"))
    if (items.isNotEmpty()) MenuGroup(null) {
        MenuItems(items) { MenuRow(it.title, icon = it.icon, tone = it.tone, chevron = it.chevron, tag = it.tag, onClick = it.go) }
    }
}

/** What an article or entry shows when it turned out gone while it was being edited: nothing of it, and the typed text behind one "Copy my text" (memory only). */
@Composable
fun RecordGone(typed: String?, onCopy: (String) -> Unit) {
    Column(Modifier.fillMaxSize().testTag("kb-gone")) {
        EmptyState(stringResource(R.string.kb_gone_title), stringResource(R.string.kb_gone_body), icon = Icons.Outlined.MenuBook)
        typed?.let { text -> OutlineButton(stringResource(R.string.wiki_copy_my_text), { onCopy(text) }, Modifier.padding(horizontal = 24.dp), tag = "kb-copy-typed") }
    }
}
