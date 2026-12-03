package de.swovo.opendesk.ui.kb

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.ChangelogFilter
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbMode
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.model.KbStatusFilter
import de.swovo.opendesk.core.stores.ChangelogState as ChangelogListState
import de.swovo.opendesk.core.stores.KbState
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.HeaderPrimaryButton
import de.swovo.opendesk.ui.components.IconTile
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Segment
import de.swovo.opendesk.ui.components.Segmented
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.directory.ListRow
import de.swovo.opendesk.ui.directory.PullRefresh
import de.swovo.opendesk.ui.directory.SearchCapsule
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.avatarHue

class KbListActions(
    val onMode: (KbMode) -> Unit,
    val onSearch: (String) -> Unit,
    val onCollection: (String?) -> Unit,
    val onStatus: (KbStatusFilter) -> Unit,
    val onFilter: (ChangelogFilter) -> Unit,
    val onCategory: (String?) -> Unit,
    val onLoadMore: () -> Unit,
    val onRetry: () -> Unit,
    val onOpenArticle: (String) -> Unit,
    val onOpenEntry: (String) -> Unit,
    val onNewArticle: (() -> Unit)?,
    val onNewEntry: (() -> Unit)?,
    val onNewCollection: (() -> Unit)?,
    val onEditCollection: ((KbCollection) -> Unit)? = null,
    /** Pull to refresh: reloads the list the mode shows (null: the list has no pull). */
    val onRefresh: (suspend (KbMode) -> Unit)? = null,
)

/**
 * The list pane (`KBListView`): the glass header with its counts and the new button, Articles and Changelog as a segmented control, a search
 * that stays open (the keyboard's search shortcut finds it), then the rows on the white panel. Rows show text only; nothing of a body is rendered here.
 */
@Composable
fun KbListPane(mode: KbMode, kb: KbState, log: ChangelogListState, nowMs: Long, selected: String?, actions: KbListActions, modifier: Modifier = Modifier, searchFocus: androidx.compose.ui.focus.FocusRequester? = null) {
    var query by remember(mode) { mutableStateOf(if (mode == KbMode.Articles) kb.search else log.search) }
    val subtitle = if (mode == KbMode.Articles) {
        if (kb.loadedOnce && kb.articles.isNotEmpty()) {
            val drafts = kb.articles.count { it.status != KbStatus.Published }
            listOfNotNull("${kb.articles.size - drafts} published", if (drafts > 0) "$drafts ${if (drafts == 1) "draft" else "drafts"}" else null).joinToString(" · ")
        } else null
    } else if (log.loadedOnce && log.entries.isNotEmpty()) {
        val live = log.count(ChangelogFilter.Published, nowMs); val scheduled = log.count(ChangelogFilter.Scheduled, nowMs)
        listOfNotNull("$live live", if (scheduled > 0) "$scheduled scheduled" else null).joinToString(" · ")
    } else null
    ChromeScreen(
        modifier = modifier.testTag("kb-list"),
        header = {
            Column {
                GlassHeaderBar(
                    title = stringResource(R.string.nav_kb), subtitle = subtitle,
                    trailing = {
                        val onNew = if (mode == KbMode.Articles) actions.onNewArticle else actions.onNewEntry
                        if (onNew != null) HeaderPrimaryButton(Icons.Filled.Add, stringResource(if (mode == KbMode.Articles) R.string.kb_new_article else R.string.kb_new_update), onNew, tag = "kb-new")
                    },
                )
                Segmented(
                    listOf(Segment(stringResource(R.string.kb_articles), tag = "kb-mode-articles"), Segment(stringResource(R.string.kb_changelog), tag = "kb-mode-changelog")),
                    if (mode == KbMode.Articles) 0 else 1, { actions.onMode(if (it == 0) KbMode.Articles else KbMode.Changelog) }, Modifier.padding(horizontal = 16.dp),
                )
                SearchCapsule(query, { query = it; actions.onSearch(it) }, stringResource(if (mode == KbMode.Articles) R.string.kb_search else R.string.kb_search_changelog), "kb-search", Modifier.padding(bottom = 6.dp), searchFocus)
            }
        },
    ) {
        if (mode == KbMode.Articles) ArticlesBody(kb, nowMs, selected, actions) else ChangelogBody(log, nowMs, selected, actions)
    }
}

