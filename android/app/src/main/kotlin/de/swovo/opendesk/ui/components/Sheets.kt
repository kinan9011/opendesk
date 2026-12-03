package de.swovo.opendesk.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * A bottom sheet in the iPhone's look: 22 rounded at the top, on the chrome grey. Pickers, forms and confirmations open as one
 * instead of a centred window. [full] opens it to full height (a composer, an editor); otherwise it takes the height of its content.
 * Closes on a tap outside, a swipe down, and Back or Escape.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OdSheet(onDismiss: () -> Unit, modifier: Modifier = Modifier, full: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = OpendeskTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = full || true),
        shape = RoundedCornerShape(topStart = OdRadius.Sheet, topEnd = OdRadius.Sheet),
        containerColor = c.chrome,
        contentColor = c.fg,
        modifier = modifier.testTag("sheet"),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), content = content)
    }
}

/** What a confirmation says and does, laid out for a sheet: a title, a sentence, then Cancel beside the action (red when it destroys something). */
@Composable
fun ConfirmContent(title: String, body: String, confirm: String, onConfirm: () -> Unit, onCancel: () -> Unit, destructive: Boolean = false, cancel: String = "Cancel") {
    Column(Modifier.fillMaxWidth().padding(24.dp).testTag("confirm"), Arrangement.spacedBy(14.dp)) {
        Text(title, style = OdType.text(19f, FontWeight.SemiBold, -0.015f), color = OpendeskTheme.colors.fg, modifier = Modifier.semantics { heading() })
        Text(body, style = OdType.callout, color = OpendeskTheme.colors.fg3)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
            OutlineButton(cancel, onCancel, Modifier.weight(1f), tag = "confirm-cancel")
            if (destructive) DangerButton(confirm, onConfirm, Modifier.weight(1f), tag = "confirm-ok")
            else InkButton(confirm, onConfirm, Modifier.weight(1f), tag = "confirm-ok")
        }
    }
}

/** The confirmation in a sheet: closes on a tap outside and on Back or Escape. The app confirms in its own sheet, never a native alert. */
@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = false) {
    OdSheet(onDismiss) { ConfirmContent(title, body, confirm, onConfirm, onDismiss, destructive) }
}
