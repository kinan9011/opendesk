package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** The rules in the order they are tried; a rule's conditions are plain lines, and a new rule and its conditions are on the web. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoutingRulesPage(
    state: SpecListState,
    teams: List<Pair<String, String>>,
    canWrite: Boolean,
    actions: ListActions,
    onWeb: () -> Unit,
    formKey: Any,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<JsonObject?>(null) }
    EscapeCloses(state.open != null) { actions.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val teamNames = teams.toMap()
    SettingsPageScaffold("Routing", modifier, onBack) {
        (notice ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the rules. Changing them is for admins.")
        if (canWrite) SecondaryButton("New rule or conditions on the web", onWeb, tag = "routing-web")
        state.open?.let { open ->
            key(formKey) { SpecForm(ChannelSpecs.rulePage, open, canWrite, "Edit rule", "rule-form", actions.save, actions.close, extras = SpecFormExtras(choices = mapOf("team_id" to teams))) }
        }
        if (state.loaded && state.items.isEmpty() && state.open == null && state.error == null) Text("No routing rules yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("rules-empty"))
        for ((index, r) in state.items.withIndex()) {
            val id = r.text("id")
            val on = r.flag("enabled")
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(r.text("name"), 80), tag = "rule-$id",
                    subtitle = listOfNotNull(if (on) "On" else "Off", "Match ${if (r.text("match") == "any") "any" else "all"}", teamNames[r.text("team_id")]?.let { "Goes to ${PlainText.clean(it, 40)}" }, "${r.number("run_count") ?: 0} runs").joinToString(" · "),
                )
                for ((i, line) in conditionLines(r).withIndex()) Text(line, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("rule-$id-condition-$i"))
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.open(id) }, tag = "rule-edit-$id")
                    TextLink(if (on) "Turn off" else "Turn on", { run { actions.change(id, mapOf("enabled" to FieldValue.Flag(!on))) } }, tag = "rule-toggle-$id")
                    // A move that cannot happen is not drawn.
                    if (index > 0) TextLink("Move up", { run { actions.move(id, -1) } }, tag = "rule-up-$id")
                    if (index < state.items.lastIndex) TextLink("Move down", { run { actions.move(id, 1) } }, tag = "rule-down-$id")
                    TextLink("Delete", { deleting = r }, tag = "rule-delete-$id")
                }
            }
        }
    }
    deleting?.let { r ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this rule?", listOf("The rule “${PlainText.clean(r.text("name"), 40)}”", "New tickets stop being routed by it"), "Delete"),
                { deleting = null; run { actions.delete(r.text("id")) } }, { deleting = null },
            )
        }
    }
}

/** A rule's conditions as plain lines, at most the server's 20, each bounded: `Subject contains “refund”`, or the question of an AI condition. Nothing here is a link or markup. */
internal fun conditionLines(rule: JsonObject): List<String> =
    (rule["conditions"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(20).map { c ->
        val field = c.text("field")
        if (field == "ai_decide") "AI decides: ${PlainText.clean(c.text("question"), 120)}"
        else "${words(field)} ${words(c.text("op")).lowercase()} “${PlainText.clean(c.text("value"), 80)}”".trim()
    }

private fun words(s: String) = PlainText.clean(s.removePrefix("contact.field.").replace('_', ' '), 40).replaceFirstChar { it.uppercase() }

