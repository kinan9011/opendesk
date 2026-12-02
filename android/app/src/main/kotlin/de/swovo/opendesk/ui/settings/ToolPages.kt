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
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.AgentSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** The calls of the tools page: the engine's list calls, the store's own create (it connects out and goes through the sign-in check), a sync and one tool's settings. */
class ToolActions(
    val list: ListActions,
    val create: suspend (Map<String, FieldValue>) -> String?,
    val sync: suspend (String) -> String?,
    val setTool: suspend (server: String, tool: String, enabled: Boolean?, policy: String?, verifiedOnly: Boolean?) -> String?,
    val onWeb: () -> Unit,
)

private const val MAX_TOOLS_SHOWN = 100

private fun JsonObject.on(key: String) = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true

/** The tools of a server as the server listed them, at most [MAX_TOOLS_SHOWN]. */
internal fun toolsOf(server: JsonObject): List<JsonObject> = (server["tools"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(MAX_TOOLS_SHOWN)

/**
 * The agent's company tools: servers it may call, and which of their tools it may use and how. A server's address is shown as plain text, never opened by the app; its secrets are typed into
 * write-only boxes (a saved one is never shown), and signing in to a server that needs it is the instance's own web page. Admins only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsPage(state: SpecListState, canWrite: Boolean, actions: ToolActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<JsonObject?>(null) }
    var expanded by remember(formKey) { mutableStateOf<String?>(null) }
    EscapeCloses(state.open != null) { actions.list.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block()?.takeIf { it != SettingsText.BUSY } } }
    SettingsPageScaffold("Tools", modifier, onBack) {
        Text("Company tools the agent may use, from your own tool servers. Each tool can be switched on, and set to ask a person first or run on its own.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        (notice ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the tools. Changing them is for admins.")
        if (canWrite) {
            SecondaryButton("Add a tool server", { actions.list.open(null) }, tag = "tools-new")
            SecondaryButton("Sign in to a server on the web", actions.onWeb, tag = "tools-web")
        }
        state.open?.let { open ->
            key(formKey) {
                SpecForm(
                    AgentSpecs.toolPage, open, canWrite, if (open.id == null) "Add a tool server" else "Edit tool server", "tool-form", if (open.id == null) actions.create else actions.list.save, actions.list.close,
                    extras = SpecFormExtras(choices = mapOf("auth.kind" to listOf("none" to "No sign-in", "bearer" to "Bearer token", "header" to "Custom header"))),
                )
                if (open.id != null && ((open.seed["auth"] as? JsonObject)?.on("has_secret") == true)) {
                    Text("A secret is saved. It is never shown: type a new one to replace it.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("tool-secret-saved"))
                }
                if (open.id == null) Text("Adding a server connects to it from the server, which can take a moment.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("tool-connect-hint"))
            }
        }
        if (state.loaded && state.items.isEmpty() && state.open == null && state.error == null) Text("No tool servers yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("tools-empty"))
        for (server in state.items) {
            val id = server.text("id")
            val on = server.flag("enabled")
            val tools = toolsOf(server)
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(server.text("name"), 60), tag = "tool-server-$id",
                    subtitle = listOfNotNull(AgentText.toolStatus(server.text("status")), if (on) null else "Off", "${tools.size} tool${if (tools.size == 1) "" else "s"}, ${tools.count { it.on("enabled") }} on", PlainText.clean(server.text("url"), 80).ifEmpty { null }).joinToString(" · "),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink(if (expanded == id) "Hide tools" else "Tools", { expanded = if (expanded == id) null else id }, tag = "tool-server-tools-$id")
                    if (canWrite) {
                        TextLink("Edit", { actions.list.open(id) }, tag = "tool-server-edit-$id")
                        TextLink(if (on) "Turn off" else "Turn on", { run { actions.list.change(id, mapOf("enabled" to FieldValue.Flag(!on))) } }, tag = "tool-server-toggle-$id")
                        TextLink("Read the tools again", { run { actions.sync(id) } }, tag = "tool-server-sync-$id")
                        TextLink("Delete", { deleting = server }, tag = "tool-server-delete-$id")
                    }
                }
                if (expanded == id) {
                    if (tools.isEmpty()) Text("No tools yet.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("tool-none-$id"))
                    for ((i, t) in tools.withIndex()) ToolRow(id, i, t, canWrite, actions, ::run)
                }
            }
        }
    }
    deleting?.let { server ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this tool server?", listOf("“${PlainText.clean(server.text("name"), 40)}”", "Its tools leave the agent", "Saved secrets for it are removed"), "Delete"),
                { deleting = null; run { actions.list.delete(server.text("id")) } }, { deleting = null },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolRow(serverId: String, index: Int, tool: JsonObject, canWrite: Boolean, actions: ToolActions, run: (suspend () -> String?) -> Unit) {
    val name = tool.text("name")
    val enabled = tool.on("enabled")
    val confirm = tool.text("policy") == "confirm"
    val verified = tool.on("verified_only")
    val title = PlainText.clean(tool.text("title").ifEmpty { name }, 60)
    SettingsRow(
        title, tag = "tool-$serverId-$index",
        subtitle = listOfNotNull(if (tool.on("read_only")) "Reads only" else null, if (tool.on("destructive")) "Can change or delete things" else null, if (enabled) "On" else "Off", if (confirm) "Asks first" else "Runs on its own", if (verified) "Verified visitors only" else null).joinToString(" · "),
    )
    PlainText.block(tool.text("description"), 240).ifEmpty { null }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("tool-description-$serverId-$index")) }
    if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TextLink(if (enabled) "Turn off" else "Turn on", { run { actions.setTool(serverId, name, !enabled, null, null) } }, tag = "tool-enable-$serverId-$index")
        TextLink(if (confirm) "Run on its own" else "Ask first", { run { actions.setTool(serverId, name, null, if (confirm) "auto" else "confirm", null) } }, tag = "tool-policy-$serverId-$index")
        TextLink(if (verified) "Allow every visitor" else "Verified visitors only", { run { actions.setTool(serverId, name, null, null, !verified) } }, tag = "tool-verified-$serverId-$index")
    }
}
