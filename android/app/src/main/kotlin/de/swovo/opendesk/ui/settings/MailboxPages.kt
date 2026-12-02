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
import de.swovo.opendesk.core.stores.settings.channels.BrandChoices
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import de.swovo.opendesk.core.stores.settings.channels.MailboxCheckState
import de.swovo.opendesk.core.stores.settings.channels.MailboxCreateState
import de.swovo.opendesk.core.stores.settings.channels.MailboxUsage
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the Mailboxes page may do; each is the store's own call, so the page holds no state of its own about the mailboxes. */
class MailboxActions(
    val list: ListActions,
    val check: suspend (String) -> String?,
    val usage: suspend (String) -> MailboxUsage?,
    /** The instance's own web page for adding a mailbox, connecting Google or Microsoft, and the signature and auto-reply. */
    val onWeb: () -> Unit,
)

private data class DeleteAsk(val mailbox: JsonObject, val usage: MailboxUsage?)

private fun statusLine(m: JsonObject): String? = buildList {
    when (m.text("status")) { "disabled" -> add("Off"); "error" -> add("Needs attention") }
    if (m.text("receiving") == "imap_off") add("Receiving over IMAP is off on this server")
    if (m.text("sending") == "system_off") add("Sending through opendesk is off on this server")
}.joinToString(" · ").ifEmpty { null }

/**
 * The workspace's mailboxes. Connecting Google or Microsoft and the signature and auto-reply are on the web (a row says so); a mailbox that receives by forwarding or IMAP is added here; a mailbox's sender name and format, team,
 * brand and on/off, and the servers and passwords of an IMAP or SMTP mailbox are here. [formKey] is the store: the form (and any password typed into it) is dropped when the store
 * is another one (a switch of workspace), never carried over.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MailboxesPage(
    state: SpecListState,
    brands: BrandChoices,
    teams: List<Pair<String, String>>,
    check: MailboxCheckState,
    canWrite: Boolean,
    actions: MailboxActions,
    formKey: Any,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    createState: MailboxCreateState = MailboxCreateState(),
    create: MailboxCreateActions? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var deleting by remember(formKey) { mutableStateOf<DeleteAsk?>(null) }
    EscapeCloses(state.open != null) { actions.list.close() }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    val brandNames = brands.items.toMap()
    val teamNames = teams.toMap()
    SettingsPageScaffold("Mailboxes", modifier, onBack) {
        (notice ?: state.error ?: brands.error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the mailboxes. Changing them is for admins.")
        if (canWrite && create != null) NewMailboxSection(createState, brands, teams, create, formKey)
        if (canWrite) SecondaryButton(if (create != null) "Connect Google or Microsoft on the web" else "Add or connect a mailbox on the web", actions.onWeb, tag = "mailbox-add-web")
        state.open?.let { open ->
            // Keyed by the store: a password typed in one workspace's form never reaches another's.
            key(formKey) {
                SpecForm(
                    ChannelSpecs.mailboxFormPage(open.seed), open, canWrite, "Edit mailbox", "mailbox-form", actions.list.save, actions.list.close,
                    extras = SpecFormExtras(choices = mapOf("team_id" to teams, "brand_id" to brands.items)),
                )
            }
            (open.seed["aliases"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { aliases ->
                SettingsSection("Other addresses", footer = "They deliver into this mailbox. Change them on the web.") {
                    for ((i, a) in aliases.withIndex()) SettingsRow(PlainText.clean((a as? JsonPrimitive)?.content, 100), tag = "mailbox-alias-$i")
                }
            }
            if (canWrite) SettingsRow("Signature and auto-reply", subtitle = "Edit them on the web.", tag = "mailbox-signature-web", onClick = actions.onWeb)
        }
        if (state.loaded && state.items.isEmpty() && state.open == null && state.error == null) {
            Text("No mailboxes yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("mailboxes-empty"))
        }
        for (m in state.items) {
            val id = m.text("id")
            SettingsSection(null) {
                SettingsRow(
                    PlainText.clean(m.text("name"), 60).ifEmpty { PlainText.clean(m.text("email"), 60) }, tag = "mailbox-$id",
                    subtitle = listOfNotNull(
                        PlainText.clean(m.text("email"), 80).takeIf { it.isNotEmpty() }, brandNames[m.text("brand_id")]?.let { "Brand: $it" },
                        teamNames[m.text("team_id")]?.let { "Team: ${PlainText.clean(it, 40)}" }, statusLine(m), PlainText.clean(m.text("last_error"), 120).takeIf { it.isNotEmpty() },
                    ).joinToString(" · "),
                )
                if (check.id == id) for ((i, line) in check.lines.withIndex()) Text(line, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("mailbox-check-$id-$i"))
                if (canWrite) FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Edit", { actions.list.open(id) }, tag = "mailbox-edit-$id")
                    TextLink("Test connection", { run { actions.check(id) } }, tag = "mailbox-test-$id")
                    TextLink(if (m.text("status") == "disabled") "Turn on" else "Turn off", { run { actions.list.change(id, mapOf("status" to FieldValue.Pick(if (m.text("status") == "disabled") "active" else "disabled"))) } }, tag = "mailbox-toggle-$id")
                    TextLink("Delete", { scope.launch { deleting = DeleteAsk(m, actions.usage(id)) } }, tag = "mailbox-delete-$id")
                }
            }
        }
    }
    deleting?.let { ask ->
        Dialog(onDismissRequest = { deleting = null }) {
            val usage = ask.usage
            ConfirmPlanContent(
                ConfirmPlan(
                    "Delete this mailbox?",
                    listOf(
                        "The mailbox “${PlainText.clean(ask.mailbox.text("name"), 40)}” and the sign-in details it holds",
                        if (usage == null) "We couldn't count its tickets. They keep their history but lose this reply address."
                        else "${usage.tickets} tickets keep their history but lose this reply address (${usage.open} open)",
                    ),
                    "Delete",
                ),
                { deleting = null; run { actions.list.delete(ask.mailbox.text("id")) } }, { deleting = null },
            )
        }
    }
}
