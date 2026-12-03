package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.ui.components.ConfirmDialog
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.PageHeader
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.SkeletonRows
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.components.IconTile
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * A settings page: the iPhone's inline title bar (a glass Back circle and the title), then its content on the chrome grey in a column that
 * stays readable on a wide pane. Unsaved changes (a page's [SettingsSaveBar]) float a Save capsule and a Discard circle over its foot, and
 * Back then asks before throwing them away.
 */
@Composable
fun SettingsPageScaffold(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val colors = OpendeskTheme.colors
    val host = remember { SaveBarHost() }
    var asking by remember { mutableStateOf(false) }
    val spec = host.spec
    // Back with changes on the page asks first; without, it goes straight back.
    val guarded: (() -> Unit)? = if (onBack == null) null else { { if (host.spec != null) asking = true else onBack() } }
    CompositionLocalProvider(LocalSaveBarHost provides host) {
        Box(modifier.fillMaxSize().background(colors.chrome).testTag("settings-page"), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = if (spec != null) 140.dp else 24.dp + LocalTabBarInset.current),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PageHeader(title, onBack = guarded, titleTag = "settings-title", backTag = "settings-back")
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) { content() }
            }
            if (spec != null) Box(Modifier.widthIn(max = 640.dp).fillMaxSize()) { SaveBarOverlay(spec) }
        }
        if (asking && onBack != null) ConfirmDialog(
            "Discard your changes?", "What you changed on this page isn't saved yet.", "Discard",
            onConfirm = { asking = false; host.spec?.onDiscard?.invoke(); onBack() }, onDismiss = { asking = false }, destructive = true,
        )
    }
}

/** What a row says to the section's panel: it runs edge to edge, and its hairline starts [inset] in (under the text, past the icon tile). */
private class Bleed(val inset: Dp) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = this@Bleed
}

/** Lets a wrapper (a row with an action beside it) run edge to edge in its section's panel, as a [SettingsRow] does. */
fun Modifier.settingsBleed(): Modifier = this.then(Bleed(PlainInset))

private val RowInset = 14.dp + 30.dp + 12.dp
private val PlainInset = 14.dp
private val PadH = 14.dp
private val PadV = 12.dp

/**
 * One white panel for a section's children: rows run edge to edge with a soft hairline between them, anything else (a field, a line of
 * text, chips, a button) sits inset and spaced. The panel draws the hairlines itself, so the rows never know where they are.
 */
@Composable
private fun SectionPanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = OpendeskTheme.colors
    var lines by remember { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    val shape = RoundedCornerShape(OdRadius.Card)
    Layout(
        content,
        modifier.fillMaxWidth().clip(shape).background(c.surface).border(BorderStroke(1.dp, c.line), shape)
            .drawBehind { for ((y, inset) in lines) drawLine(c.lineSoft, Offset(inset.toFloat(), y.toFloat()), Offset(size.width, y.toFloat()), 1.dp.toPx()) },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val padH = PadH.roundToPx(); val padV = PadV.roundToPx()
        val bleeds = measurables.map { it.parentData as? Bleed }
        val placeables = measurables.mapIndexed { i, m ->
            if (bleeds[i] != null) m.measure(Constraints(minWidth = width, maxWidth = width))
            else m.measure(Constraints(maxWidth = width - 2 * padH))
        }
        var y = 0
        val tops = IntArray(placeables.size)
        val found = ArrayList<Pair<Int, Int>>()
        placeables.forEachIndexed { i, p ->
            val bleed = bleeds[i] != null
            val prevBleed = i > 0 && bleeds[i - 1] != null
            val nextBleed = i < placeables.lastIndex && bleeds[i + 1] != null
            if (i > 0 && (bleed || prevBleed)) found += y to (bleeds[i]?.inset ?: PlainInset).roundToPx()
            val top = if (bleed) 0 else padV
            val bottom = if (bleed) 0 else if (i == placeables.lastIndex || nextBleed) padV else 0
            tops[i] = y + top
            y += top + p.height + bottom
        }
        if (found != lines) lines = found
        layout(width, y) { placeables.forEachIndexed { i, p -> p.placeRelative(if (bleeds[i] != null) 0 else padH, tops[i]) } }
    }
}

