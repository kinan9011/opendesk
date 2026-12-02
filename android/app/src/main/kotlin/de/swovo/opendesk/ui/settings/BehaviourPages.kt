package de.swovo.opendesk.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.stores.settings.agent.ModelsState
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * How the agent answers chat visitors. Four different things can be true and each has its own line: the read failed (an error row with a retry, never "AI is off"), the server has no AI provider,
 * the workspace has turned AI off (the settings stay readable and writable), and the person may not change it (a note, and no controls). All of them come from this page's own read of `/v1/ai/config`.
 */
@Composable
fun BehaviourPage(
    features: SpecSingletonState,
    models: ModelsState,
    page: SpecPage,
    canWrite: Boolean,
    onSave: suspend (Map<String, FieldValue>, generation: Int) -> String?,
    onReload: () -> Unit,
    onOpenMailboxes: (() -> Unit)?,
    onOpenAi: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val muted = OpendeskTheme.colors.fg3
    val unavailable = features.available == false
    val writable = canWrite && features.available == true && features.error == null
    SettingsPageScaffold("Behaviour", modifier, onBack) {
        Text("How the AI agent answers chat visitors: which model it uses and where it stops. Who it answers as is set under Bots.", style = MaterialTheme.typography.bodyMedium, color = muted)
        if (features.error != null) {
            Text(features.error, style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.dangerFg, modifier = Modifier.testTag("behaviour-error"))
            TextLink("Try again", onReload, tag = "behaviour-retry")
        } else if (!features.loaded) {
            Text("Loading", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.testTag("behaviour-loading"))
        }
        if (unavailable) Text("AI isn't set up on this server. Nothing here can be changed until it is.", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.testTag("behaviour-unavailable"))
        else if (!canWrite) ReadOnlyNote("You can see how the agent answers. Changing it is for admins.")
        val record = features.record
        if (record != null && (record["enabled"] as? JsonPrimitive)?.booleanOrNull == false && !unavailable) {
            Text("AI is turned off for this workspace, so the agent answers no one. Turn it on in the AI settings.", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.testTag("behaviour-workspace-off"))
            if (onOpenAi != null) TextLink("Open AI settings", onOpenAi, tag = "behaviour-open-ai")
        }
        if (record != null) {
            if (models.error != null && !unavailable) Text("The list of models couldn't be loaded, so the model can't be changed right now.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("behaviour-models-error"))
            val choices = listOf("" to "Default model") + models.items.map { (id, name) -> id to PlainText.clean(name.ifEmpty { id }, 60) }
            val open = OpenRecord("behaviour", features.generation, record)
            SpecForm(page, open, writable, "Chat agent", "bhv-form", { e -> onSave(e, open.generation) }, null, extras = SpecFormExtras(choices = mapOf("widget_model" to choices)))
        }
        if (onOpenMailboxes != null && record != null) SettingsRow("Email answers", subtitle = "Set in each mailbox: the agent answers email where a mailbox has it on.", tag = "behaviour-mailboxes", onClick = onOpenMailboxes)
    }
}
