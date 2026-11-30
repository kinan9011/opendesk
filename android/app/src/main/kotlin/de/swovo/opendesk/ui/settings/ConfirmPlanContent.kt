package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** The in-app confirm for a destructive or owner-level action: what goes, an optional typed phrase, Cancel and a danger button. Never a system alert. */
@Composable
fun ConfirmPlanContent(plan: ConfirmPlan, onConfirm: (typed: String) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier, error: String? = null, busy: Boolean = false) {
    val colors = OpendeskTheme.colors
    var typed by remember { mutableStateOf("") }
    val ready = plan.typedOk(typed) && !busy
    Surface(shape = RoundedCornerShape(Radius.Panel), color = colors.raised, modifier = modifier.testTag("confirm-plan")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(plan.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("confirm-plan-title"))
            if (plan.willRemove.isNotEmpty()) {
                Text("This will remove:", style = MaterialTheme.typography.bodyMedium, color = colors.fg3)
                plan.willRemove.forEachIndexed { i, line -> Text("• $line", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("confirm-plan-line-$i")) }
            }
            if (plan.typed != null) OdTextField(plan.typedLabel, typed, { typed = it }, FieldKind.Address, tag = "confirm-plan-typed")
            if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = colors.dangerFg, modifier = Modifier.testTag("confirm-plan-error"))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End)) {
                SecondaryButton("Cancel", onCancel, Modifier.weight(1f), tag = "confirm-plan-cancel")
                Text(
                    plan.confirmLabel,
                    color = colors.inverseFg,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(Radius.Control)).background(if (ready) colors.danger else colors.fg4)
                        .clickable(enabled = ready, role = Role.Button) { onConfirm(typed) }.padding(horizontal = 16.dp, vertical = 14.dp).testTag("confirm-plan-ok"),
                )
            }
        }
    }
}