/** A titled group of rows in one panel, with a line of explanation under it; [count] is the small mono figure at the end of the heading. */
@Composable
fun SettingsSection(title: String?, modifier: Modifier = Modifier, footer: String? = null, count: Int? = null, content: @Composable () -> Unit) {
    val colors = OpendeskTheme.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(title, Modifier.weight(1f))
            if (count != null) Text(count.toString(), style = OdType.mono(11.5f), color = colors.fg3, modifier = Modifier.padding(end = 4.dp))
        }
        SectionPanel { content() }
        if (footer != null) Text(footer, style = OdType.footnote, color = colors.fg3, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/**
 * A row that opens something (a chevron says so), or only informs when [onClick] is null. Inside a [SettingsSection] it runs edge to edge
 * and the panel draws the hairline above it. [hue] tints its icon tile (the AI pages are violet, the rest grey).
 */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: String? = null,
    tag: String? = null,
    icon: ImageVector? = null,
    hue: Hue? = null,
    onClick: (() -> Unit)? = null,
) {
    MenuRow(
        title, modifier.then(Bleed(if (icon != null) RowInset else PlainInset)),
        icon = icon, subtitle = subtitle, trailing = trailing, hue = hue, chevron = true, tag = tag, onClick = onClick,
    )
}

/** A row with the iPhone's switch (drawn by the app, never the platform's). A disabled one is a read-only row, dimmed. */
@Composable
fun ToggleRow(
    title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, enabled: Boolean = true,
    tag: String? = null, icon: ImageVector? = null, hue: Hue? = null,
) {
    val colors = OpendeskTheme.colors
    Row(
        modifier.then(Bleed(if (icon != null) RowInset else PlainInset)).fillMaxWidth().heightIn(min = 52.dp).alpha(if (enabled) 1f else 0.5f).padding(start = 14.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) IconTile(icon, hue = hue)
        Column(Modifier.weight(1f)) {
            Text(title, style = OdType.body, color = colors.fg)
            if (subtitle != null) Text(subtitle, style = OdType.footnote, color = colors.fg3)
        }
        SettingsSwitch(checked, { if (enabled) onChange(it) }, title, enabled = enabled, tag = tag)
    }
}

/** A page's first load: skeleton rows in a panel (the iPhone's `InboxLoadGate`), named "Loading" and announced politely. [panel] false is the rows alone, inside a panel already. */
@Composable
fun SettingsLoading(modifier: Modifier = Modifier, rows: Int = 4, panel: Boolean = true) {
    val named = modifier.semantics { contentDescription = "Loading"; liveRegion = LiveRegionMode.Polite }
    if (panel) Panel(named) { SkeletonRows(rows = rows) } else SkeletonRows(named, rows)
}

/** What a person with a read-only role sees where controls would be: a quiet note with a lock. */
@Composable
fun ReadOnlyNote(text: String = "You can read this page. Changing it is for admins.", modifier: Modifier = Modifier) {
    Notice(text, modifier.testTag("read-only-note"), icon = Icons.Outlined.Lock)
}

/** The fixed line for a refusal (a `403`); the server's text is never shown for one. */
@Composable
fun RefusedNote(modifier: Modifier = Modifier, text: String = RefusalText.Write) {
    Notice(text, modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("refused-note"), hue = Hue.Red, icon = Icons.Outlined.Lock)
}

/** Opens another settings page by its menu id (a link inside a page, such as Behaviour's "Email answers"); provided by the settings screen, a no-op where there is none. */
val LocalOpenSettingsPage = staticCompositionLocalOf<(String) -> Unit> { {} }
