package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.settings.channels.Endpoint
import de.swovo.opendesk.core.settings.channels.MailboxCreateRules
import de.swovo.opendesk.core.settings.channels.MailboxDraft
import de.swovo.opendesk.core.settings.channels.Receive
import de.swovo.opendesk.core.settings.channels.Send
import de.swovo.opendesk.core.stores.settings.channels.BrandChoices
import de.swovo.opendesk.core.stores.settings.channels.MailboxCreateState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** What the new-mailbox form does; each is the store's own call. [submit] gets the typed passwords in a map the store blanks before anything waits. */
class MailboxCreateActions(
    val loadOptions: () -> Unit,
    val submit: suspend (MailboxDraft, MutableMap<String, String>) -> String?,
    val dismissCreated: () -> Unit,
    val copy: (String) -> Unit,
)

/**
 * "Add a mailbox" on the Mailboxes page (admins). What it offers is the server's answer (`connect-options`): receive by forwarding or IMAP, send over SMTP or through opendesk. Google and Microsoft mailboxes are
 * connected on the web. The passwords are write-only boxes that live only in this form ([formKey] is the store: a form of another store never carries typing over), are never shown again and are blanked when sent.
 * The server signs in to the servers before it saves anything, so a refusal leaves nothing behind and the text stays, except the passwords.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewMailboxSection(state: MailboxCreateState, brands: BrandChoices, teams: List<Pair<String, String>>, actions: MailboxCreateActions, formKey: Any) {
    val colors = OpendeskTheme.colors
    var adding by remember(formKey) { mutableStateOf(false) }
    EscapeCloses(adding) { adding = false }
    state.created?.let { made ->
        SettingsSection("Mailbox added") {
            SettingsRow(PlainText.clean(made.name, 60), subtitle = made.note, tag = "mailbox-created")
            if (made.forwardingAddress.isNotEmpty()) {
                Text("Forward the address's mail to:", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
                SelectionContainer { Text(made.forwardingAddress, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("mailbox-created-forward")) }
                TextLink("Copy the address", { actions.copy(made.forwardingAddress) }, tag = "mailbox-created-copy")
            }
            TextLink("Done", actions.dismissCreated, tag = "mailbox-created-done")
        }
    }
    if (!adding) { TextLink("Add a mailbox", { adding = true; actions.loadOptions() }, tag = "mailbox-add"); return }
    SettingsSection("Add a mailbox") {
        when {
            !state.loaded -> Busy(Modifier.testTag("mailbox-options-loading"))
            state.error != null || state.options == null -> { ErrorText(state.error ?: "Couldn't load what this server offers. Try again."); TextLink("Try again", actions.loadOptions, tag = "mailbox-options-retry") }
            !state.options.canReceive -> Text("This server receives no mail for a new mailbox by forwarding or IMAP here. Connect Google or Microsoft on the web.", style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.testTag("mailbox-nothing-offered"))
            else -> NewMailboxForm(state, brands, teams, actions, formKey) { adding = false }
        }
        TextLink("Cancel", { adding = false }, tag = "mailbox-add-cancel")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NewMailboxForm(state: MailboxCreateState, brands: BrandChoices, teams: List<Pair<String, String>>, actions: MailboxCreateActions, formKey: Any, close: () -> Unit) {
    val colors = OpendeskTheme.colors
    val scope = rememberCoroutineScope()
    val options = state.options!!
    var draft by remember(formKey) { mutableStateOf(MailboxDraft(receive = if (options.forwarding) Receive.Forwarding else Receive.Imap, send = if (options.systemSend) Send.System else Send.Smtp)) }
    // The write-only boxes: plain state of this form, never saved, blanked by the store as they are sent.
    val passwords = remember(formKey) { mutableStateMapOf("imap" to "", "smtp" to "") }
    val submit = rememberSubmit()
    LaunchedEffect(options) {
        draft = draft.copy(
            receive = if (draft.receive == Receive.Forwarding && !options.forwarding && options.imap) Receive.Imap else if (draft.receive == Receive.Imap && !options.imap && options.forwarding) Receive.Forwarding else draft.receive,
            send = if (draft.send == Send.System && !options.systemSend) Send.Smtp else draft.send,
        )
    }
    val problem = MailboxCreateRules.problem(draft, options, passwords["imap"].orEmpty(), passwords["smtp"].orEmpty())
    val touched = draft.name.isNotBlank() || draft.address.isNotBlank()
    OdTextField("Name", draft.name, { draft = draft.copy(name = it.take(100)) }, FieldKind.Name, tag = "mailbox-new-name")
    OdTextField("Email address", draft.address, { draft = draft.copy(address = it.take(260)) }, FieldKind.Email, tag = "mailbox-new-address")
    OdTextField("Sender name (optional)", draft.senderName, { draft = draft.copy(senderName = it.take(100)) }, FieldKind.Name, tag = "mailbox-new-sender")
    Text("How it receives mail", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (options.forwarding) Chip("Forwarding", draft.receive == Receive.Forwarding, { draft = draft.copy(receive = Receive.Forwarding) }, tag = "mailbox-new-receive-forwarding")
        if (options.imap) Chip("IMAP", draft.receive == Receive.Imap, { draft = draft.copy(receive = Receive.Imap) }, tag = "mailbox-new-receive-imap")
    }
    if (draft.receive == Receive.Forwarding) Text("opendesk gives you an address to forward the mailbox's mail to once it is added.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    if (draft.receive == Receive.Imap) EndpointFields("imap", "IMAP", draft.imap, true, { draft = draft.copy(imap = it) }, draft.address) {
        OdTextField("IMAP password", passwords["imap"].orEmpty(), { passwords["imap"] = it.take(MailboxCreateRules.MAX_PASSWORD) }, FieldKind.Password, tag = "mailbox-new-imap-password")
    }
    Text("How it sends mail", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("SMTP", draft.send == Send.Smtp, { draft = draft.copy(send = Send.Smtp) }, tag = "mailbox-new-send-smtp")
        if (options.systemSend) Chip("Through opendesk", draft.send == Send.System, { draft = draft.copy(send = Send.System) }, tag = "mailbox-new-send-system")
    }
    if (draft.send == Send.System) Text("Replies go out from opendesk's own sender, with this mailbox as the reply address.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    if (draft.send == Send.Smtp) {
        if (draft.receive == Receive.Imap) ToggleRow("Same password as receiving", draft.samePassword, { draft = draft.copy(samePassword = it) }, tag = "mailbox-new-same-password")
        EndpointFields("smtp", "SMTP", draft.smtp, false, { draft = draft.copy(smtp = it) }, draft.address) {
            if (!(draft.receive == Receive.Imap && draft.samePassword)) OdTextField("SMTP password", passwords["smtp"].orEmpty(), { passwords["smtp"] = it.take(MailboxCreateRules.MAX_PASSWORD) }, FieldKind.Password, tag = "mailbox-new-smtp-password")
        }
    }
    if (brands.items.isNotEmpty()) {
        Text("Brand", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Default brand", draft.brandId == null, { draft = draft.copy(brandId = null) }, tag = "mailbox-new-brand-none")
            for ((id, name) in brands.items) Chip(PlainText.clean(name, 30).ifEmpty { "Brand" }, draft.brandId == id, { draft = draft.copy(brandId = id) }, tag = "mailbox-new-brand-$id")
        }
    }
    if (teams.isNotEmpty()) {
        Text("Team for new tickets", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("No team", draft.teamId == null, { draft = draft.copy(teamId = null) }, tag = "mailbox-new-team-none")
            for ((id, name) in teams) Chip(PlainText.clean(name, 30).ifEmpty { "Team" }, draft.teamId == id, { draft = draft.copy(teamId = id) }, tag = "mailbox-new-team-$id")
        }
    }
    Text("opendesk signs in to the servers before it saves anything. If that fails, nothing is saved and you type the passwords again.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    (submit.error ?: problem?.takeIf { touched })?.let { ErrorText(it) }
    PrimaryButton("Add mailbox", { scope.launch { submit.run { actions.submit(draft, passwords)?.let { throw UiMessage(it) }; draft = MailboxDraft(receive = draft.receive, send = draft.send); close() } } }, enabled = problem == null, busy = submit.busy || state.busy, tag = "mailbox-new-submit")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndpointFields(prefix: String, label: String, e: Endpoint, receive: Boolean, change: (Endpoint) -> Unit, address: String, password: @Composable () -> Unit) {
    val colors = OpendeskTheme.colors
    OdTextField("$label server", e.host, { change(e.copy(host = it.take(253))) }, FieldKind.Address, placeholder = if (receive) "imap.example.com" else "smtp.example.com", tag = "mailbox-new-$prefix-host")
    Text("Security", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((sec, title) in listOf("tls" to "TLS", "starttls" to "STARTTLS")) Chip(title, e.security == sec, {
            // The port follows the security while it is still the default of the other one.
            val was = MailboxCreateRules.defaultPort(receive, e.security).toString()
            change(e.copy(security = sec, port = if (e.port.isBlank() || e.port == was) MailboxCreateRules.defaultPort(receive, sec).toString() else e.port))
        }, modifier = Modifier.semantics { contentDescription = "$label security: $title" }, tag = "mailbox-new-$prefix-security-$sec")
    }
    OdTextField("Port", e.port, { change(e.copy(port = it.filter(Char::isDigit).take(5))) }, FieldKind.Number, tag = "mailbox-new-$prefix-port")
    OdTextField("Sign-in name", e.username, { change(e.copy(username = it.take(254))) }, FieldKind.Email, placeholder = address.trim().ifEmpty { "the address" }, tag = "mailbox-new-$prefix-username")
    password()
}
