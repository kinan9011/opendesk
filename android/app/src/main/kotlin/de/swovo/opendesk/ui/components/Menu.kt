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
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** What a menu row's icon says: nothing special, Ollie (violet, like every AI thing), or a way out (danger). */
enum class MenuTone { Neutral, Ai, Danger }

private val Gutter = 16.dp

/**
 * A titled group of [MenuRow]s on one rounded card: the app's menu. The card is the chrome grey on the white panel
 * (the web's layered surfaces), rows are separated by hairlines that start under the title, and an optional footer
 * explains the group. Put a [MenuDivider] between rows (or use [menuItems]).
 */
@Composable
fun MenuGroup(title: String?, modifier: Modifier = Modifier, footer: String? = null, footerTag: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val colors = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.labelSmall,
                color = colors.fg3,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
            )
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Panel)).background(colors.chrome).border(BorderStroke(1.dp, colors.line), RoundedCornerShape(Radius.Panel))) {
            content()
        }
        if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.padding(horizontal = 4.dp).then(if (footerTag != null) Modifier.testTag(footerTag) else Modifier))
    }
}

/** The hairline between two rows of a [MenuGroup]; it starts where the row's text does, under the icon. */
@Composable
fun MenuDivider() {
    HorizontalDivider(Modifier.padding(start = Gutter + 32.dp + 12.dp), thickness = 1.dp, color = OpendeskTheme.colors.lineSoft)
}

/** Rows with a hairline between each of them (never after the last). */
@Composable
fun <T> ColumnScope.MenuItems(items: List<T>, row: @Composable (T) -> Unit) {
    items.forEachIndexed { i, item ->
        if (i > 0) MenuDivider()
        row(item)
    }
}

/** The small rounded square that carries a row's icon: neutral on the card, tinted for Ollie and for a way out. */
@Composable
fun IconTile(icon: ImageVector, modifier: Modifier = Modifier, tone: MenuTone = MenuTone.Neutral, size: androidx.compose.ui.unit.Dp = 32.dp) {
    val colors = OpendeskTheme.colors
    val (tint, fill) = when (tone) {
        MenuTone.Neutral -> colors.fg2 to colors.surface
        MenuTone.Ai -> colors.violet to colors.violet.copy(alpha = 0.10f)
        MenuTone.Danger -> colors.dangerFg to colors.dangerFg.copy(alpha = 0.10f)
    }
    Box(
        modifier.size(size).clip(RoundedCornerShape(Radius.Control)).background(fill)
            .then(if (tone == MenuTone.Neutral) Modifier.border(BorderStroke(1.dp, colors.lineSoft), RoundedCornerShape(Radius.Control)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.56f))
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
    onClick: (() -> Unit)? = null,
) {
    val colors = OpendeskTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .background(if (selected) colors.active else Color.Transparent)
            .then(if (onClick != null) Modifier.tap(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = Gutter, vertical = 8.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) IconTile(icon, tone = tone)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (tone == MenuTone.Danger) colors.dangerFg else colors.fg,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        }
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodySmall, color = colors.fg3, maxLines = 1)
        if (checked) Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = colors.fg, modifier = Modifier.size(20.dp))
        if (chevron && onClick != null) Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = colors.fg4, modifier = Modifier.size(20.dp))
    }
}

/** The top of a pushed page: a back arrow (48 dp, announced as Back) and the page's title as a heading. */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, titleTag: String? = null, backTag: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = if (onBack != null) 4.dp else Gutter + 4.dp, end = Gutter, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (onBack != null) {
            Box(
                Modifier.size(48.dp).tap(role = Role.Button, onClick = onBack).then(if (backTag != null) Modifier.testTag(backTag) else Modifier),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = OpendeskTheme.colors.fg) }
        }
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }.then(if (titleTag != null) Modifier.testTag(titleTag) else Modifier),
        )
    }
}
