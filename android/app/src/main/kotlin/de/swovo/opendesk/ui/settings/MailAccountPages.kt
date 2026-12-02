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
import de.swovo.opendesk.core.settings.collab.AccountAudience
import de.swovo.opendesk.core.settings.collab.AccountEdit
import de.swovo.opendesk.core.settings.collab.MailAccountRow
import de.swovo.opendesk.core.settings.collab.MailAccountRules
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.channels.MailAccountsState
import de.swovo.opendesk.core.stores.settings.channels.MailAccountsText
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** What the page does. [selfId] is the signed-in person: the page groups the list by owner with it, nothing else. */
class MailAccountActions(
    val open: (String?) -> Unit, val save: suspend (String, AccountEdit) -> String?, val sync: suspend (String) -> String?, val disconnect: suspend (String) -> String?,
    val retry: () -> Unit, val loadPeople: () -> Unit, val onWeb: () -> Unit, val selfId: String,
)

/**
 * The person's mail accounts: their own and the ones shared with them (and, for an admin, the shared accounts whose owner left). A private account is its owner's alone: this page lists only what the server
 * lists for the person, and an admin has no control on a private account of another member because none is ever listed. Connecting an account, signing in again, the signature, the addresses and the history are on the web.
 */
@Composable
fun MailAccountsPage(state: MailAccountsState, actions: MailAccountActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val colors = OpendeskTheme.colors
    var notice by remember(formKey) { mutableStateOf<String?>(null) }
    var confirming by remember(formKey) { mutableStateOf<MailAccountRow?>(null) }
    val scope = rememberCoroutineScope()
    EscapeCloses(state.open != null) { actions.open(null) }
    fun run(block: suspend () -> String?) { scope.launch { notice = block()?.takeIf { it != SettingsText.BUSY } } }
    SettingsPageScaffold("Mail accounts", modifier, onBack) {
        Text("Your own mail accounts, read and answered in opendesk like a mail client. Each change happens at your provider too.", style = MaterialTheme.typography.bodyMedium, color = colors.fg3)
        // A refusal is an error line (announced at once, not told by colour alone); a result such as "Syncing started." is plain text.
        notice?.let { ErrorText(it) }
        state.note?.takeIf { notice == null }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.testTag("accounts-note")) }
        when {
            !state.loaded -> Busy(Modifier.testTag("accounts-loading"))
            state.error != null -> { ErrorText(state.error); TextLink("Try again", actions.retry, tag = "accounts-retry") }
            state.mailOff -> EmptyState("Mail isn't on", MailAccountsText.MAIL_OFF)
            state.items.isEmpty() -> EmptyState("No mail accounts yet", "Connect a Google, Microsoft or IMAP account on the web to read and answer its mail here.")
            else -> {
                val mine = state.items.filter { it.ownerId == actions.selfId }
                val shared = state.items.filter { it.ownerId != actions.selfId && it.ownerId != null }
                val orphans = state.items.filter { it.ownerId == null }
                for ((title, group) in listOf("Yours" to mine, "Shared with you" to shared, "Its owner left the workspace" to orphans)) if (group.isNotEmpty()) SettingsSection(title) {
                    for (a in group) AccountRow(a, a.id in state.busy, state.open == a.id, actions, state, { confirming = a }, ::run)
                }
            }
        }
        if (state.loaded && state.error == null && !state.mailOff) TextLink("More in the web app: connect, sign in again, signature, addresses, history", actions.onWeb, tag = "accounts-web")
    }
    confirming?.let { a ->
        Dialog(onDismissRequest = { confirming = null }) {
            ConfirmPlanContent(
                ConfirmPlan("Disconnect ${PlainText.clean(a.email, 60)}?", listOf("Its mail, comments and shares leave opendesk", "Nothing is deleted at your provider: your mail is still there"), "Disconnect"),
                { confirming = null; run { actions.disconnect(a.id) } }, { confirming = null },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountRow(a: MailAccountRow, busy: Boolean, open: Boolean, actions: MailAccountActions, state: MailAccountsState, disconnect: () -> Unit, run: (suspend () -> String?) -> Unit) {
    val colors = OpendeskTheme.colors
    SettingsSection(null) {
        SettingsRow(
            a.label + " · " + (if (a.isPrivate) "Private" else "Shared") + " · " + MailAccountRules.statusTitle(a),
            subtitle = listOfNotNull(a.email.takeIf { it != a.label }, a.ownerName.takeIf { a.ownerId != actions.selfId && it.isNotEmpty() }?.let { "Connected by $it" }, a.lastSyncedAt?.let { "Synced ${it.take(10)}" } ?: "Not synced yet").joinToString(" · "),
            tag = "account-${a.id}",
        )
        if (a.status == "error" || a.reconnect || a.status == "paused") Text(MailAccountRules.statusLine(a), style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("account-status-${a.id}"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (MailAccountRules.canSync(a, actions.selfId)) TextLink("Sync now", { if (!busy) run { actions.sync(a.id) } }, tag = "account-sync-${a.id}")
            if (a.canManage) {
                TextLink(if (open) "Close" else "Edit", { actions.open(if (open) null else a.id); if (!open) actions.loadPeople() }, tag = "account-edit-${a.id}")
                TextLink("Disconnect", { if (!busy) disconnect() }, tag = "account-disconnect-${a.id}")
            }
        }
        if (open && a.canManage) AccountForm(a, busy, actions, state, run)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountForm(a: MailAccountRow, busy: Boolean, actions: MailAccountActions, state: MailAccountsState, run: (suspend () -> String?) -> Unit) {
    val colors = OpendeskTheme.colors
    // The row this form opened from: what the person changes is judged against it, so a row read again meanwhile (somebody changed the sharing on the web) is never overwritten by the old values in the form.
    val base = remember(a.id) { a }
    var name by remember(a.id) { mutableStateOf(a.name) }
    var color by remember(a.id) { mutableStateOf(a.color) }
    var visibility by remember(a.id) { mutableStateOf(a.visibility) }
    var audience by remember(a.id) { mutableStateOf(a.audience) }
    var replyAll by remember(a.id) { mutableStateOf(a.replyAll) }
    var handling by remember(a.id) { mutableStateOf(a.handling) }
    var line by remember(a.id) { mutableStateOf<String?>(null) }
    val edit = AccountEdit(name, color, replyAll, handling.takeIf { visibility == "shared" }, visibility, audience.takeIf { visibility == "shared" }, base)
    val problem = MailAccountRules.problem(a, edit, actions.selfId)
    val dirty = MailAccountRules.body(a, edit).isNotEmpty()
    OdTextField("Name in the sidebar", name, { name = it.take(100) }, FieldKind.Name, placeholder = a.email, tag = "account-name-${a.id}")
    Text("Colour", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (c in MailAccountRules.COLORS) Chip(MailAccountRules.colorTitle(c), color == c, { color = c }, tag = "account-color-${a.id}-$c") }
    Text("Who can see it", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (a.isPrivate || MailAccountRules.canMakePrivate(a, actions.selfId)) Chip("Private: only you", visibility == "private", { visibility = "private" }, tag = "account-vis-private-${a.id}")
        Chip("Shared", visibility == "shared", { visibility = "shared" }, tag = "account-vis-shared-${a.id}")
    }
    if (!a.isPrivate && !MailAccountRules.canMakePrivate(a, actions.selfId)) Text(if (a.ownerId == null) "Its owner left, so it stays shared. Disconnect it to remove it." else "Only the member who connected it can make it private.", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("account-private-reason-${a.id}"))
    if (visibility == "shared") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Chip("Everyone", audience.everyone, { audience = audience.copy(everyone = !audience.everyone) }, tag = "account-everyone-${a.id}") }
        if (!audience.everyone) AudiencePicker(
            state.people, audience.userIds.toSet(), audience.teamIds.toSet(), { audience = audience.copy(userIds = it.toList()) }, { audience = audience.copy(teamIds = it.toList()) },
            tag = "account-aud-${a.id}", exclude = a.ownerId,
        )
        if (a.audience.invitedIds.isNotEmpty()) Text("${a.audience.invitedIds.size} invited to the workspace will get it when they join. They stay on the list when you save.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    }
    ToggleRow("Reply all by default", replyAll, { replyAll = it }, subtitle = "Reply all comes first for everyone answering from this account.", tag = "account-replyall-${a.id}")
    if (visibility == "shared") ToggleRow("Track conversations needing action", handling, { handling = it }, subtitle = "New mail needs action until someone marks it done. This does not change mail at your provider.", tag = "account-handling-${a.id}")
    (line ?: problem?.takeIf { dirty })?.let { ErrorText(it) }
    PrimaryButton("Save", { run { val r = actions.save(a.id, edit); line = r?.takeIf { it != SettingsText.BUSY }; if (r == null) actions.open(null); null } }, enabled = dirty && problem == null, busy = busy, tag = "account-save-${a.id}")
    SecondaryButton("Cancel", { actions.open(null) }, tag = "account-cancel-${a.id}")
}
