package de.swovo.opendesk.ui.kb

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.stores.RecordState
import de.swovo.opendesk.core.support.KbMarkdown
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.richhtml.RichHtml
import de.swovo.opendesk.ui.richhtml.RichKind
import de.swovo.opendesk.ui.theme.OpendeskTheme

class RecordActions(
    val onClose: (() -> Unit)?,
    val onEdit: (() -> Unit)?,
    val onEditOnWeb: (() -> Unit)?,
    val onDelete: (() -> Unit)?,
    val onOpenPublic: (() -> Unit)?,
    val onRetry: () -> Unit,
)

/** What a gone, loading or failed record shows (nothing of the record is kept in the gone case). */
@Composable
internal fun RecordStatus(loading: Boolean, gone: Boolean, error: String?, hasRecord: Boolean, retry: () -> Unit, content: @Composable () -> Unit) {
    when {
        gone -> EmptyState(stringResource(R.string.kb_gone_title), stringResource(R.string.kb_gone_body), Modifier.testTag("kb-gone"))
        !hasRecord && error != null -> EmptyState(error, "", action = { SecondaryButton(stringResource(R.string.action_try_again), retry, tag = "kb-detail-retry") })
        !hasRecord -> Text(if (loading) "…" else "", Modifier.padding(16.dp))
        else -> content()
    }
}

/** One article read-only: its facts, then the stored body in the sandboxed view. Editing needs a body that survives the text editor exactly, else it is the web's. */
@Composable
fun KbArticleContent(state: RecordState<KbArticle>, collection: KbCollection?, env: RichEnv, nowMs: Long, canWrite: Boolean, actions: RecordActions, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    RecordStatus(state.loading, state.gone, state.error, state.record != null, actions.onRetry) {
        val a = state.record!!
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("kb-article"), Arrangement.spacedBy(10.dp)) {
            Text(a.displayTitle, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(stringResource(if (a.status == KbStatus.Published) R.string.kb_status_published else R.string.kb_status_draft), if (a.status == KbStatus.Published) Tone.Ok else Tone.Warn)
                collection?.let { Pill(it.name, Tone.Neutral) }
                Text(stringResource(R.string.kb_views, a.views), style = MaterialTheme.typography.labelSmall, color = c.fg3)
            }
            val who = a.author?.displayName
            val ago = RelativeTime.ago(a.updatedAt, nowMs)
            Text(if (who != null) stringResource(R.string.kb_author_updated, who, ago) else stringResource(R.string.kb_updated, ago), style = MaterialTheme.typography.labelSmall, color = c.fg3)
            if (a.excerpt.isNotBlank()) Text(a.excerpt, style = MaterialTheme.typography.bodyMedium, color = c.fg2)
            RichHtml(a.bodyHtml, "kb:${a.id}", env, RichKind.Article)
            ActionRow(canWrite, KbMarkdown.toMarkdown(a.bodyHtml) != null, stringResource(R.string.kb_articles).lowercase().removeSuffix("s"), actions)
        }
    }
}

/** One changelog entry, as an article. */
@Composable
fun ChangelogEntryContent(state: RecordState<ChangelogEntry>, env: RichEnv, nowMs: Long, canWrite: Boolean, actions: RecordActions, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    RecordStatus(state.loading, state.gone, state.error, state.record != null, actions.onRetry) {
        val e = state.record!!
        val entryState = e.state(nowMs)
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).testTag("log-entry"), Arrangement.spacedBy(10.dp)) {
            Text(e.displayTitle, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(stateLabel(entryState), when (entryState) { de.swovo.opendesk.core.model.ChangelogState.Draft -> Tone.Warn; de.swovo.opendesk.core.model.ChangelogState.Published -> Tone.Ok; de.swovo.opendesk.core.model.ChangelogState.Scheduled -> Tone.Info })
                e.categories.forEach { Pill(it, Tone.Neutral) }
            }
            Text(stringResource(R.string.kb_dated, e.sortDate.take(10)), style = MaterialTheme.typography.labelSmall, color = c.fg3)
            if (e.excerpt.isNotBlank()) Text(e.excerpt, style = MaterialTheme.typography.bodyMedium, color = c.fg2)
            RichHtml(e.bodyHtml, "log:${e.id}", env, RichKind.Article)
            ActionRow(canWrite, KbMarkdown.toMarkdown(e.bodyHtml) != null, "update", actions)
        }
    }
}

@Composable
private fun ActionRow(canWrite: Boolean, editable: Boolean, noun: String, a: RecordActions) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        a.onOpenPublic?.let { SecondaryButton(stringResource(R.string.kb_open_public), it, tag = "kb-open-public") }
        if (canWrite) {
            if (editable) a.onEdit?.let { PrimaryButton(stringResource(R.string.action_edit), it, tag = "kb-edit") }
            else {
                Text(stringResource(R.string.kb_edit_on_web_note, noun), style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("kb-web-note"))
                a.onEditOnWeb?.let { SecondaryButton(stringResource(R.string.kb_edit_on_web), it, tag = "kb-edit-web") }
            }
            a.onDelete?.let { SecondaryButton(stringResource(R.string.bulk_delete), it, tag = "kb-delete") }
        }
        a.onClose?.let { SecondaryButton(stringResource(R.string.action_close), it, tag = "kb-close") }
    }
}

/** What an article or entry shows when it turned out gone while it was being edited: nothing of it, and the typed text behind one "Copy my text" (memory only). */
@Composable
fun RecordGone(typed: String?, onCopy: (String) -> Unit) {
    Column(Modifier.fillMaxSize().testTag("kb-gone")) {
        EmptyState(stringResource(R.string.kb_gone_title), stringResource(R.string.kb_gone_body))
        typed?.let { text -> SecondaryButton(stringResource(R.string.wiki_copy_my_text), { onCopy(text) }, Modifier.padding(horizontal = 24.dp), tag = "kb-copy-typed") }
    }
}