@Composable
private fun ArticlesBody(kb: KbState, nowMs: Long, selected: String?, a: KbListActions) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
        Chip(stringResource(R.string.kb_all_collections), kb.collectionId == null, { a.onCollection(null) }, tag = "kb-collection-all")
        kb.collections.forEach { c -> Chip(c.name, kb.collectionId == c.id, { a.onCollection(c.id) }, tag = "kb-collection-${c.id}") }
        a.onNewCollection?.let { ActionChip(stringResource(R.string.kb_new_collection), it, tag = "kb-new-collection") }
        kb.collections.firstOrNull { it.id == kb.collectionId }?.let { picked -> a.onEditCollection?.let { edit -> ActionChip(stringResource(R.string.kb_edit_collection), { edit(picked) }, tag = "kb-edit-collection") } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
        KbStatusFilter.entries.forEach { f ->
            Chip(stringResource(when (f) { KbStatusFilter.All -> R.string.kb_filter_all; KbStatusFilter.Published -> R.string.kb_filter_published; KbStatusFilter.Draft -> R.string.kb_filter_drafts }), kb.status == f, { a.onStatus(f) }, tag = "kb-status-${f.name.lowercase()}")
        }
    }
    when {
        !kb.loadedOnce && kb.error == null -> SkeletonRows()
        kb.error != null && kb.articles.isEmpty() -> EmptyState(kb.error, "", icon = Icons.Outlined.MenuBook, action = { OutlineButton(stringResource(R.string.action_try_again), a.onRetry, fullWidth = false, height = 38.dp, tag = "kb-retry") })
        kb.loadedOnce && kb.articles.isEmpty() ->
            if (kb.search.isNotEmpty() || kb.collectionId != null || kb.status != KbStatusFilter.All) EmptyState(stringResource(R.string.kb_filtered_title), stringResource(R.string.kb_filtered_body), icon = Icons.Outlined.Search)
            else EmptyState(stringResource(R.string.kb_empty_title), stringResource(R.string.kb_empty_body), icon = Icons.Outlined.MenuBook)
        else -> PullRefresh(a.onRefresh?.let { r -> suspend { r(KbMode.Articles) } }) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
                items(kb.articles, key = { it.id }) { article -> ArticleRow(article, kb.collections.firstOrNull { it.id == article.collectionId }, selected == article.id, nowMs = nowMs) { a.onOpenArticle(article.id) }; Hairline(inset = 60.dp) }
                if (kb.nextCursor != null) item { OutlineButton(stringResource(R.string.kb_load_more), a.onLoadMore, Modifier.padding(16.dp), height = 40.dp, tag = "kb-more") }
            }
        }
    }
}

