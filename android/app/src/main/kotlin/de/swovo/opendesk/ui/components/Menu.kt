package de.swovo.opendesk.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** What a menu row's icon says: nothing special, Ollie (violet, like every AI thing), or a way out (red). */
enum class MenuTone { Neutral, Ai, Danger }

private val Gutter = 16.dp

/** Where a row's text starts, so the hairline between rows can start there: the row's padding, the 30 dp tile and the gap. */
private val TextInset = 14.dp + 30.dp + 12.dp

/**
 * A titled group of [MenuRow]s in one white panel: the iPhone's `AccountSection`. A small grey heading above, rows separated by
 * hairlines that start under the title, and an optional footer that explains the group. Put a [MenuDivider] between rows
 * (or use [MenuItems]).
 */
@Composable
fun MenuGroup(title: String?, modifier: Modifier = Modifier, footer: String? = null, footerTag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) SectionLabel(title)
        Panel(content = content)
        if (footer != null) Text(footer, style = OdType.footnote, color = colors.fg3, modifier = Modifier.padding(horizontal = 4.dp).then(if (footerTag != null) Modifier.testTag(footerTag) else Modifier))
    }
}

/** The hairline between two rows of a [MenuGroup]; it starts where the row's text does, under the icon. */
@Composable
fun MenuDivider() = Hairline(inset = TextInset)

/** Rows with a hairline between each of them (never after the last). */
@Composable
fun <T> ColumnScope.MenuItems(items: List<T>, row: @Composable (T) -> Unit) {
    items.forEachIndexed { i, item ->
        if (i > 0) MenuDivider()
        row(item)
    }
}

/**
 * The small rounded square that carries a row's icon (30 dp): the hue's wash at 13% with its own hairline and the symbol in the
 * hue's text colour; grey rows sit on the quiet `active` tile. Ollie's rows are violet, a way out is red.
 */
@Composable
fun IconTile(icon: ImageVector, modifier: Modifier = Modifier, tone: MenuTone = MenuTone.Neutral, size: androidx.compose.ui.unit.Dp = 30.dp, hue: Hue? = null) {
    val colors = OpendeskTheme.colors
    val h = hue ?: when (tone) { MenuTone.Neutral -> Hue.Gray; MenuTone.Ai -> Hue.Violet; MenuTone.Danger -> Hue.Red }
    val shape = RoundedCornerShape(size * 0.28f)
    val gray = h == Hue.Gray
    Box(
        modifier.size(size).clip(shape).background(if (gray) colors.active else h.solid.copy(alpha = 0.13f)).border(BorderStroke(0.5.dp, if (gray) colors.line else h.line), shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (gray) colors.fg2 else h.text, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * One row of a menu: an icon tile, a title (and a line under it), a value and a chevron when it opens something, a tick when
 * it is the current choice. Taps go through [tap] like every control. A row without [onClick] only informs.
 */
@Composable
fun MenuRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    trailing: String? = null,
    tone: MenuTone = MenuTone.Neutral,
    chevron: Boolean = false,
    checked: Boolean = false,
    selected: Boolean = false,
    tag: String? = null,
    hue: Hue? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = OpendeskTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp)
            .background(if (selected) colors.hover else Color.Transparent)
            .then(if (onClick != null) Modifier.tap(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) IconTile(icon, tone = tone, hue = hue)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = OdType.body,
                color = if (tone == MenuTone.Danger) colors.dangerFg else colors.fg,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) Text(subtitle, style = OdType.footnote, color = colors.fg3)
        }
        if (trailing != null) Text(trailing, style = OdType.text(14.5f), color = colors.fg3, maxLines = 1)
        if (checked) Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = colors.fg, modifier = Modifier.size(20.dp))
        if (chevron && onClick != null) Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = colors.fg4, modifier = Modifier.size(16.dp))
    }
}

/**
 * The top of a pushed page: the iPhone's inline title bar. A glass back circle (announced as Back) and the page's title in
 * 16 SemiBold as a heading.
 */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, titleTag: String? = null, backTag: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = if (onBack != null) 12.dp else Gutter + 4.dp, end = Gutter, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onBack != null) GlassCircleButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onBack, tag = backTag)
        Text(
            title,
            style = OdType.headline,
            modifier = Modifier.semantics { heading() }.then(if (titleTag != null) Modifier.testTag(titleTag) else Modifier),
        )
    }
}
