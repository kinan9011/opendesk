package de.swovo.opendesk.ui.directory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import de.swovo.opendesk.ui.components.LocalShellInset
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.PageHeader
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.glass
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/*
 * Pieces the Contacts, Knowledge base, Wiki, Mail, Reports and Spaces screens share: the iPhone's list row (an avatar or a mark
 * on the left, two lines and a trailing meta on the right) and pull to refresh for a list whose store can reload.
 */

/**
 * Pull to refresh over [content]: the list reloads from its store, and the indicator shows until the reload ends. Without
 * [onRefresh] it only holds the content. The reload runs in the screen's scope, so leaving the screen stops waiting for it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullRefresh(onRefresh: (suspend () -> Unit)?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (onRefresh == null) { Box(modifier) { content() }; return }
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { scope.launch { refreshing = true; try { onRefresh() } finally { refreshing = false } } },
        modifier = modifier,
    ) { content() }
}

/**
 * A row of a list in the iPhone's shape: [leading] (an avatar of 34 to 38, or a tile), a column of lines at 3 dp apart and an optional
 * [trailing] at the end, 16 dp from the edges and 11 dp top and bottom. [selected] washes it in hover grey (the open record beside a list).
 */
@Composable
fun ListRow(
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    tag: String? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth()
            .background(if (selected) OpendeskTheme.colors.hover else Color.Transparent)
            .then(if (onClick != null) Modifier.tap(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 11.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        Arrangement.spacedBy(12.dp), Alignment.Top,
    ) {
        if (leading != null) Box(Modifier.padding(top = 1.dp)) { leading() }
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp), content = content)
        if (trailing != null) trailing()
    }
}

/** Chips that wrap onto the next line (the iPhone's `DirectoryFlow`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipFlow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(modifier, Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) { content() }
}

/**
 * A pushed page of the iPhone: the inline [PageHeader] (a glass back circle where [onBack] is given, the title as a heading) on the grey
 * chrome, and the page's panels scrolling below it with room for the floating tab bar. [tag] marks the scrolling column.
 */
@Composable
fun DetailScreen(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, tag: String? = null, backTag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    DetailFrame(title, onBack, modifier, backTag) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = LocalTabBarInset.current + 16.dp)
                .then(if (tag != null) Modifier.testTag(tag) else Modifier),
            Arrangement.spacedBy(14.dp), content = content,
        )
    }
}

/** The frame of a pushed page without its scrolling: the grey chrome under the safe area, the inline [PageHeader], then [content] (a page that scrolls in more than one column lays them out itself). */
@Composable
fun DetailFrame(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, backTag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val inset = LocalShellInset.current
    Column(
        modifier.fillMaxSize().background(OpendeskTheme.colors.chrome)
            .then(if (inset) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))),
    ) {
        PageHeader(title, onBack = onBack, backTag = backTag)
        content()
    }
}

/**
 * A search that stays open under a header: a 44 tall glass capsule with a magnifier, the text and a clear mark. It is used where a hardware
 * keyboard's search shortcut must find the field ([focus]); elsewhere the header's own search circle does the job.
 */
@Composable
fun SearchCapsule(query: String, onQuery: (String) -> Unit, placeholder: String, tag: String, modifier: Modifier = Modifier, focus: FocusRequester? = null) {
    val c = OpendeskTheme.colors
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(44.dp).glass(CircleShape).padding(horizontal = 14.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = c.fg2, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(placeholder, style = OdType.text(16f), color = c.fg3)
            BasicTextField(
                query, onQuery, singleLine = true, textStyle = OdType.text(16f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = {}),
                modifier = Modifier.fillMaxWidth().let { m -> if (focus != null) m.focusRequester(focus) else m }
                    .semantics { contentDescription = placeholder }.testTag(tag).trackTyping(),
            )
        }
        if (query.isNotEmpty()) Icon(Icons.Outlined.Close, contentDescription = "Clear", tint = c.fg3, modifier = Modifier.size(18.dp).tap { onQuery("") })
    }
}

/** The hue of a label: its stored colour when that is one of the palette's names, otherwise one taken from its name so it never changes. */
fun tagHue(color: String?, name: String): de.swovo.opendesk.ui.theme.Hue =
    de.swovo.opendesk.ui.theme.Hue.entries.firstOrNull { it.name.equals(color, ignoreCase = true) } ?: if (color.isNullOrEmpty()) de.swovo.opendesk.ui.theme.Hue.Gray else de.swovo.opendesk.ui.theme.avatarHue(name)
