package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.channels.PhoneProviders
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

class PhoneActions(
    val list: ListActions,
    val connect: suspend (providerKey: String, name: String, values: MutableMap<String, String>) -> String?,
    val replace: suspend (id: String, values: MutableMap<String, String>) -> String?,
    val test: suspend (String) -> String?,
    val showUrl: suspend (String) -> String?,
    val rotateUrl: suspend (String) -> String?,
)

private sealed interface PhoneAsk {
    data class Disconnect(val connection: JsonObject) : PhoneAsk
    data class Rotate(val connection: JsonObject) : PhoneAsk
}

private fun healthWords(status: String) = when (status) { "healthy" -> "Working"; "action_required" -> "Needs attention"; "error" -> "Not working"; else -> "Not checked yet" }

/** What the server's health code means, in the app's own words (the server's sentence is not shown). */
private fun healthLine(code: String) = when (code) {
    "receiving" -> "Calls are reaching opendesk."
    "webhook_missing" -> "The provider is not sending calls yet. Test the connection, or add the webhook address at the provider."
    "credentials_refused" -> "The provider refused the credentials. Replace them."
    "provider_unreachable" -> "The provider couldn't be reached. Try again soon."
    else -> ""
}

/**
 * The phone providers connected to the workspace. The credentials a provider asks for come from the server and are typed into write-only boxes (kept only in this screen, blanked as they are
 * sent, dropped with the store); a connection's webhook address is not on any row: "Show the webhook address" opens it on the secure overlay. [formKey] is the store.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhonePage(
    state: SpecListState,
    providers: PhoneProviders,
    canWrite: Boolean,
    actions: PhoneActions,
    formKey: Any,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var asking by remember(formKey) { mutableStateOf<PhoneAsk?>(null) }
    var connecting by remember(formKey) { mutableStateOf(false) }
    var replacing by remember(formKey) { mutableStateOf<String?>(null) }
    EscapeCloses(state.open != null) { actions.list.close() }
    EscapeCloses(connecting) { connecting = false }
    EscapeCloses(replacing != null) { replacing = null }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val byKey = providers.items.associateBy { it.key }
    SettingsPageScaffold("Phone", modifier, onBack) {
        (notice ?: state.error ?: providers.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the connected phone systems. Changing them is for admins.")
        if (canWrite && !connecting) SecondaryButton("Connect a phone system", { connecting = true }, tag = "phone-connect")
        if (connecting) key(formKey) { ConnectForm(providers, { k, n, v -> actions.connect(k, n, v).also { if (it == null) connecting = false } }, { connecting = false }) }
        state.open?.let { open -> key(formKey) { SpecForm(ChannelSpecs.phonePage, open, canWrite, "Edit connection", "phone-form", actions.list.save, actions.list.close) } }
        replacing?.let { id ->
            val specs = byKey[state.items.firstOrNull { it.text("id") == id }?.text("provider")]?.fields.orEmpty()
            // Keyed by the store AND the connection: what was typed for one connection is never in the form of another.
            key(formKey, id) {
                val values = remember { mutableStateMapOf<String, String>() }
                val submit = rememberSubmit()
                val manual = byKey[state.items.firstOrNull { it.text("id") == id }?.text("provider")]?.manualWebhook == true
                SettingsSection(
                    "Replace the credentials",
                    footer = if (manual) "Enter every field again. For this provider the webhook address changes: you will be shown the new one to add at the provider, and the old one stops working at once."
                    else "Enter every field again. If the provider refuses them, the old ones are kept.",
                ) {
                    CredentialFields(specs, values, "phone-replace")
                    submit.error?.let { ErrorText(it) }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PrimaryButton("Replace", { scope.launch { submit.run { actions.replace(id, values)?.let { throw UiMessage(it) }; replacing = null } } }, busy = submit.busy, tag = "phone-replace-save")
                        TextLink("Cancel", { replacing = null }, tag = "phone-replace-cancel")
                    }
                }
            }
        }
        if (state.loaded && state.items.isEmpty() && !connecting && state.error == null) Text("No phone system is connected yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("phone-empty"))
        for (c in state.items) {
            val id = c.text("id")
            val provider = byKey[c.text("provider")]
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(c.text("name"), 60), tag = "phone-$id",
                    subtitle = listOfNotNull(provider?.name ?: PlainText.clean(c.text("provider"), 30), PlainText.clean(c.text("account_name"), 40).takeIf { it.isNotEmpty() }, healthWords(c.text("health_status")), healthLine(c.text("health_code")).takeIf { it.isNotEmpty() }).joinToString(" · "),
                )
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.list.open(id) }, tag = "phone-edit-$id")
                    TextLink("Replace credentials", { replacing = id }, tag = "phone-replace-$id")
                    TextLink("Test and repair", { run { actions.test(id) } }, tag = "phone-test-$id")
                    TextLink("Show the webhook address", { run { actions.showUrl(id) } }, tag = "phone-url-$id")
                    if (provider?.manualWebhook == true) TextLink("Replace the webhook address", { asking = PhoneAsk.Rotate(c) }, tag = "phone-rotate-$id")
                    TextLink("Disconnect", { asking = PhoneAsk.Disconnect(c) }, tag = "phone-disconnect-$id")
                }
            }
        }
    }
    asking?.let { ask ->
        Dialog(onDismissRequest = { asking = null }) {
            when (ask) {
                is PhoneAsk.Disconnect -> ConfirmPlanContent(
                    ConfirmPlan("Disconnect this phone system?", listOf("The connection “${PlainText.clean(ask.connection.text("name"), 40)}” and its saved credentials", "Calls already on tickets stay"), "Disconnect"),
                    { asking = null; run { actions.list.delete(ask.connection.text("id")) } }, { asking = null },
                )
                is PhoneAsk.Rotate -> ConfirmPlanContent(
                    ConfirmPlan("Replace the webhook address?", listOf("The address you added at the provider stops working at once", "You will add the new one at the provider"), "Replace"),
                    { asking = null; run { actions.rotateUrl(ask.connection.text("id")) } }, { asking = null },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectForm(providers: PhoneProviders, onConnect: suspend (String, String, MutableMap<String, String>) -> String?, onCancel: () -> Unit) {
    val scope = rememberCoroutineScope()
    val submit = rememberSubmit()
    var providerKey by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    val values = remember { mutableStateMapOf<String, String>() }
    val provider = providers.items.firstOrNull { it.key == providerKey }
    SettingsSection("Connect a phone system") {
        Text("Provider", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in providers.items) Chip(PlainText.clean(p.name, 30), p.key == providerKey, { providerKey = p.key; values.clear() }, tag = "phone-provider-${p.key}")
        }
        if (provider != null) {
            OdTextField("Name (optional)", name, { name = it.take(80) }, FieldKind.Name, tag = "phone-name")
            CredentialFields(provider.fields, values, "phone-credential")
        }
        submit.error?.let { ErrorText(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PrimaryButton("Connect", { provider?.let { p -> scope.launch { submit.run { onConnect(p.key, name, values)?.let { throw UiMessage(it) } } } } }, enabled = provider != null, busy = submit.busy, tag = "phone-connect-save")
            TextLink("Cancel", onCancel, tag = "phone-connect-cancel")
        }
    }
}
