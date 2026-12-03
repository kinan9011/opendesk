package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.components.DangerButton
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * The in-app confirm for a destructive or owner-level action, laid out for a sheet (the iPhone's `AccountConfirmSheet`): a title, what goes,
 * an optional typed phrase, Cancel beside a red button. Never a system alert. Put it in an [OdSheet] (or use [ConfirmPlanSheet]).
 */
@Composable
fun ConfirmPlanContent(plan: ConfirmPlan, onConfirm: (typed: String) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier, error: String? = null, busy: Boolean = false) {
    val colors = OpendeskTheme.colors
    var typed by remember { mutableStateOf("") }
    val ready = plan.typedOk(typed) && !busy
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp).testTag("confirm-plan"), Arrangement.spacedBy(14.dp)) {
        Text(plan.title, style = OdType.text(19f, FontWeight.SemiBold, -0.015f), color = colors.fg, modifier = Modifier.semantics { heading() }.testTag("confirm-plan-title"))
        if (plan.willRemove.isNotEmpty()) {
            Text("This will remove:", style = OdType.callout, color = colors.fg3)
            plan.willRemove.forEachIndexed { i, line -> Text("• $line", style = OdType.callout, color = colors.fg2, modifier = Modifier.testTag("confirm-plan-line-$i")) }
        }
        if (plan.typed != null) OdTextField(plan.typedLabel, typed, { typed = it }, FieldKind.Address, tag = "confirm-plan-typed")
        if (error != null) Text(error, style = OdType.footnote, color = colors.dangerFg, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }.testTag("confirm-plan-error"))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
            OutlineButton("Cancel", onCancel, Modifier.weight(1f), tag = "confirm-plan-cancel")
            DangerButton(plan.confirmLabel, { onConfirm(typed) }, Modifier.weight(1f), enabled = ready, tag = "confirm-plan-ok")
        }
    }
}

/** [ConfirmPlanContent] in its own sheet: closes on a tap outside, a swipe down and Back. */
@Composable
fun ConfirmPlanSheet(plan: ConfirmPlan, onConfirm: (typed: String) -> Unit, onCancel: () -> Unit, error: String? = null, busy: Boolean = false) {
    OdSheet(onCancel) { ConfirmPlanContent(plan, onConfirm, onCancel, error = error, busy = busy) }
}
