package de.swovo.opendesk.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import de.swovo.opendesk.ui.theme.pressScale

/*
 * The iPhone's buttons (`Buttons.swift`): ink for the main action, outlined for the rest, red for the way out, small chips for
 * options. They shrink a little while pressed instead of rippling. Every tap goes through `tapPressed`, so the touch target is
 * 48 dp even where the drawn button is smaller.
 */

private fun Modifier.tagged(tag: String?) = if (tag != null) this.testTag(tag) else this

@Composable
private fun ButtonLabel(text: String, color: Color, icon: ImageVector?, busy: Boolean, size: Float = 15.5f, weight: FontWeight = FontWeight.SemiBold, leading: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        if (leading != null && !busy) leading()
        else if (icon != null && !busy) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(15.dp))
        // A static mark while busy: no endless animation in a form (it honours reduced motion, and a test can reach idle).
        Text(if (busy) "…" else text, style = OdType.text(size, weight), color = color, maxLines = 1)
    }
}

/** The ink button: the main action, full width and 46 tall by default. Busy ignores taps. */
@Composable
fun InkButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false,
    icon: ImageVector? = null, fullWidth: Boolean = true, height: Dp = 46.dp, tag: String? = null,
) {
    val c = OpendeskTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.then(if (fullWidth) Modifier.fillMaxWidth() else Modifier).defaultMinSize(minHeight = 48.dp).pressScale(source, 0.98f)
            .tapPressed(source, enabled = enabled && !busy, onClick = onClick).tagged(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.then(if (fullWidth) Modifier.fillMaxWidth() else Modifier.padding(horizontal = 0.dp)).height(height).clip(RoundedCornerShape(OdRadius.Control))
                .background(if (enabled) c.inverse else c.inverse.copy(alpha = 0.35f)).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { ButtonLabel(text, c.inverseFg, icon, busy) }
    }
}

/** The outlined button: the way that is not the main one. [color] tints the label (a red "Sign out"). */
@Composable
fun OutlineButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    icon: ImageVector? = null, fullWidth: Boolean = true, height: Dp = 46.dp, color: Color = OpendeskTheme.colors.fg, tag: String? = null,
    /** Drawn in place of [icon]: a brand's own logo. */
    leading: (@Composable () -> Unit)? = null,
) {
    val c = OpendeskTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.then(if (fullWidth) Modifier.fillMaxWidth() else Modifier).defaultMinSize(minHeight = 48.dp).pressScale(source, 0.98f).tapPressed(source, enabled = enabled, onClick = onClick).tagged(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.then(if (fullWidth) Modifier.fillMaxWidth() else Modifier).height(height).clip(RoundedCornerShape(OdRadius.Control)).background(c.surface)
                .border(BorderStroke(1.dp, c.line), RoundedCornerShape(OdRadius.Control)).padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) { ButtonLabel(text, if (enabled) color else color.copy(alpha = 0.4f), icon, false, weight = FontWeight.Medium, leading = leading) }
    }
}

/** The red button: a confirmed way out (delete, sign out everywhere). */
@Composable
fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, fullWidth: Boolean = true, height: Dp = 46.dp, tag: String? = null) {
    val c = OpendeskTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.then(if (fullWidth) Modifier.fillMaxWidth() else Modifier).defaultMinSize(minHeight = 48.dp).pressScale(source, 0.98f).tapPressed(source, enabled = enabled, onClick = onClick).tagged(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.then(if (fullWidth) Modifier.fillMaxWidth() else Modifier).height(height).clip(RoundedCornerShape(OdRadius.Control))
                .background(if (enabled) c.danger else c.danger.copy(alpha = 0.35f)).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) { ButtonLabel(text, c.inverseFg, null, false) }
    }
}

/** A small option button (30 tall, 13 Medium): tinted by [hue] when the value carries meaning, grey otherwise; [filled] draws it ink. */
@Composable
fun ChipButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, hue: Hue? = null, filled: Boolean = false, icon: ImageVector? = null, tag: String? = null) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(7.dp)
    val fill = when { filled -> c.inverse; hue != null -> hue.soft; else -> c.sunken }
    val edge = when { filled -> c.inverse; hue != null -> hue.line; else -> c.line }
    val ink = when { filled -> c.inverseFg; hue != null -> hue.text; else -> c.fg2 }
    val source = remember { MutableInteractionSource() }
    Box(modifier.defaultMinSize(minHeight = 48.dp).pressScale(source, 0.97f).tapPressed(source, onClick = onClick).tagged(tag), contentAlignment = Alignment.Center) {
        Box(Modifier.height(30.dp).clip(shape).background(fill).border(BorderStroke(1.dp, edge), shape).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            ButtonLabel(text, ink, icon, false, size = 13f, weight = FontWeight.Medium)
        }
    }
}

/** A 44 dp glass circle for a header or a floating bar. [badge] puts the blue dot of something unseen on its corner. */
@Composable
fun GlassCircleButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, badge: Boolean = false, tint: Color = OpendeskTheme.colors.fg, tag: String? = null) {
    val source = remember { MutableInteractionSource() }
    Box(modifier.defaultMinSize(48.dp, 48.dp).pressScale(source, 0.92f).tapPressed(source, onClick = onClick).semantics { contentDescription = description }.tagged(tag), contentAlignment = Alignment.Center) {
        Box(Modifier.size(44.dp).glass(CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        }
        if (badge) {
            Box(Modifier.align(Alignment.TopEnd).offset(x = (-1).dp, y = 1.dp).size(12.dp).clip(CircleShape).background(OpendeskTheme.colors.surface).padding(1.5.dp).clip(CircleShape).background(Hue.Blue.solid))
        }
    }
}

/** The header's one primary action (New ticket, Solve): a 44 dp ink circle. */
@Composable
fun HeaderPrimaryButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    val c = OpendeskTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(modifier.pressScale(source, 0.92f).tapPressed(source, onClick = onClick).semantics { contentDescription = description }.tagged(tag), contentAlignment = Alignment.Center) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(c.inverse), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.inverseFg, modifier = Modifier.size(21.dp))
        }
    }
}
