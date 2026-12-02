package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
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
import de.swovo.opendesk.core.stores.settings.channels.DestinationsState
import de.swovo.opendesk.core.stores.settings.channels.SupportProviders
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

class SupportChannelActions(
    val rename: suspend (id: String, name: String, values: MutableMap<String, String>) -> String?,
    val test: suspend (String) -> String?,
    val delete: suspend (String) -> String?,
    val copy: (String) -> Unit,
    /** The instance's own web page: connecting a provider authorises there. */
    val onWeb: () -> Unit,
)

/**
 * Slack, Discord, Telegram and the like, where agents work tickets. Connecting is on the web (a row says so); here a connection is tested, renamed, or disconnected. A rename asks for the credentials
 * again (the server checks the whole set with the provider), in write-only boxes that live only in this screen and are dropped with the store ([formKey]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SupportChannelsPage(
    state: SpecListState,
    providers: SupportProviders,
    canWrite: Boolean,
    actions: SupportChannelActions,
    formKey: Any,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    destinations: DestinationsState = DestinationsState(),
    destinationActions: DestinationActions? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<JsonObject?>(null) }
    var renaming by remember(formKey) { mutableStateOf<String?>(null) }
    EscapeCloses(renaming != null) { renaming = null }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val byKey = providers.items.associateBy { it.key }
    SettingsPageScaffold("Support channels", modifier, onBack) {
        (notice ?: state.error ?: providers.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the connected channels. Changing them is for admins.")
        if (canWrite) SettingsRow("Connect a channel", subtitle = "Slack, Discord and Telegram are connected on the web.", tag = "support-web", onClick = actions.onWeb)
        renaming?.let { id ->
            val record = state.items.firstOrNull { it.text("id") == id }
            val provider = record?.let { byKey[it.text("provider")] }
            // Keyed by the store AND the connection: its name and what was typed are never carried to another one.
            if (record != null && provider != null) key(formKey, id) {
                var name by remember { mutableStateOf(PlainText.clean(record.text("name"), 80)) }
                val values = remember { mutableStateMapOf<String, String>() }
                val submit = rememberSubmit()
                SettingsSection("Rename or replace credentials", footer = "The server checks the credentials with the provider whenever a connection changes, so enter them again. They are not shown or kept.") {
                    OdTextField("Name", name, { name = it.take(80) }, FieldKind.Name, tag = "support-rename-name")
                    CredentialFields(provider.fields, values, "support-rename", skip = { it.generated || it.discovered })
                    submit.error?.let { ErrorText(it) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PrimaryButton("Save", { scope.launch { submit.run { actions.rename(id, name, values)?.let { throw UiMessage(it) }; renaming = null } } }, busy = submit.busy, tag = "support-rename-save")
                        TextLink("Cancel", { renaming = null }, tag = "support-rename-cancel")
                    }
                }
            }
        }
        if (state.loaded && state.items.isEmpty() && state.error == null) Text("No channel is connected yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("support-empty"))
        for (c in state.items) {
            val id = c.text("id")
            val provider = byKey[c.text("provider")]
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(c.text("name"), 60), tag = "support-$id",
                    subtitle = listOfNotNull(provider?.name ?: PlainText.clean(c.text("provider"), 30), PlainText.clean(c.text("external_account_name"), 40).takeIf { it.isNotEmpty() }, PlainText.clean(c.text("external_account_handle"), 40).takeIf { it.isNotEmpty() },
                        PlainText.clean(c.text("health_status"), 20).takeIf { it.isNotEmpty() && it != "healthy" }?.replace('_', ' '), PlainText.clean(c.text("health_detail"), 120).takeIf { it.isNotEmpty() }).joinToString(" · "),
                )
                // A provider that is not set up by opendesk needs this address pasted at the provider by an admin: plain text, copied on request.
                if (canWrite && provider != null && !provider.configures && c.text("webhook_url").isNotEmpty()) {
                    SettingsSection("Webhook address", footer = "Paste it at the provider.") {
                        SelectionContainer { Text(PlainText.clean(c.text("webhook_url"), 300), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("support-url-$id")) }
                        TextLink("Copy the address", { actions.copy(c.text("webhook_url")) }, tag = "support-url-copy-$id")
                    }
                }
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Rename or replace credentials", { renaming = id }, tag = "support-rename-$id")
                    TextLink("Test and repair", { run { actions.test(id) } }, tag = "support-test-$id")
                    TextLink("Disconnect", { deleting = c }, tag = "support-delete-$id")
                }
                if (destinationActions != null) DestinationsSection(id, destinations, canWrite, destinationActions, formKey)
            }
        }
    }
    deleting?.let { c ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Disconnect this channel?", listOf("The connection “${PlainText.clean(c.text("name"), 40)}” and its saved credentials", "Tickets stop being mirrored to it"), "Disconnect"),
                { deleting = null; run { actions.delete(c.text("id")) } }, { deleting = null },
            )
        }
    }
}
