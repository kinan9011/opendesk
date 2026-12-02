package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.botlook.BotLooks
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

/** A bot page's calls: the engine's list calls, and the two the bots store makes itself (a copy, a new default). Each runs in the container's scope: leaving the page cancels the wait, never the write. */
class BotActions(val list: ListActions, val duplicate: suspend (String) -> String?, val makeDefault: suspend (String) -> String?)

/** What answers as a bot, from the bot's own `usage`: plain lines, at most 20 of each kind, nothing from the server's refusal text. */
internal fun botUsageLines(bot: JsonObject): List<String> {
    val usage = bot["usage"] as? JsonObject ?: return emptyList()
    fun names(key: String, kind: String, extra: (JsonObject) -> String = { "" }) =
        (usage[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(20).map { "$kind: ${PlainText.clean(it.text("name"), 60)}${extra(it)}" }
    return names("widgets", "Widget") + names("mailboxes", "Mailbox") { e -> e.text("email").takeIf { it.isNotEmpty() }?.let { " (${PlainText.clean(it, 80)})" }.orEmpty() } + names("api_keys", "API key")
}

private fun JsonObject.isDefault() = flag("is_default")

/** The workspace's bots: who answers customers, with a look, a voice and what they know. Making and changing them is for admins; a bot that still answers somewhere is not offered for deletion. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BotsPage(
    state: SpecListState,
    canWrite: Boolean,
    actions: BotActions,
    onWeb: () -> Unit,
    formKey: Any,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<JsonObject?>(null) }
    EscapeCloses(state.open != null) { actions.list.close() }
    // A second tap while the first call runs is answered with the store's busy line: nothing was sent, and it is not shown as an error.
    fun run(block: suspend () -> String?) { scope.launch { notice = block()?.takeIf { it != SettingsText.BUSY } } }
    SettingsPageScaffold("Bots", modifier, onBack) {
        (notice ?: state.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the bots. Changing them is for admins.")
        if (canWrite) {
            SecondaryButton("New bot", { actions.list.open(null) }, tag = "bot-new")
            SecondaryButton("Pictures on the web", onWeb, tag = "bot-web")
        }
        state.open?.let { open ->
            key(formKey) {
                SpecForm(
                    AgentSpecs.botPage, open, canWrite, if (open.id == null) "New bot" else "Edit bot", "bot-form", actions.list.save, actions.list.close,
                    extras = SpecFormExtras(custom = mapOf("look" to { value, onChange, _, _ -> BotLookEditor(BotLooks.read((value as FieldValue.Obj).value), { onChange(FieldValue.Obj(it.toJson())) }) })),
                )
                state.items.firstOrNull { it.text("id") == open.id }?.let { bot ->
                    val lines = botUsageLines(bot)
                    SettingsSection("Answers on") {
                        if (lines.isEmpty()) Text("Nothing yet. Pick this bot on a widget or a mailbox to make it answer there.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("bot-usage-none"))
                        for ((i, l) in lines.withIndex()) Text(l, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("bot-usage-$i"))
                    }
                }
            }
        }
        if (state.loaded && state.items.isEmpty() && state.open == null && state.error == null) Text("No bots yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("bots-empty"))
        for ((index, bot) in state.items.withIndex()) {
            val id = bot.text("id")
            val isDefault = bot.isDefault()
            val uses = botUsageLines(bot)
            SettingsSection(null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BotFace(BotLooks.read(bot["look"]), 40.dp, tag = "bot-face-$id")
                    SettingsRow(
                        PlainText.clean(bot.text("name"), 40), tag = "bot-$id",
                        subtitle = listOfNotNull(if (isDefault) "Default" else null, PlainText.clean(bot.text("role"), 60).ifEmpty { null }, if (uses.isEmpty()) null else "Answers on ${uses.size} place${if (uses.size == 1) "" else "s"}").joinToString(" · ").ifEmpty { null },
                    )
                }
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
                    TextLink("Edit", { actions.list.open(id) }, tag = "bot-edit-$id")
                    // A control that cannot act is not drawn: the default is already the default, the edges cannot move further, a bot that answers somewhere cannot be deleted.
                    if (!isDefault) TextLink("Make default", { run { actions.makeDefault(id) } }, tag = "bot-default-$id")
                    TextLink("Duplicate", { run { actions.duplicate(id) } }, tag = "bot-duplicate-$id")
                    if (index > 0) TextLink("Move up", { run { actions.list.move(id, -1) } }, tag = "bot-up-$id")
                    if (index < state.items.lastIndex) TextLink("Move down", { run { actions.list.move(id, 1) } }, tag = "bot-down-$id")
                    if (!isDefault && uses.isEmpty()) TextLink("Delete", { deleting = bot }, tag = "bot-delete-$id")
                }
                if (canWrite && !isDefault && uses.isNotEmpty()) Text("To delete it, pick another bot where it answers first.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("bot-delete-hint-$id"))
            }
        }
    }
    deleting?.let { bot ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Delete this bot?", listOf("The bot “${PlainText.clean(bot.text("name"), 40)}”", "It answers nowhere right now"), "Delete"),
                { deleting = null; run { actions.list.delete(bot.text("id")) } }, { deleting = null },
            )
        }
    }
}
