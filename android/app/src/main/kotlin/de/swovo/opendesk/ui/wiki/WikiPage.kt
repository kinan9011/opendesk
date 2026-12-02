package de.swovo.opendesk.ui.wiki

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.ui.text.font.FontWeight
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.directory.DetailFrame
import de.swovo.opendesk.ui.directory.DetailScreen
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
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
        state.gone -> DetailFrame(stringResource(R.string.wiki_title_wiki), actions.onClose, modifier) {
            Column(Modifier.fillMaxSize().testTag("wiki-gone")) {
                EmptyState(stringResource(R.string.wiki_gone_title), stringResource(R.string.wiki_gone_body), icon = Icons.Outlined.Article)
                state.typedCopy?.let { typed -> actions.onCopyTyped?.let { copy -> OutlineButton(stringResource(R.string.wiki_copy_my_text), { copy(typed) }, Modifier.padding(horizontal = 24.dp), tag = "wiki-copy-typed") } }
            }
        }
        state.page == null && state.error != null -> DetailScreen(stringResource(R.string.wiki_title_wiki), actions.onClose, modifier) { EmptyState(state.error, "", icon = Icons.Outlined.Article, action = { OutlineButton(stringResource(R.string.action_try_again), actions.onRetry, fullWidth = false, height = 38.dp, tag = "wiki-detail-retry") }) }
        state.page == null -> DetailScreen(stringResource(R.string.wiki_title_wiki), actions.onClose, modifier) { if (state.loading) SkeletonRows(rows = 3) }
        else -> {
            val page = state.page
            DetailFrame(stringResource(R.string.wiki_title_wiki), actions.onClose, modifier) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val wide = maxWidth >= WIKI_SIDE_BY_SIDE_DP.dp
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = LocalTabBarInset.current + 16.dp).testTag("wiki-page"), Arrangement.spacedBy(12.dp)) {
                            Breadcrumbs(page.breadcrumbs.filter { Ids.ok(it.id) }, actions.onOpen)
                            Panel {
                                Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(10.dp)) {
                                    if (editor != null) editor() else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        PageIcon(page.icon)
                                        Text(page.displayTitle, style = OdType.text(24f, FontWeight.SemiBold, -0.02f), color = c.fg, modifier = Modifier.weight(1f).semantics { heading() }.testTag("wiki-title"))
                                        header()
                                    }
                                    VerifiedLine(page)
                                    if (page.inTrash) Notice(stringResource(R.string.wiki_in_trash), Modifier.testTag("wiki-trash-note"), hue = Hue.Amber, icon = Icons.Outlined.Delete)
                                    if (page.locked) Notice(stringResource(R.string.wiki_locked), Modifier.testTag("wiki-locked-note"), icon = Icons.Outlined.Lock)
                                    if (editor == null && page.bodyHtml.isNotBlank()) RichHtml(page.bodyHtml, "wiki:${page.id}", env, RichKind.Wiki, titles = titles)
                                }
                            }
                            if (canWrite && !page.locked && !page.inTrash && page.bodyHtml.isNotBlank() && KbMarkdown.toMarkdown(page.bodyHtml) == null) {
                                Notice(stringResource(R.string.wiki_read_only_blocks), Modifier.testTag("wiki-web-note"))
                                actions.onEditOnWeb?.let { OutlineButton(stringResource(R.string.wiki_edit_on_web), it, icon = Icons.Outlined.OpenInNew, tag = "wiki-edit-web") }
                            }
                            kindContent(page)
                            val kids = page.children.filter { Ids.ok(it.id) }
                            if (kids.isNotEmpty()) {
                                SectionLabel(stringResource(R.string.wiki_subpages))
                                Panel {
                                    kids.forEachIndexed { i, child ->
                                        if (i > 0) Hairline(inset = 48.dp)
                                        Row(Modifier.fillMaxWidth().tap { actions.onOpen(child.id) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("wiki-child-${child.id}"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { PageIcon(child.icon); Text(child.displayTitle, style = OdType.body, color = c.fg) }
                                    }
                                }
                            }
                            if (!wide) comments()
                        }
                        if (wide) Column(Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(12.dp).testTag("wiki-side")) { comments() }
                    }
                }
            }
        }
    }
}

@Composable
private fun Breadcrumbs(crumbs: List<WikiRef>, onOpen: (String) -> Unit) {
    if (crumbs.isEmpty()) return
    Row(Modifier.testTag("wiki-breadcrumbs"), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        crumbs.forEachIndexed { i, ref ->
            Text(ref.displayTitle, style = OdType.footnote, color = OpendeskTheme.colors.fg3, modifier = Modifier.tap { onOpen(ref.id) }.testTag("wiki-crumb-${ref.id}"))
            if (i < crumbs.lastIndex) Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = OpendeskTheme.colors.fg3, modifier = Modifier.size(12.dp))
        }
    }
}

@Composable
private fun VerifiedLine(page: WikiPage) {
    val v = page.verification ?: return
    val who = v.by?.displayName ?: stringResource(R.string.kb_untitled)
    if (v.expired) TonePill(stringResource(R.string.wiki_verified_expired), Hue.Amber)
    else TonePill(if (v.until != null) stringResource(R.string.wiki_verified_until, who, v.until.take(10)) else stringResource(R.string.wiki_verified_by, who), Hue.Green, Modifier.testTag("wiki-verified"), icon = Icons.Outlined.CheckCircle)
}
