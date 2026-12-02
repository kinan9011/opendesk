package de.swovo.opendesk.ui.settings

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import de.swovo.opendesk.core.settings.PersonalPage
import de.swovo.opendesk.core.settings.SettingsCatalog
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.core.settings.SettingsGroup
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.ListDetailHost
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuItems
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.PageHeader
import de.swovo.opendesk.ui.account.accountHue
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** One row of the settings menu: a heading or a page. The id of a page is its catalog id (`me/profile`, `ws/members`). */
sealed interface MenuEntry {
    data class Heading(val title: String) : MenuEntry
    data class Page(val id: String, val title: String) : MenuEntry
}

/** The menu for [ctx]: the person's own pages first (Account on top), then each group of the workspace's pages the role and the workspace allow. Only built pages. */
fun menuEntries(ctx: SettingsContext): List<MenuEntry> = buildList {
    add(MenuEntry.Heading("Your settings"))
    SettingsCatalog.personal(ctx).forEach { add(MenuEntry.Page(it.path, it.title)) }
    SettingsGroup.entries.forEach { group ->
        val pages = SettingsCatalog.visible(group, ctx)
        if (pages.isNotEmpty()) { add(MenuEntry.Heading(group.title)); pages.forEach { add(MenuEntry.Page(it.id, it.title)) } }
    }
    SettingsPage.entries.filter { it.group == null && SettingsCatalog.isVisible(it, ctx) }.let { rest ->
        if (rest.isNotEmpty()) rest.forEach { add(MenuEntry.Page(it.id, it.title)) }
    }
}

/** The menu on its own (tested directly). A group per heading: a card of rows with hairlines, each row an icon tile, the page's title and a chevron. Rows are tagged by page id. */
@Composable
fun SettingsMenu(
    entries: List<MenuEntry>, selected: String?, onOpen: (String) -> Unit, modifier: Modifier = Modifier,
    /** The Account home's top (title, profile, accounts) in place of the plain "Settings" title; null keeps the title. */
    header: (@Composable () -> Unit)? = null,
    /** The Account home's bottom (sign out, delete account, version). */
    footer: (@Composable () -> Unit)? = null,
) {
    val groups = remember(entries) {
        buildList<Pair<String?, List<MenuEntry.Page>>> {
            var title: String? = null
            var rows = mutableListOf<MenuEntry.Page>()
            fun flush() { if (rows.isNotEmpty() || title != null) add(title to rows.toList()) }
            for (e in entries) when (e) {
                is MenuEntry.Heading -> { flush(); title = e.title; rows = mutableListOf() }
                is MenuEntry.Page -> rows += e
            }
            flush()
        }
    }
    LazyColumn(modifier.fillMaxSize().testTag("settings-menu"), contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item(key = "title") { if (header != null) header() else PageHeader(stringResource(R.string.nav_settings)) }
        items(groups, key = { (title, rows) -> "h:${title ?: rows.firstOrNull()?.id}" }) { (title, rows) ->
            MenuGroup(title) {
                MenuItems(rows) { e ->
                    val (icon, tone) = settingsIcon(e.id)
                    MenuRow(e.title, icon = icon, tone = tone, hue = accountHue(e.id), chevron = true, selected = e.id == selected, tag = "settings-menu-${e.id.replace('/', '-')}", onClick = { onOpen(e.id) })
                }
            }
        }
        if (footer != null) item(key = "footer") { footer() }
    }
}

/**
 * The settings: the menu beside the page on a wide window (list-detail), the menu then the page on a phone. The selected page is its id and
 * nothing else; what is typed in a page lives in the settings hub, so rotating or folding loses nothing.
 */
@Composable
fun SettingsHost(
    ctx: SettingsContext,
    selected: String?,
    onSelected: (String?) -> Unit,
    modifier: Modifier = Modifier,
    adaptiveInfo: WindowAdaptiveInfo = currentWindowAdaptiveInfo(),
    escape: SettingsEscape? = null,
    /** The Account home's top and bottom around the menu (`AccountHomeProvider`); without them the menu starts with a plain title. */
    homeHeader: (@Composable () -> Unit)? = null,
    homeFooter: (@Composable () -> Unit)? = null,
    page: @Composable (id: String, compact: Boolean, close: () -> Unit) -> Unit,
) {
    val wide = adaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val entries = remember(ctx) { menuEntries(ctx) }
    val known = remember(entries) { entries.filterIsInstance<MenuEntry.Page>().map { it.id }.toSet() }
    // A selection the role or the workspace no longer allows is not shown (a role change, a feature turned off).
    val effective = selected?.takeIf { it in known } ?: if (wide) PersonalPage.Account.path else null
    ListDetailHost(
        selected = effective, onSelected = onSelected, listWidthDp = 280f, modifier = modifier, adaptiveInfo = adaptiveInfo,
        empty = { EmptyState("Settings", "Pick a page from the list.") },
        list = { open -> SettingsMenu(entries, effective, open, header = homeHeader, footer = homeFooter) },
        detail = { id, compact, close ->
            // On a phone the page is the whole screen: Escape (after any open record) goes back to the menu. Beside the menu it never empties the pane.
            if (escape != null) DisposableEffect(compact, close, escape) {
                escape.closePage = if (compact) close else null
                onDispose { if (escape.closePage === close) escape.closePage = null }
            }
            page(id, compact, close)
        },
    )
}
