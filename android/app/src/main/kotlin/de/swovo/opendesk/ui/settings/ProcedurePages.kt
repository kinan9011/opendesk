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
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.BotChoices
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Where a procedure applies, in words: chat, email, both, or only when an automation runs it. */
internal fun procedureChannels(p: JsonObject): String {
    val channels = (p["channels"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }.filter { it == "chat" || it == "email" }
    return when {
        channels.containsAll(listOf("chat", "email")) -> "Chat and email"
        channels == listOf("chat") -> "Chat"
        channels == listOf("email") -> "Email"
        else -> "Only when an automation runs it"
    }
}

/** The bots a procedure is limited to, by name (a name the list does not know is not shown), or "Every bot". */
internal fun procedureBots(p: JsonObject, names: Map<String, String>): String {
    val ids = (p["bot_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    if (ids.isEmpty()) return "Every bot"
    val shown = ids.mapNotNull { names[it] }.map { PlainText.clean(it, 40) }
    return if (shown.isEmpty()) "${ids.size} bot${if (ids.size == 1) "" else "s"}" else shown.joinToString(", ")
}

/**
 * The agent's procedures: instructions for one kind of conversation, each switched on and off alone. The instructions are shown and edited as plain text (never rendered) and kept in this
 * screen's memory only. Procedures are for admins, reads included.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProceduresPage(
    state: SpecListState, bots: BotChoices, page: SpecPage, canWrite: Boolean, actions: ListActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<JsonObject?>(null) }
    EscapeCloses(state.open != null) { actions.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block()?.takeIf { it != SettingsText.BUSY } } }
    val botNames = bots.items.toMap()
    SettingsPageScaffold("Procedures", modifier, onBack) {
        Text("Instructions for one kind of conversation, such as how to start a refund. The agent reads the ones that match what the customer asks.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        (notice ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the procedures. Changing them is for admins.")
        if (canWrite) SecondaryButton("New procedure", { actions.open(null) }, tag = "procedure-new")
        state.open?.let { open ->
            if (bots.error != null) Text("The list of bots couldn't be loaded, so the bots can't be chosen right now.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("procedures-bots-error"))
            key(formKey) {
                SpecForm(
                    page, open, canWrite, if (open.id == null) "New procedure" else "Edit procedure", "proc-form", actions.save, actions.close,
                    extras = SpecFormExtras(choices = mapOf("channels" to listOf("chat" to "Chat", "email" to "Email"), "bot_ids" to bots.items.map { (id, name) -> id to PlainText.clean(name, 30) })),
                )
            }
        }
        if (state.loaded && state.items.isEmpty() && state.open == null && state.error == null) Text("No procedures yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("procedures-empty"))
        for (p in state.items) {
            val id = p.text("id")
            val on = p.flag("enabled")
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(p.text("name"), 80), tag = "procedure-$id",
                    subtitle = listOfNotNull(if (on) null else "Off", procedureChannels(p), procedureBots(p, botNames), PlainText.clean(p.text("when"), 100).ifEmpty { null }).joinToString(" · "),
                )
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.open(id) }, tag = "procedure-edit-$id")
                    TextLink(if (on) "Turn off" else "Turn on", { run { actions.change(id, mapOf("enabled" to FieldValue.Flag(!on))) } }, tag = "procedure-toggle-$id")
                    TextLink("Delete", { deleting = p }, tag = "procedure-delete-$id")
                }
            }
        }
    }
    deleting?.let { p ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this procedure?", listOf("“${PlainText.clean(p.text("name"), 40)}”", "The agent stops following it"), "Delete"),
                { deleting = null; run { actions.delete(p.text("id")) } }, { deleting = null },
            )
        }
    }
}
