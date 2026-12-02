package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.animateOdColor
import de.swovo.opendesk.ui.theme.animateOdDp
import de.swovo.opendesk.ui.theme.rememberHaptics

/**
 * The iPhone's switch drawn by the app (never the platform's): a 51 x 31 track, green when on and the quiet grey when off, with a
 * white thumb that slides across. It is one switch for a screen reader: [label] names it, and it says whether it is on. The box
 * around the track is 48 tall, so a thumb always finds it.
 */
@Composable
fun SettingsSwitch(checked: Boolean, onChange: (Boolean) -> Unit, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null) {
    val c = OpendeskTheme.colors
    val haptics = rememberHaptics()
    val track by animateOdColor(if (checked) Hue.Green.solid else c.active, Feel.Fade, "switch-track")
    val thumbX by animateOdDp(if (checked) 22.dp else 2.dp, Feel.Snappy, "switch-thumb")
    Box(
        modifier.sizeIn(minWidth = 51.dp, minHeight = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = { haptics.selection(); onChange(it) })
            .semantics { contentDescription = label }
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(51.dp, 31.dp).alpha(if (enabled) 1f else 0.5f).clip(CircleShape).background(track)) {
            Box(Modifier.padding(top = 2.dp).offset(x = thumbX).size(27.dp).shadow(2.dp, CircleShape, clip = false).clip(CircleShape).background(OdWhite))
        }
    }
}
