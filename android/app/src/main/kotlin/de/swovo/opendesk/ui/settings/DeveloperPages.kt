package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.model.AiClientConnection
import de.swovo.opendesk.core.model.ApiKey
import de.swovo.opendesk.core.model.ApiKeyRequest
import de.swovo.opendesk.core.model.ApiKeyScopes
import de.swovo.opendesk.core.model.AuditEntry
import de.swovo.opendesk.core.model.Webhook
import de.swovo.opendesk.core.model.WebhookDelivery
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.FlattenJson
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.stores.settings.WebhookInput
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The host a webhook address names, for the delete confirm: an address a URI parser rejects (`|`, `{`, a quote) still gives a host or its own text, never a crash. */
internal fun hookHost(url: String): String = url.toHttpUrlOrNull()?.host ?: url

private val EXPIRY = listOf<Pair<Int?, String>>(null to "Never", 30 to "30 days", 90 to "90 days", 365 to "1 year")

class ApiKeyActions(
    val create: suspend (name: String, scopes: Set<String>, days: Int?, record: Boolean) -> String?,
    val update: suspend (ApiKey, name: String, scopes: Set<String>, days: Int?, keepExpiry: Boolean, record: Boolean) -> String?,
    val revoke: suspend (ApiKey) -> String?,
    val openRequests: (ApiKey, errorsOnly: Boolean) -> Unit,
    val moreRequests: (ApiKey, errorsOnly: Boolean) -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiKeysPage(keys: List<ApiKey>, loaded: Boolean, error: String?, requests: List<ApiKeyRequest>, requestsNext: Boolean, requestsLoading: Boolean, canWrite: Boolean, actions: ApiKeyActions, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, requestsFor: String? = null) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    var logFor by remember { mutableStateOf<String?>(null) }
    EscapeCloses(logFor != null) { logFor = null }
    EscapeCloses(editing != null) { editing = null }
    var errorsOnly by remember { mutableStateOf(false) }
    var revoking by remember { mutableStateOf<ApiKey?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    SettingsPageScaffold("API keys", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("API keys are managed by admins.")
        if (canWrite && editing != "new") SecondaryButton("New API key", { editing = "new" }, tag = "key-new")
        if (editing == "new") KeyForm(null, { n, s, d, _, r -> actions.create(n, s, d, r) }, { editing = null })
        if (loaded && keys.isEmpty() && editing != "new") Text("No API keys yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("keys-empty"))
        for (k in keys) {
            if (editing == k.id && canWrite) KeyForm(k, { n, s, d, keep, r -> actions.update(k, n, s, d, keep, r) }, { editing = null })
            else SettingsSection(null) {
                SettingsRow(PlainText.clean(k.name, 80), subtitle = listOfNotNull(PlainText.clean(k.prefix, 20) + "…", "${k.scopes.size} permissions", k.expiresAt?.let { "Expires ${it.take(10)}" } ?: "Never expires", k.lastUsedAt?.let { "Used ${it.take(10)}" }).joinToString(" · "), tag = "key-${k.id}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (canWrite) TextLink("Edit", { editing = k.id }, tag = "key-edit-${k.id}")
                    if (k.recordRequests) TextLink(if (logFor == k.id) "Hide requests" else "Requests", { logFor = if (logFor == k.id) null else k.id; if (logFor != null) actions.openRequests(k, errorsOnly) }, tag = "key-requests-${k.id}")
                    if (canWrite) TextLink("Revoke", { revoking = k }, tag = "key-revoke-${k.id}")
                }
                if (logFor == k.id) {
                    Chip("Errors only", errorsOnly, { errorsOnly = !errorsOnly; actions.openRequests(k, errorsOnly) }, tag = "key-requests-errors")
                    // Rows of another key are never shown under this one (requestsFor is the key the rows were read for).
                    for (r in requests.takeIf { requestsFor == null || requestsFor == k.id }.orEmpty()) Text("${PlainText.clean(r.method, 8)} ${PlainText.clean(r.path, 120)} · ${r.status} · ${r.durationMs} ms · ${PlainText.clean(r.createdAt.take(19).replace('T', ' '), 20)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("key-request-${r.id}"))
                    if (requestsNext && !requestsLoading) TextLink("Load more", { actions.moreRequests(k, errorsOnly) }, tag = "key-requests-more")
                }
            }
        }
    }
    revoking?.let { k ->
        Dialog(onDismissRequest = { revoking = null }) {
            ConfirmPlanContent(ConfirmPlan("Revoke this API key?", listOf("The key “${PlainText.clean(k.name, 60)}” (${PlainText.clean(k.prefix, 20)}…)", "Anything using it stops working at once"), "Revoke key"), { revoking = null; scope.launch { notice = actions.revoke(k) } }, { revoking = null })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyForm(key: ApiKey?, onSave: suspend (String, Set<String>, Int?, Boolean, Boolean) -> String?, onClose: () -> Unit) {
    var name by remember(key) { mutableStateOf(key?.name.orEmpty()) }
    var scopes by remember(key) { mutableStateOf(key?.scopes?.toSet() ?: emptySet()) }
    var days by remember(key) { mutableStateOf<Int?>(null) }
    var touchedExpiry by remember(key) { mutableStateOf(key == null) }
    var record by remember(key) { mutableStateOf(key?.recordRequests ?: false) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    SettingsSection(if (key == null) "New API key" else "Edit API key", footer = "The secret is shown once, when the key is made.") {
        OdTextField("Name", name, { name = it.take(80) }, FieldKind.Name, tag = "key-name")
        Text("Permissions", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in ApiKeyScopes.ALL.filter { key == null || it != "collab:draft" || it in key.scopes }) Chip(s, s in scopes, { scopes = if (s in scopes) scopes - s else scopes + s }, tag = "key-scope-$s")
        }
        Text("Expires", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((d, label) in EXPIRY) Chip(label, touchedExpiry && days == d, { days = d; touchedExpiry = true }, tag = "key-expiry-${d ?: 0}")
        }
        ToggleRow("Record every request this key makes (kept 90 days)", record, { record = it }, tag = "key-record")
        submit.error?.let { ErrorText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton(if (key == null) "Create key" else "Save", { scope.launch { submit.run { onSave(name, scopes, days, !touchedExpiry, record)?.let { throw UiMessage(it) }; onClose() } } }, enabled = name.isNotBlank() && scopes.isNotEmpty(), busy = submit.busy, tag = "key-save")
            TextLink("Cancel", onClose, tag = "key-cancel")
        }
    }
}

class WebhookActions(
    val create: suspend (WebhookInput) -> String?,
    val update: suspend (Webhook, WebhookInput) -> String?,
    val delete: suspend (Webhook) -> String?,
    val verify: suspend (Webhook, String?) -> String?,
    val test: suspend (Webhook) -> String?,
    val openDeliveries: (Webhook) -> Unit,
    val problem: (WebhookInput) -> String?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebhooksPage(hooks: List<Webhook>, loaded: Boolean, error: String?, deliveries: List<WebhookDelivery>, canWrite: Boolean, actions: WebhookActions, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, deliveriesFor: String? = null, openRecord: String? = null, onRecordOpened: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) }
    var logFor by remember { mutableStateOf<String?>(null) }
    var verifying by remember { mutableStateOf<String?>(null) }
    EscapeCloses(logFor != null) { logFor = null }
    EscapeCloses(verifying != null) { verifying = null }
    EscapeCloses(editing != null) { editing = null }
    LaunchedEffect(openRecord, loaded, hooks) {
        val id = openRecord ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        if (canWrite && hooks.any { it.id == id }) editing = id
        onRecordOpened()
    }
    var code by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<Webhook?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    SettingsPageScaffold("Webhooks", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("Webhooks are managed by admins.")
        if (canWrite && editing != "new") SecondaryButton("New webhook", { editing = "new" }, tag = "hook-new")
        if (editing == "new") HookForm(null, actions.problem, { actions.create(it) }, { editing = null })
        if (loaded && hooks.isEmpty() && editing != "new") Text("No webhooks yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("hooks-empty"))
        for (h in hooks) {
            if (editing == h.id && canWrite) HookForm(h, actions.problem, { actions.update(h, it) }, { editing = null })
            else SettingsSection(null) {
                SettingsRow(PlainText.clean(h.url, 120), subtitle = listOfNotNull(h.description.takeIf { it.isNotBlank() }?.let { PlainText.clean(it, 60) }, if (h.events == listOf("*") || h.events.isEmpty()) "Every event" else "${h.events.size} events", if (!h.enabled) "Off" else null, if (!h.verified) "Waiting for verification: it receives nothing yet" else null).joinToString(" · "), tag = "hook-${h.id}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (canWrite) { TextLink("Edit", { editing = h.id }, tag = "hook-edit-${h.id}"); if (!h.verified) TextLink("Verify", { verifying = h.id; code = "" }, tag = "hook-verify-${h.id}"); TextLink("Send a test", { scope.launch { notice = actions.test(h) } }, tag = "hook-test-${h.id}") }
                    TextLink(if (logFor == h.id) "Hide deliveries" else "Deliveries", { logFor = if (logFor == h.id) null else h.id; if (logFor != null) actions.openDeliveries(h) }, tag = "hook-deliveries-${h.id}")
                    if (canWrite) TextLink("Delete", { deleting = h }, tag = "hook-delete-${h.id}")
                }
                if (verifying == h.id) {
                    OdTextField("Code (optional)", code, { code = it.take(80) }, FieldKind.RecoveryCode, tag = "hook-code")
                    PrimaryButton("Verify", { scope.launch { notice = actions.verify(h, code); if (notice == null) verifying = null } }, tag = "hook-verify-send")
                }
                if (logFor == h.id) for (d in deliveries.takeIf { deliveriesFor == null || deliveriesFor == h.id }.orEmpty()) Text("${PlainText.clean(d.eventType, 60)} · ${PlainText.clean(d.status, 12)} · ${d.attempts} tries" + (d.responseCode?.let { " · $it" } ?: "") + " · ${PlainText.clean(d.createdAt.take(19).replace('T', ' '), 20)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("delivery-${d.id}"))
            }
        }
    }
    deleting?.let { h ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(ConfirmPlan("Delete this webhook?", listOf("The webhook for ${PlainText.clean(hookHost(h.url), 60)}", "It stops receiving events at once"), "Delete webhook"), { deleting = null; scope.launch { notice = actions.delete(h) } }, { deleting = null })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HookForm(hook: Webhook?, problem: (WebhookInput) -> String?, onSave: suspend (WebhookInput) -> String?, onClose: () -> Unit) {
    var url by remember(hook) { mutableStateOf(hook?.url.orEmpty()) }
    var description by remember(hook) { mutableStateOf(hook?.description.orEmpty()) }
    var all by remember(hook) { mutableStateOf(hook == null || hook.events.isEmpty() || hook.events == listOf("*")) }
    var events by remember(hook) { mutableStateOf(hook?.events?.takeIf { it != listOf("*") }?.joinToString(", ").orEmpty()) }
    var enabled by remember(hook) { mutableStateOf(hook?.enabled ?: true) }
    var headers by remember(hook) { mutableStateOf(listOf<Pair<String, String>>()) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    val input = WebhookInput(url, description, all, events, enabled, headers.filter { it.first.isNotBlank() })
    val shown = if (url.isBlank()) null else problem(input)
    SettingsSection(if (hook == null) "New webhook" else "Edit webhook", footer = "Headers you add here are write-only: their values are never shown again. A new or changed address must answer a check before it gets events.") {
        OdTextField("Address (https)", url, { url = it.take(2048) }, FieldKind.Address, tag = "hook-url")
        OdTextField("Note (optional)", description, { description = it.take(200) }, FieldKind.Name, tag = "hook-description")
        ToggleRow("Every event", all, { all = it }, tag = "hook-all")
        if (!all) OdTextField("Events, separated by commas", events, { events = it.take(1000) }, FieldKind.Address, tag = "hook-events")
        ToggleRow("On", enabled, { enabled = it }, tag = "hook-enabled")
        if (hook != null && hook.headerNames.isNotEmpty()) {
            Text("Headers now: ${hook.headerNames.joinToString(", ") { PlainText.clean(it, 40) }}. Their values are never shown. To change the headers, type every one again with its value; leave them alone to keep them as they are.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("hook-headers-note"))
        }
        headers.forEachIndexed { i, (n, v) ->
            OdTextField("Header name", n, { headers = headers.toMutableList().also { l -> l[i] = it to v } }, FieldKind.Address, tag = "hook-header-name-$i")
            OdTextField("Header value", v, { headers = headers.toMutableList().also { l -> l[i] = n to it } }, FieldKind.Password, tag = "hook-header-value-$i")
        }
        if (headers.size < 10) TextLink("Add a header", { headers = headers + ("" to "") }, tag = "hook-header-add")
        (shown ?: submit.error)?.let { ErrorText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton(if (hook == null) "Create webhook" else "Save", { scope.launch { submit.run { onSave(input)?.let { throw UiMessage(it) }; onClose() } } }, enabled = url.isNotBlank() && shown == null, busy = submit.busy, tag = "hook-save")
            TextLink("Cancel", onClose, tag = "hook-cancel")
        }
    }
}

@Composable
fun AuditLogPage(rows: List<AuditEntry>, hasMore: Boolean, loading: Boolean, loaded: Boolean, error: String?, onFilter: (action: String, entity: String) -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    var action by remember { mutableStateOf("") }
    var entity by remember { mutableStateOf("") }
    SettingsPageScaffold("Audit log", modifier, onBack) {
        error?.let { ErrorText(it) }
        OdTextField("Action (for example login)", action, { action = it.take(60) }, FieldKind.Address, tag = "audit-action")
        OdTextField("Kind of thing (for example api_key)", entity, { entity = it.take(40) }, FieldKind.Address, tag = "audit-entity")
        SecondaryButton("Filter", { onFilter(action, entity) }, tag = "audit-filter")
        if (loaded && rows.isEmpty()) Text("Nothing logged for this filter.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("audit-empty"))
        for (r in rows) SettingsSection(null) {
            SettingsRow(PlainText.clean(r.action, 80), subtitle = listOfNotNull(PlainText.clean(r.actor.user?.displayName ?: r.actor.type, 60), PlainText.clean(r.entityType, 40).ifEmpty { null }, PlainText.clean(r.createdAt.take(19).replace('T', ' '), 20)).joinToString(" · "), tag = "audit-${r.id}")
            for ((i, line) in FlattenJson.lines(r.data).withIndex()) Text(line, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("audit-${r.id}-line-$i"))
        }
        if (hasMore && !loading) TextLink("Load more", onMore, tag = "audit-more")
    }
}

@Composable
fun AiClientsPage(connections: List<AiClientConnection>, serverUrl: String, loaded: Boolean, error: String?, onDisconnect: suspend (String) -> String?, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<AiClientConnection?>(null) }
    SettingsPageScaffold("AI clients", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        if (serverUrl.isNotBlank()) SettingsSection("Connect an AI client", footer = "Add this address to an MCP-capable client. It asks you to sign in and approve.") { SettingsRow(PlainText.clean(serverUrl, 200), tag = "ai-clients-url") }
        SettingsSection("Connected") {
            if (loaded && connections.isEmpty()) Text("No AI client is connected.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("ai-clients-empty"))
            for (c in connections) {
                SettingsRow(PlainText.clean(c.clientName.ifEmpty { c.name }, 60), subtitle = listOfNotNull(c.userName.takeIf { it.isNotBlank() }?.let { PlainText.clean(it, 60) }, c.lastUsedAt?.let { "Used ${it.take(10)}" }).joinToString(" · "), tag = "ai-client-${c.id}")
                TextLink("Disconnect", { removing = c }, tag = "ai-client-disconnect-${c.id}")
            }
        }
    }
    removing?.let { c ->
        Dialog(onDismissRequest = { removing = null }) {
            ConfirmPlanContent(ConfirmPlan("Disconnect this AI client?", listOf("${PlainText.clean(c.clientName.ifEmpty { c.name }, 60)}'s access to this workspace"), "Disconnect"), { removing = null; scope.launch { notice = onDisconnect(c.id) } }, { removing = null })
        }
    }
}
