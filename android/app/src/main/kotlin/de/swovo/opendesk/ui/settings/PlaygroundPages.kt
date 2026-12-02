package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.BotChoices
import de.swovo.opendesk.core.stores.settings.agent.PlayMessage
import de.swovo.opendesk.core.stores.settings.agent.PlayState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextArea
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** The calls of the playground page. [send] answers null once an answer came, otherwise the line to show (the typed text then stays). */
class PlayActions(
    val send: suspend (String) -> String?,
    val cancel: () -> Unit,
    val newConversation: () -> Unit,
    val chooseBot: (String?) -> Unit,
    val setVisitor: (name: String, email: String, verified: Boolean, userId: String) -> Unit,
)

/** What an answer cost, from the server's own figure: never computed here. */
internal fun usdLine(usd: Double?): String? = usd?.let { "Cost: US$" + java.math.BigDecimal(it).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().let { b -> if (b.scale() < 2) b.setScale(2) else b }.toPlainString() }

/**
 * A chat with the agent, with the workspace's saved settings and a bot of your choice. Everything the agent says is shown as plain text; sources and tools are names, never links; an answer
 * costs AI balance and says what it cost. The conversation is kept in memory only. Admins only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaygroundPage(state: PlayState, bots: BotChoices, canWrite: Boolean, actions: PlayActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var text by remember(formKey) { mutableStateOf("") }
    var line by remember(formKey) { mutableStateOf<String?>(null) }
    var visitorOpen by remember(formKey) { mutableStateOf(false) }
    var name by remember(formKey) { mutableStateOf(state.visitor.name) }
    var email by remember(formKey) { mutableStateOf(state.visitor.email) }
    var verified by remember(formKey) { mutableStateOf(state.visitor.verified) }
    var userId by remember(formKey) { mutableStateOf(state.visitor.userId) }
    // Leaving the page ends a stream nobody watches (it costs money); the conversation stays in the store.
    DisposableEffect(formKey) { onDispose { actions.cancel() } }
    EscapeCloses(state.streaming) { actions.cancel() }
    fun send() {
        val typed = text
        if (typed.isBlank() || state.streaming) return
        line = null
        scope.launch { val result = actions.send(typed); if (result == null) text = "" else if (result != SettingsText.BUSY) line = result }
    }
    SettingsPageScaffold("Playground", modifier, onBack) {
        Text("Try the agent with your saved settings. Each answer is charged to the AI balance, and what it cost is shown under it.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3)
        if (!canWrite) ReadOnlyNote("The playground is for admins.")
        if (canWrite) {
            if (bots.error != null) Text("The list of bots couldn't be loaded, so the default bot answers.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("play-bots-error"))
            else if (bots.items.size > 1) {
                Text("Answers as", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Default bot", state.botId == null, { actions.chooseBot(null) }, tag = "play-bot-default")
                    for ((id, botName) in bots.items) Chip(de.swovo.opendesk.core.settings.PlainText.clean(botName, 30), state.botId == id, { actions.chooseBot(id) }, tag = "play-bot-$id")
                }
            }
            TextLink(if (visitorOpen) "Hide visitor details" else "Pretend to be a known visitor", { visitorOpen = !visitorOpen }, tag = "play-visitor-toggle")
            if (visitorOpen) {
                OdTextField("Visitor name", name, { name = it.take(100); actions.setVisitor(name, email, verified, userId) }, FieldKind.Name, tag = "play-visitor-name")
                OdTextField("Visitor email", email, { email = it.take(254); actions.setVisitor(name, email, verified, userId) }, FieldKind.Email, tag = "play-visitor-email")
                ToggleRow("A signed-in visitor (verified)", verified, { verified = it; actions.setVisitor(name, email, verified, userId) }, tag = "play-visitor-verified")
                if (verified) OdTextField("Visitor id", userId, { userId = it.take(200); actions.setVisitor(name, email, verified, userId) }, FieldKind.Name, tag = "play-visitor-id")
            }
        }
        for ((i, m) in state.messages.withIndex()) MessageBlock(i, m)
        if (state.streaming) {
            for ((i, t) in state.liveTools.withIndex()) Text("${t.name}: ${toolWords(t.status)}${if (t.summary.isEmpty()) "" else " · " + t.summary}", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("play-live-tool-$i"))
            Text(de.swovo.opendesk.core.settings.PlainText.block(state.partial).ifEmpty { "Thinking…" }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("play-partial"))
            SecondaryButton("Stop", actions.cancel, tag = "play-stop")
        }
        (line ?: state.error)?.let { ErrorText(it) }
        if (canWrite) {
            OdTextArea("Message to the agent", text, { text = it.take(4000) }, tag = "play-input", minLines = 2, maxLines = 6, enabled = !state.streaming)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PrimaryButton("Send", ::send, enabled = text.isNotBlank() && !state.streaming, busy = state.streaming, tag = "play-send")
                if (state.messages.isNotEmpty() && !state.streaming) TextLink("New conversation", { line = null; actions.newConversation() }, tag = "play-new")
            }
        }
    }
}

private fun toolWords(status: String) = when (status) { "running" -> "running"; "done" -> "done"; else -> "didn't work" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MessageBlock(index: Int, m: PlayMessage) {
    val muted = OpendeskTheme.colors.fg3
    if (m.role == "visitor") {
        Text("You: " + de.swovo.opendesk.core.settings.PlainText.block(m.text, 4000), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("play-msg-$index"))
        return
    }
    for ((i, t) in m.tools.withIndex()) Text("${t.name}: ${toolWords(t.status)}${if (t.summary.isEmpty()) "" else " · " + t.summary}", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("play-tool-$index-$i"))
    val body = if (m.text.isEmpty() && !m.unfinished) "The agent gave no answer." else m.text
    Text("Agent: $body", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("play-msg-$index"))
    if (m.unfinished) Text("Stopped before it finished.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("play-unfinished-$index"))
    if (m.handoff) Text("It handed the conversation to a person.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("play-handoff-$index"))
    m.action?.let { a -> Text("It asked to: ${a.title}${if (a.summary.isEmpty()) "" else " (" + a.summary + ")"}. Nothing was run here.", style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("play-action-$index")) }
    if (m.sources.isNotEmpty()) Text("Used: " + m.sources.joinToString("; ") { "${it.title} (${it.kind})" }, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("play-sources-$index"))
    if (m.procedures.isNotEmpty()) Text("Procedures it read: " + m.procedures.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("play-procedures-$index"))
    usdLine(m.usd)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.testTag("play-cost-$index")) }
}
