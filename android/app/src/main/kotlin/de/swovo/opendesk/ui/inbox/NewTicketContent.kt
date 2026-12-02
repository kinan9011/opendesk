package de.swovo.opendesk.ui.inbox

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.stores.NewTicketState
import de.swovo.opendesk.core.stores.Recipient
import de.swovo.opendesk.core.stores.WorkspaceLookups
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.ConfirmContent
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

class NewTicketCallbacks(
    val onChange: ((NewTicketState) -> NewTicketState) -> Unit = {},
    val onSearchContacts: (String) -> Unit = {},
    val onRecipient: (Recipient?) -> Unit = {},
    val onUseAddress: (String) -> Boolean = { false },
    val onAttach: () -> Unit = {},
    val onRemoveAttachment: (String) -> Unit = {},
    val onSavedReplies: () -> Unit = {},
    val onCreate: () -> Unit = {},
)

/** The new-ticket form: who to write to, how (email or an internal note), from which address, the subject and message, and the usual fields. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewTicketContent(state: NewTicketState, lookups: WorkspaceLookups, meId: String?, callbacks: NewTicketCallbacks, onDismiss: () -> Unit) {
    var to by remember { mutableStateOf("") }
    var confirmDiscard by remember { mutableStateOf(false) }
    var showProblem by remember { mutableStateOf(false) }
    if (confirmDiscard) {
        ConfirmContent(stringResource(R.string.new_discard_title), stringResource(R.string.new_discard_body), stringResource(R.string.action_discard), onDismiss, { confirmDiscard = false }, destructive = true)
        return
    }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("new-ticket")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.new_title), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(stringResource(R.string.new_kind_reply), state.asReply, { callbacks.onChange { it.copy(asReply = true) } }, tag = "new-kind-reply")
                Chip(stringResource(R.string.new_kind_note), !state.asReply, { callbacks.onChange { it.copy(asReply = false) } }, tag = "new-kind-note")
            }
            val recipient = state.recipient
            if (recipient != null) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(recipient.display, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("new-recipient"))
                    Text(stringResource(R.string.action_change), style = MaterialTheme.typography.labelMedium, modifier = Modifier.tap { callbacks.onRecipient(null) }.testTag("new-recipient-clear"))
                }
                for (t in state.past.take(3)) Text("#${t.number} ${t.displaySubject}", style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3, maxLines = 1)
            } else {
                OutlinedTextField(to, { to = it; callbacks.onSearchContacts(it) }, label = { Text(stringResource(R.string.new_to)) }, singleLine = true, modifier = Modifier.fillMaxWidth().trackTyping().testTag("new-to"))
                for (c in state.contacts.take(5)) Text("${c.displayName}${c.email?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().tap { callbacks.onRecipient(Recipient.Known(c)) }.padding(vertical = 8.dp).testTag("new-contact-${c.id}"))
                if (de.swovo.opendesk.core.stores.NewTicketStore.isEmail(to.trim())) Text(stringResource(R.string.new_use_address, to.trim()), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().tap { if (callbacks.onUseAddress(to)) to = "" }.padding(vertical = 8.dp).testTag("new-use-address"))
            }
            if (state.mailboxes.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in state.mailboxes) Chip(m.label, m.id == state.mailboxId, { callbacks.onChange { s -> s.copy(mailboxId = m.id) } }, tag = "new-from-${m.id}")
            }
            OutlinedTextField(state.subject, { v -> callbacks.onChange { it.copy(subject = v) } }, label = { Text(stringResource(R.string.thread_subject)) }, singleLine = true, modifier = Modifier.fillMaxWidth().trackTyping().testTag("new-subject"))
            OutlinedTextField(state.body, { v -> callbacks.onChange { it.copy(body = v) } }, label = { Text(stringResource(R.string.thread_message)) }, minLines = 4, maxLines = 10, modifier = Modifier.fillMaxWidth().trackTyping().testTag("new-body"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (p in Priority.entries.sortedByDescending { it.rank }) Chip(p.title, p == state.priority, { callbacks.onChange { it.copy(priority = p) } }, tag = "new-priority-${p.name}")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip(stringResource(R.string.bulk_assign_me), state.assigneeId == meId && meId != null, { callbacks.onChange { it.copy(assigneeId = if (it.assigneeId == meId) null else meId) } }, tag = "new-assign-me")
                for (t in lookups.tags) Chip(t.name, state.tags.any { it.equals(t.name, true) }, { callbacks.onChange { s -> s.copy(tags = if (s.tags.any { it.equals(t.name, true) }) s.tags.filterNot { it.equals(t.name, true) } else s.tags + t.name) } }, tag = "new-tag-${t.id}")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionChip(stringResource(R.string.composer_attach), callbacks.onAttach, tag = "new-attach")
                if (lookups.savedReplies.isNotEmpty()) ActionChip(stringResource(R.string.composer_saved_replies), callbacks.onSavedReplies, tag = "new-saved")
                for (a in state.attachments) Chip((if (a.uploading) "… " else if (a.error != null) "! " else "") + a.name + (a.error?.let { " · $it" } ?: ""), a.attachment != null, { callbacks.onRemoveAttachment(a.localId) }, tag = "new-file-${a.localId}")
            }
            val line = state.error ?: if (showProblem) state.problem else null
            if (line != null) Text(line, style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.dangerFg, modifier = Modifier.testTag("new-problem"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_cancel), { if (state.isDirty) confirmDiscard = true else onDismiss() }, Modifier.weight(1f), tag = "new-cancel")
                PrimaryButton(stringResource(R.string.new_create), { if (state.problem != null) showProblem = true else callbacks.onCreate() }, Modifier.weight(1f), busy = state.creating, tag = "new-create")
            }
        }
    }
}
