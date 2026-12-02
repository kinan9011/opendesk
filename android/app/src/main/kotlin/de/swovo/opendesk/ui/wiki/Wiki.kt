package de.swovo.opendesk.ui.wiki

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import de.swovo.opendesk.ui.components.ChromeScreen
import de.swovo.opendesk.ui.components.GlassHeaderBar
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.HeaderPrimaryButton
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Segment
import de.swovo.opendesk.ui.components.Segmented
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.directory.ListRow
import de.swovo.opendesk.ui.directory.PullRefresh
import de.swovo.opendesk.ui.directory.SearchCapsule
import de.swovo.opendesk.ui.theme.OdType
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiNode
import de.swovo.opendesk.core.model.WikiSearchHit
import de.swovo.opendesk.core.model.WikiSection
import de.swovo.opendesk.core.stores.WikiOutlineItem
import de.swovo.opendesk.core.stores.WikiState
import de.swovo.opendesk.core.stores.WikiTree
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.WikiEmoji
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.theme.OpendeskTheme

class WikiTreeActions(
    val onArea: (WikiArea) -> Unit,
    val onSearch: (String) -> Unit,
    val onOpen: (String) -> Unit,
    val onToggle: (String) -> Unit,
    val onRetry: () -> Unit,
    val onNewPage: (() -> Unit)? = null,
    val onTrash: (() -> Unit)? = null,
    val onToday: (() -> Unit)? = null,
    val onTemplates: (() -> Unit)? = null,
    /** Import, export and sharing of the whole area live on the web: opens the instance's own page for it. */
    val onWeb: (() -> Unit)? = null,
)

/** The icon of a page: only a real emoji is drawn (an icon is one emoji; anything else the server might hold is not shown). */
@Composable
fun PageIcon(icon: String, modifier: Modifier = Modifier) {
    if (WikiEmoji.valid(icon)) Text(icon, modifier, style = OdType.body) else Icon(Icons.Outlined.Article, contentDescription = null, tint = OpendeskTheme.colors.fg3, modifier = modifier.size(18.dp))
}

/**
 * The tree pane (`WikiListView`): the glass header with the new page button, Wiki and Pages as a segmented control, a search that stays open
 * (the keyboard's search shortcut finds it), then Favorites, the workspace's pages, the person's private pages and each teamspace on the white panel, nested and foldable.
 */
@Composable
fun WikiTreePane(
    state: WikiState, area: WikiArea, pagesOn: Boolean, teamNames: Map<String, String>, hits: List<WikiSearchHit>?, selected: String?, actions: WikiTreeActions, modifier: Modifier = Modifier,
    searchFocus: androidx.compose.ui.focus.FocusRequester? = null,
    /** The search text: the owner's single state, cleared by it when the area changes. */
    query: String = "",
    /** A teamspace a link named: its pages open and the list scrolls to it. */
    focusTeam: String? = null,
    /** Pull to refresh (null: the list has no pull). */
    onRefresh: (suspend () -> Unit)? = null,
) {
    ChromeScreen(
        modifier = modifier.testTag("wiki-tree"),
        header = {
            Column {
                GlassHeaderBar(
                    title = stringResource(R.string.nav_wiki),
                    subtitle = if (state.loadedOnce) state.nodes.count { it.area == area && !it.template }.takeIf { it > 0 }?.let { "$it ${if (it == 1) "page" else "pages"}" } else null,
                    trailing = { actions.onNewPage?.let { HeaderPrimaryButton(Icons.Filled.Add, stringResource(R.string.wiki_new_page), it, tag = "wiki-new") } },
                )
                if (pagesOn) Segmented(
                    listOf(Segment(stringResource(R.string.wiki_title_wiki), tag = "wiki-area-wiki"), Segment(stringResource(R.string.wiki_title_pages), tag = "wiki-area-pages")),
                    if (area == WikiArea.Wiki) 0 else 1, { actions.onArea(if (it == 0) WikiArea.Wiki else WikiArea.Pages) }, Modifier.padding(horizontal = 16.dp),
                )
                SearchCapsule(query, actions.onSearch, stringResource(R.string.wiki_search), "wiki-search", Modifier.padding(bottom = 6.dp), searchFocus)
            }
        },
    ) {
        actions.onWeb?.let { web -> Text(stringResource(R.string.wiki_import_export_web), style = OdType.text(13f, FontWeight.Medium), color = OpendeskTheme.colors.info, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).tap { web() }.testTag("wiki-web")) }
        when {
            hits != null -> HitsList(hits, actions.onOpen)
            !state.loadedOnce && state.error == null -> SkeletonRows()
            state.error != null && state.nodes.isEmpty() -> EmptyState(state.error, "", icon = Icons.Outlined.Article, action = { OutlineButton(stringResource(R.string.action_try_again), actions.onRetry, fullWidth = false, height = 38.dp, tag = "wiki-retry") })
            state.loadedOnce && state.nodes.none { it.area == area && !it.template } -> EmptyState(stringResource(R.string.wiki_empty_title), stringResource(R.string.wiki_empty_body), icon = Icons.Outlined.Article)
            else -> PullRefresh(onRefresh) { TreeList(state, area, teamNames, selected, actions, focusTeam) }
        }
    }
}

