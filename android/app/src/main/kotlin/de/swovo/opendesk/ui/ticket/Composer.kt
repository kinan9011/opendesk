package de.swovo.opendesk.ui.ticket

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.SharedDraft
import de.swovo.opendesk.core.stores.ComposerState
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

class ComposerCallbacks(
    val onOpen: (MessageKind) -> Unit = {},
    val onClose: () -> Unit = {},
    val onText: (String) -> Unit = {},
    val onSend: (solve: Boolean) -> Unit = {},
    val onAttach: () -> Unit = {},
    val onRemoveAttachment: (String) -> Unit = {},
    val onSavedReplies: () -> Unit = {},
    val onPreview: () -> Unit = {},
    val onUseSharedDraft: () -> Unit = {},
    val onDiscardSharedDraft: () -> Unit = {},
    val onFromAccount: (de.swovo.opendesk.core.model.MessageFromAccount?) -> Unit = {},
)

/**
 * The reply bar, pinned under the thread (the pattern of `CommentBar` on the web): one line until it is used, keeps an unsent
 * draft for the ticket, and steps the Reply and Note buttons aside while a reply is open. The text is typed text; what goes
 * out is its escaped form, and `{{ }}` stays for the server to fill.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Composer(
    state: ComposerState,
    sharedDraft: SharedDraft?,
    sendAndSolve: Boolean,
    callbacks: ComposerCallbacks,
    modifier: Modifier = Modifier,
    /** The member's own addresses a reply may go from (empty without Collab, or when the mailbox allows none). */
    personalSenders: List<de.swovo.opendesk.core.stores.PersonalSender> = emptyList(),
) {
    val c = OpendeskTheme.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(state.open) { if (state.open) runCatching { focus.requestFocus() } }
    Column(modifier.fillMaxWidth().imePadding().padding(horizontal = 12.dp, vertical = 8.dp).testTag("composer"), Arrangement.spacedBy(8.dp)) {
        if (sharedDraft != null) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(stringResource(R.string.composer_shared_draft, sharedDraft.by.name.ifEmpty { "A teammate" }), style = MaterialTheme.typography.labelMedium, color = c.violet, modifier = Modifier.weight(1f))
                ActionChip(stringResource(R.string.composer_use_draft), callbacks.onUseSharedDraft, tag = "use-shared-draft")
                ActionChip(stringResource(R.string.action_discard), callbacks.onDiscardSharedDraft, tag = "discard-shared-draft")
            }
        }
        if (!state.open) {
            // One line, and the two ways to start.
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.composer_collapsed), style = MaterialTheme.typography.bodyMedium, color = c.fg3,
                    modifier = Modifier.weight(1f).androidxClick { callbacks.onOpen(MessageKind.Reply) }.testTag("composer-collapsed"),
                    maxLines = 1,
                )
                ActionChip(stringResource(R.string.composer_reply), { callbacks.onOpen(MessageKind.Reply) }, tag = "composer-reply")
                ActionChip(stringResource(R.string.ticket_note), { callbacks.onOpen(MessageKind.Note) }, tag = "composer-note")
            }
        } else {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Chip(stringResource(R.string.composer_reply), state.kind == MessageKind.Reply, { callbacks.onOpen(MessageKind.Reply) }, tag = "kind-reply")
                Chip(stringResource(R.string.ticket_note), state.kind == MessageKind.Note, { callbacks.onOpen(MessageKind.Note) }, tag = "kind-note")
                Row(Modifier.weight(1f)) {}
                ActionChip(stringResource(R.string.action_close), callbacks.onClose, tag = "composer-close")
            }
            if (state.kind == MessageKind.Reply && personalSenders.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                Chip(stringResource(R.string.composer_from_team), state.fromAccount == null, { callbacks.onFromAccount(null) }, tag = "composer-from-team")
                personalSenders.forEach { snd ->
                    val chosen = state.fromAccount?.let { it.accountId == snd.account.id && it.email.equals(snd.email, true) } == true
                    Chip(snd.label, chosen, { callbacks.onFromAccount(de.swovo.opendesk.core.model.MessageFromAccount(snd.account.id, snd.email)) }, tag = "composer-from-${snd.email}")
                }
            }
            OutlinedTextField(
                value = state.text, onValueChange = callbacks.onText, minLines = 3, maxLines = 8,
                placeholder = { Text(stringResource(if (state.kind == MessageKind.Note) R.string.composer_note_hint else R.string.composer_reply_hint), color = c.fg3) },
                shape = RoundedCornerShape(Radius.Control),
                colors = TextFieldDefaults.colors(focusedContainerColor = c.sunken, unfocusedContainerColor = c.sunken, focusedIndicatorColor = c.lineStrong, unfocusedIndicatorColor = c.line),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).trackTyping().testTag("composer-field"),
            )
            if (state.attachments.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (a in state.attachments) Chip(
                    (if (a.uploading) "… " else if (a.error != null) "! " else "") + a.name + (a.error?.let { " · $it" } ?: ""), a.attachment != null,
                    { callbacks.onRemoveAttachment(a.localId) }, tag = "attachment-chip-${a.localId}",
                )
            }
            state.error?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = c.dangerFg, modifier = Modifier.testTag("composer-error")) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                ActionChip(stringResource(R.string.composer_attach), callbacks.onAttach, tag = "composer-attach")
                ActionChip(stringResource(R.string.composer_saved_replies), callbacks.onSavedReplies, tag = "composer-saved-replies")
                if (state.text.contains("{{")) ActionChip(stringResource(R.string.composer_preview), callbacks.onPreview, tag = "composer-preview")
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (sendAndSolve && state.kind == MessageKind.Reply) de.swovo.opendesk.ui.auth.SecondaryButton(stringResource(R.string.composer_send_solve), { callbacks.onSend(true) }, Modifier.weight(1f), enabled = state.canSend, tag = "composer-send-solve")
                PrimaryButton(stringResource(if (state.kind == MessageKind.Note) R.string.composer_add_note else R.string.composer_send), { callbacks.onSend(false) }, Modifier.weight(1f), enabled = state.canSend, busy = state.sending, tag = "composer-send")
            }
        }
    }
}

private fun Modifier.androidxClick(onClick: () -> Unit): Modifier = this.tap(onClick = onClick)
