package de.swovo.opendesk.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.odContentSize
import kotlinx.coroutines.delay

/** A search a header offers: the text in it, and what to do as it changes. Held by the screen, never saved. */
class HeaderSearch(val query: String, val onQuery: (String) -> Unit, val placeholder: String = "Search")

/**
 * The header of a list screen (`GlassHeaderBar.swift`): a glass menu circle, the title at 19 SemiBold over a grey subtitle, a
 * search circle that opens into a 44 tall glass capsule with a close circle beside it, and the screen's own buttons at the end.
 */
@Composable
fun GlassHeaderBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onMenu: (() -> Unit)? = LocalOpenScope.current,
    search: HeaderSearch? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = OpendeskTheme.colors
    var searching by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().odContentSize().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (searching && search != null) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { delay(120); runCatching { focus.requestFocus() } }
            Row(Modifier.weight(1f).height(44.dp).glass(CircleShape).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Search, contentDescription = null, tint = c.fg2, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f)) {
                    if (search.query.isEmpty()) Text(search.placeholder, style = OdType.text(16f), color = c.fg3)
                    BasicTextField(
                        search.query, search.onQuery, singleLine = true, textStyle = OdType.text(16f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false), keyboardActions = KeyboardActions(onSearch = {}),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = search.placeholder }.testTag("header-search").trackTyping(),
                    )
                }
                if (search.query.isNotEmpty()) {
                    Icon(Icons.Outlined.Close, contentDescription = "Clear", tint = c.fg3, modifier = Modifier.size(18.dp).tap { search.onQuery("") })
                }
            }
            GlassCircleButton(Icons.Outlined.Close, "Close search", { search.onQuery(""); searching = false }, tag = "header-search-close")
        } else {
            if (onMenu != null) GlassCircleButton(Icons.Filled.Menu, "Menu", onMenu, tag = "header-menu")
            Column(Modifier.weight(1f)) {
                Text(title, style = OdType.text(19f, FontWeight.SemiBold, -0.02f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() }.testTag("header-title"))
                if (subtitle != null) Text(subtitle, style = OdType.text(13f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (search != null) GlassCircleButton(Icons.Outlined.Search, "Search", { searching = true }, tag = "header-search-open")
            trailing()
        }
    }
}

/** The title of a screen with no list controls (Account): 26 SemiBold and an optional grey line. */
@Composable
fun TitleHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 6.dp)) {
        Text(title, style = OdType.text(26f, FontWeight.SemiBold, -0.03f), color = OpendeskTheme.colors.fg, modifier = Modifier.semantics { heading() }.testTag("title-header"))
        if (subtitle != null) Text(subtitle, style = OdType.subheadline, color = OpendeskTheme.colors.fg3)
    }
}

/** The top of a sheet: a 20 SemiBold title, a grey line, and a 32 dp close circle. */
@Composable
fun SheetHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null, onClose: (() -> Unit)? = null) {
    val c = OpendeskTheme.colors
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = OdType.text(20f, FontWeight.SemiBold, -0.02f), color = c.fg, modifier = Modifier.semantics { heading() })
            if (subtitle != null) Text(subtitle, style = OdType.callout, color = c.fg3)
        }
        if (onClose != null) {
            Box(Modifier.tap(onClick = onClick(onClose)).semantics { contentDescription = "Close" }, Alignment.Center) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(c.active), Alignment.Center) { Icon(Icons.Outlined.Close, contentDescription = null, tint = c.fg2, modifier = Modifier.size(15.dp)) }
            }
        }
    }
}

private fun onClick(f: () -> Unit): () -> Unit = f
