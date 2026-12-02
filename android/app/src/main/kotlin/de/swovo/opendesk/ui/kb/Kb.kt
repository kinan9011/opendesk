package de.swovo.opendesk.ui.kb

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import de.swovo.opendesk.ui.shortcuts.trackTyping
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.ChangelogFilter
import de.swovo.opendesk.core.model.ChangelogState
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbMode
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.model.KbStatusFilter
import de.swovo.opendesk.core.stores.ChangelogState as ChangelogListState
import de.swovo.opendesk.core.stores.KbState
import de.swovo.opendesk.core.support.RelativeTime
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.theme.OpendeskTheme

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
)

/** The list pane: the mode, the search, the filters and the rows of articles or of the changelog. Rows show text only; nothing of a body is rendered here. */
@Composable
fun KbListPane(mode: KbMode, kb: KbState, log: ChangelogListState, nowMs: Long, selected: String?, actions: KbListActions, modifier: Modifier = Modifier, searchFocus: androidx.compose.ui.focus.FocusRequester? = null) {
    var query by remember(mode) { mutableStateOf(if (mode == KbMode.Articles) kb.search else log.search) }
    Column(modifier.fillMaxSize().testTag("kb-list")) {
        Text(stringResource(R.string.nav_kb), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 10.dp).semantics { heading() })
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Chip(stringResource(R.string.kb_articles), mode == KbMode.Articles, { actions.onMode(KbMode.Articles) }, tag = "kb-mode-articles")
            Chip(stringResource(R.string.kb_changelog), mode == KbMode.Changelog, { actions.onMode(KbMode.Changelog) }, tag = "kb-mode-changelog")
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                val onNew = if (mode == KbMode.Articles) actions.onNewArticle else actions.onNewEntry
                if (onNew != null) ActionChip(stringResource(if (mode == KbMode.Articles) R.string.kb_new_article else R.string.kb_new_update), onNew, tag = "kb-new")
            }
        }
        OutlinedTextField(
            query, { query = it; actions.onSearch(it) }, singleLine = true,
            placeholder = { Text(stringResource(if (mode == KbMode.Articles) R.string.kb_search else R.string.kb_search_changelog)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).let { m -> if (searchFocus != null) m.focusRequester(searchFocus) else m }.testTag("kb-search").trackTyping(),
        )
        if (mode == KbMode.Articles) ArticlesBody(kb, selected, actions) else ChangelogBody(log, nowMs, selected, actions)
    }
}

@Composable
private fun ArticlesBody(kb: KbState, selected: String?, a: KbListActions) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
        Chip(stringResource(R.string.kb_all_collections), kb.collectionId == null, { a.onCollection(null) }, tag = "kb-collection-all")
        kb.collections.forEach { c -> Chip(c.name, kb.collectionId == c.id, { a.onCollection(c.id) }, tag = "kb-collection-${c.id}") }
        a.onNewCollection?.let { ActionChip(stringResource(R.string.kb_new_collection), it, tag = "kb-new-collection") }
        kb.collections.firstOrNull { it.id == kb.collectionId }?.let { picked -> a.onEditCollection?.let { edit -> ActionChip(stringResource(R.string.kb_edit_collection), { edit(picked) }, tag = "kb-edit-collection") } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
        KbStatusFilter.entries.forEach { f ->
            Chip(stringResource(when (f) { KbStatusFilter.All -> R.string.kb_filter_all; KbStatusFilter.Published -> R.string.kb_filter_published; KbStatusFilter.Draft -> R.string.kb_filter_drafts }), kb.status == f, { a.onStatus(f) }, tag = "kb-status-${f.name.lowercase()}")
        }
    }
    when {
        kb.error != null && kb.articles.isEmpty() -> EmptyState(kb.error, "", action = { SecondaryButton(stringResource(R.string.action_try_again), a.onRetry, tag = "kb-retry") })
        kb.loadedOnce && kb.articles.isEmpty() ->
            if (kb.search.isNotEmpty() || kb.collectionId != null || kb.status != KbStatusFilter.All) EmptyState(stringResource(R.string.kb_filtered_title), stringResource(R.string.kb_filtered_body))
            else EmptyState(stringResource(R.string.kb_empty_title), stringResource(R.string.kb_empty_body))
        else -> LazyColumn(Modifier.fillMaxSize()) {
            items(kb.articles, key = { it.id }) { article -> ArticleRow(article, kb.collections.firstOrNull { it.id == article.collectionId }, selected == article.id) { a.onOpenArticle(article.id) }; HorizontalDivider(color = OpendeskTheme.colors.line) }
            if (kb.nextCursor != null) item { SecondaryButton(stringResource(R.string.kb_load_more), a.onLoadMore, Modifier.padding(16.dp), tag = "kb-more") }
        }
    }
}

