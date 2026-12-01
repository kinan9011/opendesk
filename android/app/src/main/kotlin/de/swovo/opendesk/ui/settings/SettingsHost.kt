package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.clickable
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
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.components.ListDetailHost
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** One row of the settings menu: a heading or a page. The id of a page is its catalog id (`me/profile`, `ws/members`). */
sealed interface MenuEntry {
    data class Heading(val title: String) : MenuEntry
    data class Page(val id: String, val title: String) : MenuEntry
}

/** The menu for [ctx]: the person's own pages first (Account on top), then each group of the workspace's pages the role and the workspace allow. Only built pages. */
fun menuEntries(ctx: SettingsContext): List<MenuEntry> = buildList {
    add(MenuEntry.Heading("Your settings"))
    SettingsCatalog.personal().forEach { add(MenuEntry.Page(it.path, it.title)) }
    SettingsGroup.entries.forEach { group ->
        val pages = SettingsCatalog.visible(group, ctx)
        if (pages.isNotEmpty()) { add(MenuEntry.Heading(group.title)); pages.forEach { add(MenuEntry.Page(it.id, it.title)) } }
    }
    SettingsPage.entries.filter { it.group == null && SettingsCatalog.isVisible(it, ctx) }.let { rest ->
        if (rest.isNotEmpty()) rest.forEach { add(MenuEntry.Page(it.id, it.title)) }
    }
}

/** The menu on its own (tested directly). Rows are keyed by page id, headings by their title. */
@Composable
fun SettingsMenu(entries: List<MenuEntry>, selected: String?, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = OpendeskTheme.colors
    LazyColumn(modifier.fillMaxSize().testTag("settings-menu"), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)) {
        items(entries, key = { e -> when (e) { is MenuEntry.Heading -> "h:${e.title}"; is MenuEntry.Page -> "p:${e.id}" } }) { e ->
            when (e) {
                is MenuEntry.Heading -> Text(e.title, style = MaterialTheme.typography.labelMedium, color = colors.fg3, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp).semantics { heading() })
                is MenuEntry.Page -> Text(
                    e.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (e.id == selected) colors.fg else colors.fg2,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onOpen(e.id) }
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("settings-menu-${e.id.replace('/', '-')}"),
                )
            }
        }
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
        list = { open -> SettingsMenu(entries, effective, open) },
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
