package de.swovo.opendesk.ui.wiki

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiRef
import de.swovo.opendesk.core.stores.WikiPageState
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.support.KbMarkdown
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.richhtml.RichHtml
import de.swovo.opendesk.ui.richhtml.RichKind
import de.swovo.opendesk.ui.theme.OpendeskTheme

class WikiPageActions(
    val onOpen: (String) -> Unit,
    val onClose: (() -> Unit)?,
    val onRetry: () -> Unit,
    val onCopyTyped: ((String) -> Unit)?,
    val onEditOnWeb: (() -> Unit)?,
)

/** The width from which comments sit beside the page instead of under it. */
const val WIKI_SIDE_BY_SIDE_DP = 640

/**
 * One wiki page read-only: its breadcrumbs, icon and title, its verification line, the stored body in the sandboxed view (blocks made readable), and
 * what the page is (a database's rows, a canvas) through [kindContent]; [comments] shows beside it on a wide window and under it on a narrow one.
 * A page that is gone shows only that: nothing of it is kept but, in memory, what the person had typed (one "Copy my text").
 */
@Composable
fun WikiPageContent(
    state: WikiPageState,
    env: RichEnv,
    titles: Map<String, String>,
    canWrite: Boolean,
    actions: WikiPageActions,
    modifier: Modifier = Modifier,
    kindContent: @Composable (WikiPage) -> Unit = {},
    comments: @Composable () -> Unit = {},
    header: @Composable () -> Unit = {},
    editor: (@Composable () -> Unit)? = null,
) {
    val c = OpendeskTheme.colors
    when {
        state.gone -> Column(modifier.fillMaxSize().testTag("wiki-gone")) {
            EmptyState(stringResource(R.string.wiki_gone_title), stringResource(R.string.wiki_gone_body))
            state.typedCopy?.let { typed -> actions.onCopyTyped?.let { copy -> SecondaryButton(stringResource(R.string.wiki_copy_my_text), { copy(typed) }, Modifier.padding(horizontal = 24.dp), tag = "wiki-copy-typed") } }
        }
        state.page == null && state.error != null -> EmptyState(state.error, "", action = { SecondaryButton(stringResource(R.string.action_try_again), actions.onRetry, tag = "wiki-detail-retry") })
        state.page == null -> Text(if (state.loading) "…" else "", Modifier.padding(16.dp))
        else -> {
            val page = state.page
            BoxWithConstraints(modifier.fillMaxSize()) {
                val wide = maxWidth >= WIKI_SIDE_BY_SIDE_DP.dp
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp).testTag("wiki-page"), Arrangement.spacedBy(10.dp)) {
                        Breadcrumbs(page.breadcrumbs.filter { Ids.ok(it.id) }, actions.onOpen)
                        if (editor != null) editor() else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            PageIcon(page.icon)
                            Text(page.displayTitle, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() }.testTag("wiki-title"))
                            header()
                        }
                        VerifiedLine(page)
                        if (page.inTrash) Text(stringResource(R.string.wiki_in_trash), color = c.warnText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("wiki-trash-note"))
                        if (page.locked) Text(stringResource(R.string.wiki_locked), color = c.fg3, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("wiki-locked-note"))
                        if (editor == null && page.bodyHtml.isNotBlank()) RichHtml(page.bodyHtml, "wiki:${page.id}", env, RichKind.Wiki, titles = titles)
                        if (canWrite && !page.locked && !page.inTrash && page.bodyHtml.isNotBlank() && KbMarkdown.toMarkdown(page.bodyHtml) == null) {
                            Text(stringResource(R.string.wiki_read_only_blocks), style = MaterialTheme.typography.bodySmall, color = c.fg3, modifier = Modifier.testTag("wiki-web-note"))
                            actions.onEditOnWeb?.let { SecondaryButton(stringResource(R.string.wiki_edit_on_web), it, tag = "wiki-edit-web") }
                        }
                        kindContent(page)
                        val kids = page.children.filter { Ids.ok(it.id) }
                        if (kids.isNotEmpty()) {
                            Text(stringResource(R.string.wiki_subpages), style = MaterialTheme.typography.labelMedium, color = c.fg3)
                            kids.forEach { child -> Row(Modifier.fillMaxWidth().tap { actions.onOpen(child.id) }.padding(vertical = 6.dp).testTag("wiki-child-${child.id}"), Arrangement.spacedBy(6.dp)) { PageIcon(child.icon); Text(child.displayTitle, style = MaterialTheme.typography.bodyMedium) } }
                        }
                        if (!wide) comments()
                        actions.onClose?.let { SecondaryButton(stringResource(R.string.action_close), it, tag = "wiki-close") }
                    }
                    if (wide) Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(12.dp).testTag("wiki-side")) { comments() }
                }
            }
        }
    }
}

@Composable
private fun Breadcrumbs(crumbs: List<WikiRef>, onOpen: (String) -> Unit) {
    if (crumbs.isEmpty()) return
    Row(Modifier.testTag("wiki-breadcrumbs"), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        crumbs.forEachIndexed { i, ref ->
            Text(ref.displayTitle, style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.tap { onOpen(ref.id) }.testTag("wiki-crumb-${ref.id}"))
            if (i < crumbs.lastIndex) Text("/", style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
        }
    }
}

@Composable
private fun VerifiedLine(page: WikiPage) {
    val v = page.verification ?: return
    val who = v.by?.displayName ?: stringResource(R.string.kb_untitled)
    if (v.expired) Pill(stringResource(R.string.wiki_verified_expired), Tone.Warn)
    else Text(if (v.until != null) stringResource(R.string.wiki_verified_until, who, v.until.take(10)) else stringResource(R.string.wiki_verified_by, who), style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.okText, modifier = Modifier.testTag("wiki-verified"))
}
