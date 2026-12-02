package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import de.swovo.opendesk.core.stores.settings.AiProviderStore
import de.swovo.opendesk.core.stores.settings.IntegrationsStore
import de.swovo.opendesk.core.stores.settings.ProviderInput
import de.swovo.opendesk.core.stores.settings.ProviderState
import de.swovo.opendesk.core.stores.settings.StarterState
import de.swovo.opendesk.core.stores.settings.SyncState
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

class ProviderActions(val test: suspend (ProviderInput) -> String?, val save: suspend (ProviderInput) -> String?, val remove: suspend () -> String?)

private val testReasons = mapOf(
    "invalid_key" to "The provider didn't accept that key.", "no_funds" to "The key works but the account has no funds.", "unreachable" to "The provider couldn't be reached.",
    "busy" to "The provider is busy. Try again soon.", "model_unavailable" to "That model isn't available on this key.",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiPage(
    features: SpecSingletonState,
    provider: ProviderState,
    canWrite: Boolean,
    onSave: suspend (Map<String, FieldValue>, generation: Int) -> String?,
    providerActions: ProviderActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    /** What the provider section belongs to (its store): another store, another workspace, starts the section empty. */
    providerKey: Any = Unit,
) {
    // Gated on the page's own read (`/v1/ai/config` top-level `enabled`): nothing is offered before it has answered, and a failed read is an error, never "AI is off".
    val off = features.available == false
    val writable = canWrite && features.available == true && features.error == null
    SettingsPageScaffold("AI", modifier, onBack) {
        if (features.error != null) ErrorText(features.error) else if (!features.loaded) Text("Loading", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        if (off) Text("AI is off on this server for this workspace. Nothing here can be changed until it is set up.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("ai-off"))
        else if (!canWrite) ReadOnlyNote("You can see how AI is set up. Changing it is for admins.")
        features.record?.let { record ->
            val open = OpenRecord("ai", features.generation, record)
            SpecForm(InboxSpecs.aiPage, open, writable, "Features", "ai-form", { e -> onSave(e, open.generation) }, null, extras = SpecFormExtras(choices = mapOf("reply_language" to listOf("customer" to "The customer's", "workspace" to "The workspace's"))))
        }
        // Keyed by the store: a typed key never outlives the workspace it was typed in.
        if (writable) androidx.compose.runtime.key(providerKey) { ProviderSection(provider, providerActions) }
    }
}

/** The workspace's own provider key. The typed key lives in this form only: it is cleared as soon as it was sent, whatever came back, and never saved. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderSection(provider: ProviderState, actions: ProviderActions) {
    var kind by remember { mutableStateOf("openrouter") }
    var key by remember { mutableStateOf("") }
    var baseUrl by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var fastModel by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    fun input() = ProviderInput(kind, key, if (kind == "openai") baseUrl else "", model, fastModel)
    fun run(block: suspend (ProviderInput) -> String?) {
        val typed = input()
        key = "" // dropped at once: what is sent is the copy in the call, never the field
        scope.launch { submit.run { notice = block(typed) } }
    }
    val current = provider.key
    SettingsSection("Your own provider key", footer = "The key is stored by the server and never shown again. Without one, the instance's provider is used.") {
        if (current != null) {
            SettingsRow("In use", subtitle = listOfNotNull(PlainText.clean((current["kind"] as? kotlinx.serialization.json.JsonPrimitive)?.content, 20), "ends ${PlainText.clean(current.text("last4"), 4)}", current.text("status").takeIf { it.isNotEmpty() }?.let { PlainText.clean(it, 20) }).joinToString(" · "), tag = "ai-key-current")
            TextLink("Remove the key", { removing = true }, tag = "ai-key-remove")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (k in AiProviderStore.KINDS) Chip(k, kind == k, { kind = k }, tag = "ai-key-kind-$k")
        }
        OdTextField("API key", key, { key = it.take(500) }, FieldKind.Password, tag = "ai-key-field")
        if (kind == "openai") OdTextField("Address of the endpoint (https)", baseUrl, { baseUrl = it.take(2000) }, FieldKind.Address, tag = "ai-key-url")
        OdTextField(if (kind == "openai") "Model" else "Model (optional)", model, { model = it.take(200) }, FieldKind.Address, tag = "ai-key-model")
        OdTextField("Fast model (optional)", fastModel, { fastModel = it.take(200) }, FieldKind.Address, tag = "ai-key-fast-model")
        (notice ?: submit.error)?.let { ErrorText(it) }
        provider.test?.let { t -> Text(if (t.ok) "The key works." else testReasons[t.reason] ?: "The key didn't work.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("ai-key-test-result")) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Test the key", { run(actions.test) }, enabled = key.isNotBlank() && !submit.busy, tag = "ai-key-test")
            PrimaryButton("Save the key", { run(actions.save) }, enabled = key.isNotBlank(), busy = submit.busy, tag = "ai-key-save")
        }
    }
    if (removing) Dialog(onDismissRequest = { removing = false }) {
        ConfirmPlanContent(
            ConfirmPlan("Remove your provider key?", listOf("The key saved for this workspace", "AI goes back to the instance's provider, and its costs"), "Remove"),
            { removing = false; scope.launch { notice = actions.remove() } }, { removing = false },
        )
    }
}

class IntegrationActions(val list: ListActions, val sync: suspend (String) -> String?, val delete: suspend (String) -> String?, val connectOnWeb: () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntegrationsPage(
    state: SpecListState,
    sync: SyncState,
    canWrite: Boolean,
    actions: IntegrationActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<JsonObject?>(null) }
    EscapeCloses(state.open != null) { actions.list.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    SettingsPageScaffold("Integrations", modifier, onBack) {
        (notice ?: sync.problem ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the connected products. Changing them is for admins.")
        if (canWrite) SecondaryButton("Connect a product on the web", actions.connectOnWeb, tag = "integration-connect-web")
        state.open?.let { open -> SpecForm(InboxSpecs.integrationPage, open, canWrite, "Edit integration", "integration-form", actions.list.save, actions.list.close) }
        if (state.loaded && state.items.isEmpty() && state.open == null) Text("Nothing is connected yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("integrations-empty"))
        for (i in state.items) {
            val id = i.text("id")
            val tools = (i["tools"] as? kotlinx.serialization.json.JsonArray)?.size ?: 0
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(i.text("name"), 60), tag = "integration-$id",
                    subtitle = listOfNotNull(PlainText.clean(i.text("host"), 40), PlainText.clean(i.text("status"), 20).takeIf { it.isNotEmpty() }, if (!i.flag("enabled")) "Off" else null, "$tools tools", i.text("last_error").takeIf { it.isNotEmpty() }?.let { PlainText.clean(it, 80) }).joinToString(" · "),
                )
                // The row that is syncing says so; a run for another row never shows here (lesson 39).
                if (sync.id == id) Text("Syncing", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("integration-syncing-$id"))
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Rename", { actions.list.open(id) }, tag = "integration-edit-$id")
                    TextLink(if (i.flag("enabled")) "Turn off" else "Turn on", { run { actions.list.change(id, mapOf("enabled" to FieldValue.Flag(!i.flag("enabled")))) } }, tag = "integration-toggle-$id")
                    TextLink("Sync now", { run { actions.sync(id) } }, tag = "integration-sync-$id")
                    TextLink("Sign in again on the web", actions.connectOnWeb, tag = "integration-web-$id")
                    TextLink("Disconnect", { deleting = i }, tag = "integration-delete-$id")
                }
            }
        }
    }
    deleting?.let { i ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Disconnect this product?", listOf("The connection “${PlainText.clean(i.text("name"), 40)}”", "Its tools, which Ollie can then no longer use"), "Disconnect"),
                { deleting = null; run { actions.delete(i.text("id")) } }, { deleting = null },
            )
        }
    }
}

class StarterActions(val publish: suspend (String) -> String?, val remove: suspend () -> String?)

/** The workspace's starter Space, at the end of General: what it is called now, and an admin's own Spaces to publish as it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StarterSpaceSection(state: StarterState, spaces: List<Pair<String, String>>, canWrite: Boolean, actions: StarterActions) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    SettingsSection("Starter space", footer = "New people begin with this Space in their sidebar.") {
        (notice ?: state.error)?.let { ErrorText(it) }
        SettingsRow("Starter space", trailing = state.name?.let { PlainText.clean(it, 40) } ?: if (state.loaded && state.error == null) "None" else "", tag = "starter-current")
        if (canWrite) {
            // Not offered while the starter is unknown (the read failed): replacing or choosing is for a page that knows what is there.
            if (!picking && !(state.error != null && state.name == null)) SecondaryButton(if (state.name == null) "Choose one of your Spaces" else "Replace it with one of your Spaces", { picking = true }, tag = "starter-choose")
            if (picking) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((id, name) in spaces) ActionChip(PlainText.clean(name, 30), { picking = false; scope.launch { notice = actions.publish(id) } }, tag = "starter-pick-$id")
                TextLink("Cancel", { picking = false }, tag = "starter-cancel")
            }
            if (picking && spaces.isEmpty()) Text("You have no Spaces yet. Make one in Spaces first.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("starter-no-spaces"))
            if (state.name != null) TextLink("Remove the starter space", { removing = true }, tag = "starter-remove")
        }
    }
    if (removing) Dialog(onDismissRequest = { removing = false }) {
        ConfirmPlanContent(
            ConfirmPlan("Remove the starter space?", listOf("The starter space “${PlainText.clean(state.name, 40)}”", "People who already have a copy keep theirs"), "Remove"),
            { removing = false; scope.launch { notice = actions.remove() } }, { removing = false },
        )
    }
}

/** A page that lives on the web (email design, import): what it is for and one button that opens the instance's own page in a Custom Tab. No editor of its own here. */
@Composable
fun WebEntryPage(title: String, what: String, host: String, onOpen: () -> Unit, canWrite: Boolean, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    SettingsPageScaffold(title, modifier, onBack) {
        Text(what, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("web-entry-what"))
        if (!canWrite) ReadOnlyNote()
        SecondaryButton("Open on the web", onOpen, tag = "web-entry-open")
        Text("Opens $host in a browser tab, where you are signed in on your own.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("web-entry-host"))
    }
}
