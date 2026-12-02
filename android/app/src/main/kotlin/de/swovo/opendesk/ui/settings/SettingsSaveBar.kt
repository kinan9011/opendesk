package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.EdgeFade
import de.swovo.opendesk.ui.components.HideTabBar
import de.swovo.opendesk.ui.components.tapPressed
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.pressScale

/** What a page's unsaved changes ask of the save bar: the iPhone's `settingsSaveBar`. */
@Stable
class SaveBarSpec(
    val saveTitle: String, val problem: String?, val saving: Boolean, val canSave: Boolean, val saveTag: String?,
    val onSave: () -> Unit, val onDiscard: () -> Unit,
)

/** Where the page scaffold shows the save bar a page asks for (the page and its bar are far apart in the tree, so the page leaves its request here). */
@Stable
class SaveBarHost {
    var spec by mutableStateOf<SaveBarSpec?>(null)
}

val LocalSaveBarHost = staticCompositionLocalOf<SaveBarHost?> { null }

/**
 * A page with changes that are not saved says so here: while [dirty], a floating Save capsule and a round Discard button take
 * the tab bar's place under the page, and going back asks before the changes are thrown away. Call it anywhere in the page.
 * Without a scaffold around it the bar is drawn where it is called.
 */
@Composable
fun SettingsSaveBar(
    dirty: Boolean, saving: Boolean, onSave: () -> Unit, onDiscard: () -> Unit,
    saveTitle: String = "Save changes", problem: String? = null, canSave: Boolean = true, saveTag: String? = null,
) {
    val host = LocalSaveBarHost.current
    val spec = if (dirty) SaveBarSpec(saveTitle, problem, saving, canSave, saveTag, onSave, onDiscard) else null
    if (host == null) { if (spec != null) { HideTabBar(); SaveBarRow(spec) }; return }
    SideEffect { host.spec = spec }
    DisposableEffect(host) { onDispose { host.spec = null } }
}

/** The bar as the scaffold draws it, over the foot of the page: a fade into the chrome grey, what stops it saving, then Save and Discard. */
@Composable
internal fun BoxScope.SaveBarOverlay(spec: SaveBarSpec) {
    HideTabBar()
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
        EdgeFade(Modifier.align(Alignment.BottomCenter), height = 120.dp, fromTop = false)
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 8.dp)) { SaveBarRow(spec) }
    }
}

@Composable
private fun SaveBarRow(spec: SaveBarSpec) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().testTag("settings-save-bar"), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        if (spec.problem != null) {
            Row(
                Modifier.clip(CircleShape).glass(CircleShape).padding(horizontal = 14.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("settings-save-problem"),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = Hue.Red.text, modifier = Modifier.size(15.dp))
                Text(spec.problem, style = OdType.text(13f, FontWeight.Medium), color = Hue.Red.text)
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val usable = spec.canSave && !spec.saving
            val saveSource = remember { MutableInteractionSource() }
            Box(
                Modifier.weight(1f).height(56.dp).pressScale(saveSource, 0.97f).clip(CircleShape).background(if (spec.canSave) c.inverse else c.inverse.copy(alpha = 0.35f))
                    .tapPressed(saveSource, enabled = usable, onClick = spec.onSave).then(if (spec.saveTag != null) Modifier.testTag(spec.saveTag) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                // A static mark while saving, as every button: no endless animation in a form.
                Text(if (spec.saving) "…" else spec.saveTitle, style = OdType.text(16f, FontWeight.SemiBold), color = c.inverseFg, maxLines = 1)
            }
            val discardSource = remember { MutableInteractionSource() }
            Box(
                Modifier.size(56.dp).pressScale(discardSource, 0.9f).glass(CircleShape).tapPressed(discardSource, enabled = !spec.saving, onClick = spec.onDiscard)
                    .semantics { contentDescription = "Discard changes" }.testTag("settings-discard"),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null, tint = c.fg, modifier = Modifier.size(20.dp)) }
        }
    }
}