@Composable
fun ArticleRow(article: KbArticle, collection: KbCollection?, selected: Boolean, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    Column(
        Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("kb-row-${article.id}"),
        Arrangement.spacedBy(3.dp),
    ) {
        Text(article.displayTitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (selected) c.fg else c.fg)
        if (article.excerpt.isNotBlank()) Text(article.excerpt, style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill(stringResource(if (article.status == KbStatus.Published) R.string.kb_status_published else R.string.kb_status_draft), if (article.status == KbStatus.Published) Tone.Ok else Tone.Warn)
            collection?.let { Pill(it.name, Tone.Neutral) }
        }
    }
}

@Composable
private fun ChangelogBody(log: ChangelogListState, nowMs: Long, selected: String?, a: KbListActions) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
        ChangelogFilter.entries.forEach { f ->
            val label = stringResource(when (f) { ChangelogFilter.All -> R.string.kb_filter_all; ChangelogFilter.Published -> R.string.kb_filter_published; ChangelogFilter.Scheduled -> R.string.kb_filter_scheduled; ChangelogFilter.Draft -> R.string.kb_filter_drafts })
            Chip("$label ${log.count(f, nowMs)}", log.filter == f, { a.onFilter(f) }, tag = "log-filter-${f.name.lowercase()}")
        }
    }
    if (log.categories.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp)) {
        Chip(stringResource(R.string.kb_all_categories), log.category == null, { a.onCategory(null) }, tag = "log-category-all")
        log.categories.forEach { c -> Chip(c.name, log.category.equals(c.name, true), { a.onCategory(c.name) }, tag = "log-category-${c.name.lowercase()}") }
    }
    val list = log.list(nowMs)
    when {
        log.error != null && log.entries.isEmpty() -> EmptyState(log.error, "", action = { SecondaryButton(stringResource(R.string.action_try_again), a.onRetry, tag = "kb-retry") })
        log.loadedOnce && list.isEmpty() ->
            if (log.entries.isEmpty()) EmptyState(stringResource(R.string.kb_changelog_empty_title), stringResource(R.string.kb_changelog_empty_body))
            else EmptyState(stringResource(R.string.kb_changelog_filtered_title), stringResource(R.string.kb_changelog_filtered_body))
        else -> LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.id }) { entry -> EntryRow(entry, nowMs, selected == entry.id) { a.onOpenEntry(entry.id) }; HorizontalDivider(color = OpendeskTheme.colors.line) }
        }
    }
}

@Composable
fun EntryRow(entry: ChangelogEntry, nowMs: Long, selected: Boolean, onClick: () -> Unit) {
    val c = OpendeskTheme.colors
    val state = entry.state(nowMs)
    Column(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag("log-row-${entry.id}"), Arrangement.spacedBy(3.dp)) {
        Text(entry.displayTitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (selected) c.fg else c.fg)
        if (entry.excerpt.isNotBlank()) Text(entry.excerpt, style = MaterialTheme.typography.bodySmall, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill(stateLabel(state), when (state) { de.swovo.opendesk.core.model.ChangelogState.Draft -> Tone.Warn; de.swovo.opendesk.core.model.ChangelogState.Published -> Tone.Ok; de.swovo.opendesk.core.model.ChangelogState.Scheduled -> Tone.Info })
            entry.categories.take(3).forEach { Pill(it, Tone.Neutral) }
            RelativeTime.ago(entry.sortDate, nowMs).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = c.fg3) }
        }
    }
}

@Composable
fun stateLabel(state: de.swovo.opendesk.core.model.ChangelogState): String = stringResource(
    when (state) { de.swovo.opendesk.core.model.ChangelogState.Draft -> R.string.kb_status_draft; de.swovo.opendesk.core.model.ChangelogState.Published -> R.string.kb_status_published; de.swovo.opendesk.core.model.ChangelogState.Scheduled -> R.string.kb_status_scheduled },
)