/** An article row (`KBArticleRow`): a 32 dp tile (the collection's colour), the title at 15 SemiBold and when it changed, two lines of excerpt, then status, collection and reads. */
@Composable
fun ArticleRow(article: KbArticle, collection: KbCollection?, selected: Boolean, nowMs: Long = 0L, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    val published = article.status == KbStatus.Published
    val hue = collection?.let { avatarHue(it.id) }
    ListRow(
        selected = selected, tag = "kb-row-${article.id}", onClick = onClick,
        leading = { IconTile(Icons.Outlined.Description, size = 32.dp, hue = hue ?: Hue.Gray) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(article.displayTitle, style = OdType.text(15f, FontWeight.SemiBold, -0.01f), color = if (article.title.isEmpty()) c.fg3 else c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (nowMs > 0) RelativeTime.ago(article.updatedAt, nowMs).takeIf { it.isNotEmpty() }?.let { Text(it, style = OdType.text(12f), color = c.fg3, maxLines = 1) }
        }
        if (article.excerpt.isNotBlank()) Text(article.excerpt, style = OdType.subheadline, color = c.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TonePill(stringResource(if (published) R.string.kb_status_published else R.string.kb_status_draft), if (published) Hue.Green else Hue.Amber)
            collection?.let {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background((hue ?: Hue.Gray).solid))
                    Text(it.name, style = OdType.text(12f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (published) Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Visibility, contentDescription = null, tint = c.fg3, modifier = Modifier.size(11.dp))
                Text("${article.views}", style = OdType.mono(11.5f), color = c.fg3)
            }
        }
    }
}

@Composable
private fun ChangelogBody(log: ChangelogListState, nowMs: Long, selected: String?, a: KbListActions) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
        ChangelogFilter.entries.forEach { f ->
            val label = stringResource(when (f) { ChangelogFilter.All -> R.string.kb_filter_all; ChangelogFilter.Published -> R.string.kb_filter_published; ChangelogFilter.Scheduled -> R.string.kb_filter_scheduled; ChangelogFilter.Draft -> R.string.kb_filter_drafts })
            Chip("$label ${log.count(f, nowMs)}", log.filter == f, { a.onFilter(f) }, tag = "log-filter-${f.name.lowercase()}")
        }
    }
    if (log.categories.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
        Chip(stringResource(R.string.kb_all_categories), log.category == null, { a.onCategory(null) }, tag = "log-category-all")
        log.categories.forEach { c -> Chip(c.name, log.category.equals(c.name, true), { a.onCategory(c.name) }, tag = "log-category-${c.name.lowercase()}") }
    }
    val list = log.list(nowMs)
    when {
        !log.loadedOnce && log.error == null -> SkeletonRows()
        log.error != null && log.entries.isEmpty() -> EmptyState(log.error, "", icon = Icons.Outlined.Campaign, action = { OutlineButton(stringResource(R.string.action_try_again), a.onRetry, fullWidth = false, height = 38.dp, tag = "kb-retry") })
        log.loadedOnce && list.isEmpty() ->
            if (log.entries.isEmpty()) EmptyState(stringResource(R.string.kb_changelog_empty_title), stringResource(R.string.kb_changelog_empty_body), icon = Icons.Outlined.Campaign)
            else EmptyState(stringResource(R.string.kb_changelog_filtered_title), stringResource(R.string.kb_changelog_filtered_body), icon = Icons.Outlined.Search)
        else -> PullRefresh(a.onRefresh?.let { r -> suspend { r(KbMode.Changelog) } }) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
                items(list, key = { it.id }) { entry -> EntryRow(entry, nowMs, selected == entry.id) { a.onOpenEntry(entry.id) }; Hairline(inset = 60.dp) }
            }
        }
    }
}

/** The hue of a changelog state: drafts amber, live green, scheduled blue (the pills of the iPhone's changelog). */
internal fun changelogHue(state: de.swovo.opendesk.core.model.ChangelogState): Hue = when (state) {
    de.swovo.opendesk.core.model.ChangelogState.Draft -> Hue.Amber
    de.swovo.opendesk.core.model.ChangelogState.Published -> Hue.Green
    de.swovo.opendesk.core.model.ChangelogState.Scheduled -> Hue.Blue
}

@Composable
fun EntryRow(entry: ChangelogEntry, nowMs: Long, selected: Boolean, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    val state = entry.state(nowMs)
    ListRow(selected = selected, tag = "log-row-${entry.id}", onClick = onClick, leading = { IconTile(Icons.Outlined.Campaign, size = 32.dp, hue = changelogHue(state)) }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(entry.displayTitle, style = OdType.text(15f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            RelativeTime.ago(entry.sortDate, nowMs).takeIf { it.isNotEmpty() }?.let { Text(it, style = OdType.text(12f), color = c.fg3, maxLines = 1) }
        }
        if (entry.excerpt.isNotBlank()) Text(entry.excerpt, style = OdType.subheadline, color = c.fg2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TonePill(stateLabel(state), changelogHue(state))
            entry.categories.take(3).forEach { TonePill(it, Hue.Gray) }
        }
    }
}

@Composable
fun stateLabel(state: de.swovo.opendesk.core.model.ChangelogState): String = stringResource(
    when (state) { de.swovo.opendesk.core.model.ChangelogState.Draft -> R.string.kb_status_draft; de.swovo.opendesk.core.model.ChangelogState.Published -> R.string.kb_status_published; de.swovo.opendesk.core.model.ChangelogState.Scheduled -> R.string.kb_status_scheduled },
)
