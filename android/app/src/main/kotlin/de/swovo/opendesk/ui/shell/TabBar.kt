package de.swovo.opendesk.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import de.swovo.opendesk.ui.components.tapPressed
import de.swovo.opendesk.ui.components.tapPressedOrHold
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.animateOdDp
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.pressScale
import de.swovo.opendesk.ui.theme.rememberHaptics

private val ItemWidth = 74.dp
private val ItemHeight = 46.dp

/** The tab's glyph: filled while it is the open tab, outlined otherwise (the iPhone swaps the SF Symbol's `.fill`). */
@Suppress("DEPRECATION")
private fun glyph(section: Section, selected: Boolean): ImageVector = when {
    !selected -> section.phoneIcon
    section == Section.Inbox -> Icons.Filled.Inbox
    section == Section.Notifications -> Icons.Filled.Notifications
    section == Section.Settings -> Icons.Filled.AccountCircle
    else -> section.phoneIcon
}

/**
 * The phone's tab bar (`TabBar.swift`): a floating glass capsule with an icon for each tab, and a soft tile that slides to
 * the open one. A count rides the corner of a tab that has something unseen ("99+" past 99). A tab is a button that says
 * whether it is selected, and its name is its description since the bar draws no labels. A tab in [onLongPress] does that on a
 * long press (the Account tab opens the account switcher).
 */
@Composable
fun OdTabBar(sections: List<Section>, selected: Section, onSelect: (Section) -> Unit, modifier: Modifier = Modifier, badges: Map<Section, Int> = emptyMap(), haze: HazeState? = null, onLongPress: Map<Section, () -> Unit> = emptyMap()) {
    val c = OpendeskTheme.colors
    val haptics = rememberHaptics()
    val index = sections.indexOf(selected).coerceAtLeast(0)
    val x by animateOdDp(ItemWidth * index, Feel.Snappy, "tab-tile")
    Box(modifier.glass(RoundedCornerShape(50), state = haze).padding(5.dp).testTag("nav-bar")) {
        Box(Modifier.offset(x = x).size(ItemWidth, ItemHeight).clip(RoundedCornerShape(50)).background(c.fg.copy(alpha = 0.08f)))
        Row {
            for (section in sections) {
                val isSelected = section == selected
                val source = remember { MutableInteractionSource() }
                val label = stringResource(section.phoneLabel)
                val hold = onLongPress[section]
                val select = { if (!isSelected) haptics.selection(); onSelect(section) }
                Box(
                    Modifier.size(ItemWidth, ItemHeight).pressScale(source, 0.97f)
                        .let { if (hold == null) it.tapPressed(source, role = Role.Tab) { select() } else it.tapPressedOrHold(source, onLongClick = { haptics.tap(); hold() }, role = Role.Tab) { select() } }
                        .semantics { this.selected = isSelected; contentDescription = label }
                        .testTag("nav-item-${section.name}"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(glyph(section, isSelected), contentDescription = null, tint = if (isSelected) c.fg else c.fg3, modifier = Modifier.size(22.dp))
                    val count = badges[section] ?: 0
                    if (count > 0) {
                        Box(
                            Modifier.align(Alignment.Center).offset(x = 13.dp, y = (-10).dp).defaultMinSize(16.dp, 16.dp).clip(CircleShape).background(c.surface).padding(1.5.dp)
                                .clip(RoundedCornerShape(50)).background(Hue.Blue.solid).padding(horizontal = 4.5.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(if (count > 99) "99+" else count.toString(), style = OdType.mono(9.5f, androidx.compose.ui.text.font.FontWeight.Medium), color = OdWhite, maxLines = 1) }
                    }
                }
            }
        }
    }
}