@Composable
private fun HitsList(hits: List<WikiSearchHit>, onOpen: (String) -> Unit) {
    val c = OpendeskTheme.colors
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
        items(hits, key = { it.id }) { hit ->
            ListRow(tag = "wiki-hit-${hit.id}", onClick = { onOpen(hit.id) }, leading = { PageIcon(hit.icon) }) {
                Text(hit.displayTitle, style = OdType.text(15f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                // The snippet is plain text by contract; it is still only ever shown as text, with any markup removed.
                if (hit.snippet.isNotBlank()) Text(HtmlText.toPlain(hit.snippet).take(160), style = OdType.footnote, color = c.fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Hairline(inset = 48.dp)
        }
    }
}

private class Section(val id: String, val title: String, val items: List<WikiOutlineItem>)

@Composable
private fun TreeList(state: WikiState, area: WikiArea, teamNames: Map<String, String>, selected: String?, a: WikiTreeActions, focusTeam: String?) {
    val c = OpendeskTheme.colors
    val favorites = state.favorites.mapNotNull { id -> state.nodes.firstOrNull { it.id == id && it.area == area } }
    val teamFallback = stringResource(R.string.wiki_section_team)
    val favoritesTitle = stringResource(R.string.wiki_section_favorites); val workspaceTitle = stringResource(R.string.wiki_section_workspace); val privateTitle = stringResource(R.string.wiki_section_private)
    // Sections are keyed by their id, never by their title: two teamspaces without a name, or a team called "Private", must not share a key.
    val sections: List<Section> = buildList {
        if (favorites.isNotEmpty()) add(Section("favorites", favoritesTitle, favorites.map { WikiOutlineItem(it, 0) }))
        add(Section("workspace", workspaceTitle, WikiTree.outline(state.nodes, state.expanded, section = WikiSection.Workspace, area = area)))
        add(Section("private", privateTitle, WikiTree.outline(state.nodes, state.expanded, section = WikiSection.Personal, area = area)))
        WikiTree.teamspaces(state.nodes, area).forEach { team -> add(Section("team:$team", teamNames[team] ?: teamFallback, WikiTree.outline(state.nodes, state.expanded, section = WikiSection.Team(team), area = area))) }
    }.filter { it.items.isNotEmpty() }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(focusTeam, sections.size) {
        val target = focusTeam?.let { "team:$it" } ?: return@LaunchedEffect
        var index = 0
        for (s in sections) { if (s.id == target) { list.scrollToItem(index); return@LaunchedEffect }; index += 1 + s.items.size }
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = LocalTabBarInset.current + 16.dp)) {
        sections.forEach { section ->
            item(key = "h:${section.id}") { Text(section.title, style = OdType.mono(12f, FontWeight.Medium), color = c.fg3, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp).semantics { heading() }) }
            items(section.items, key = { "${section.id}:${it.node.id}" }) { item ->
                WikiRow(item, state.nodes, item.node.id in state.expanded, selected == item.node.id, { a.onToggle(item.node.id) }) { a.onOpen(item.node.id) }
            }
        }
        if (a.onToday != null || a.onTrash != null || a.onTemplates != null) item(key = "footer") {
            Row(Modifier.padding(12.dp), Arrangement.spacedBy(8.dp)) {
                a.onToday?.let { ActionChip(stringResource(R.string.wiki_today), it, tag = "wiki-today") }
                a.onTemplates?.let { ActionChip(stringResource(R.string.wiki_templates), it, tag = "wiki-templates") }
                a.onTrash?.let { ActionChip(stringResource(R.string.wiki_trash), it, tag = "wiki-trash") }
            }
        }
    }
}

@Composable
fun WikiRow(item: WikiOutlineItem, nodes: List<WikiNode>, expanded: Boolean, selected: Boolean, onToggle: () -> Unit, onOpen: () -> Unit) {
    val c = OpendeskTheme.colors
    val hasKids = WikiTree.treeChildren(nodes, item.node.id).isNotEmpty()
    val label = stringResource(if (expanded) R.string.wiki_collapse else R.string.wiki_expand)
    Row(
        Modifier.fillMaxWidth().background(if (selected) c.hover else Color.Transparent).tap(onClick = onOpen).padding(start = (8 + item.level * 18).dp, end = 16.dp).testTag("wiki-row-${item.node.id}"),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        if (hasKids) Icon(
            if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, contentDescription = label, tint = c.fg3,
            modifier = Modifier.tap(onClick = onToggle).padding(8.dp).size(16.dp).semantics { contentDescription = label }.testTag("wiki-toggle-${item.node.id}"),
        )
        else Box(Modifier.size(32.dp))
        PageIcon(item.node.icon)
        Text(item.node.displayTitle, style = OdType.text(15f, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 8.dp), color = if (selected) c.fg else c.fg2)
        if (item.node.verified) Icon(Icons.Outlined.CheckCircle, contentDescription = "Verified", tint = c.okText, modifier = Modifier.size(14.dp))
    }
}
