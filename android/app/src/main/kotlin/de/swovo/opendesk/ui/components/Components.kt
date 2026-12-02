package de.swovo.opendesk.ui.components

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** Soft, tinted meaning: status, priority, severity, SLA, labels (never saturated blocks). */
enum class Tone { Neutral, Info, Ok, Warn, Danger, Violet }

@Composable
fun toneColor(tone: Tone): Color {
    val c = OpendeskTheme.colors
    return when (tone) {
        Tone.Neutral -> c.fg3; Tone.Info -> c.info; Tone.Ok -> c.okText; Tone.Warn -> c.warnText; Tone.Danger -> c.dangerFg; Tone.Violet -> c.violet
    }
}

/** A tinted pill: the tone's colour for the text, the same colour at 6% behind it (`ContrastTest` computes 4.5:1 for every tone on every ground a pill sits on). */
@Composable
fun Pill(text: String, tone: Tone = Tone.Neutral, modifier: Modifier = Modifier) {
    val color = toneColor(tone)
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(Radius.Small)).background(color.copy(alpha = 0.06f)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** The shared empty page: a title and a sentence (and the next step), never a lone icon. */
@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(24.dp).testTag("empty-state"), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, textAlign = TextAlign.Center)
        if (action != null) Box(Modifier.padding(top = 8.dp)) { action() }
    }
}

/** The app's own tick box: never a native checkbox. */
@Composable
fun SelectBox(checked: Boolean, onChange: (Boolean) -> Unit, label: String, modifier: Modifier = Modifier, tag: String? = null) {
    val c = OpendeskTheme.colors
    Box(
        modifier
            .size(22.dp)
            .clip(RoundedCornerShape(Radius.Small))
            .background(if (checked) c.inverse else c.surface)
            .border(BorderStroke(1.dp, if (checked) c.inverse else c.lineStrong), RoundedCornerShape(Radius.Small))
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .let { if (tag != null) it.testTag(tag) else it }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { if (checked) Text("✓", color = c.inverseFg, style = MaterialTheme.typography.labelSmall) }
}

/** A selectable chip for filters and pickers; tinted when chosen, and its state is spoken (selected or not), never colour alone. */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) = ChipBody(text, selected, true, onClick, modifier, tag)

@Composable
private fun ChipBody(text: String, selected: Boolean, speaksState: Boolean, onClick: () -> Unit, modifier: Modifier, tag: String?) {
    val c = OpendeskTheme.colors
    // The box is the control: its footprint and touch target are 48 dp (`tap`), and it carries the role, the state and the tag. The pill inside is drawn at its own, smaller size.
    Box(
        modifier
            .tap(role = Role.Button, onClick = onClick)
            .let { if (speaksState) it.semantics { this.selected = selected } else it }
            .let { if (tag != null) it.testTag(tag) else it },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) c.inverseFg else c.fg2,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(Radius.Control))
                .background(if (selected) c.inverse else c.sunken)
                .border(BorderStroke(1.dp, if (selected) c.inverse else c.line), RoundedCornerShape(Radius.Control))
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("chip-pill"),
        )
    }
}

/** A chip that only does something (Solve, Merge, Attach): a button, never "selected" or "not selected"; emphasised draws it in the inverse look (Done, Reply). */
@Composable
fun ActionChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null, emphasised: Boolean = false) = ChipBody(text, emphasised, false, onClick, modifier, tag)

/** What a confirmation says and does. The app confirms in its own dialog, never a native alert. */
@Composable
fun ConfirmContent(title: String, body: String, confirm: String, onConfirm: () -> Unit, onCancel: () -> Unit, destructive: Boolean = false, cancel: String = "Cancel") {
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("confirm")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
                SecondaryButton(cancel, onCancel, Modifier.weight(1f), tag = "confirm-cancel")
                if (destructive) {
                    Text(
                        confirm,
                        color = OpendeskTheme.colors.inverseFg,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(Radius.Control)).background(OpendeskTheme.colors.danger).tap(role = Role.Button, onClick = onConfirm).padding(horizontal = 16.dp, vertical = 14.dp).testTag("confirm-ok"),
                    )
                } else {
                    PrimaryButton(confirm, onConfirm, Modifier.weight(1f), tag = "confirm-ok")
                }
            }
        }
    }
}

/** The confirmation in a window: closes on a tap outside and on Back or Escape. */
@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = false) {
    Dialog(onDismissRequest = onDismiss) { ConfirmContent(title, body, confirm, onConfirm, onDismiss, destructive) }
}
