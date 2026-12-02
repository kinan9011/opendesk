package de.swovo.opendesk.ui.mail

import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.stores.ComposeState
import de.swovo.opendesk.core.stores.MailComposeMode
import de.swovo.opendesk.core.stores.SaveState
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.ui.components.InkButton
import androidx.compose.foundation.layout.Box
import de.swovo.opendesk.ui.theme.OdType
import androidx.compose.foundation.shape.RoundedCornerShape
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.components.OutlineButton
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

/** Recipients as typed (commas, semicolons or spaces between them) to the list of addresses the store keeps. */
fun parseRecipients(text: String): List<String> = text.split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }

class ComposeCallbacks(
    val onTo: (List<String>) -> Unit, val onCc: (List<String>) -> Unit, val onBcc: (List<String>) -> Unit, val onSubject: (String) -> Unit, val onBody: (String) -> Unit,
    val onSender: (String) -> Unit, val onRemoveSignature: () -> Unit, val onAttach: () -> Unit, val onRemoveFile: (String) -> Unit, val onForwardFiles: (Boolean) -> Unit,
    val onSend: () -> Unit, val onDiscard: () -> Unit, val onClose: () -> Unit,
)

/**
 * The message being written. Plain text only: what is typed is escaped when it is sent, the account's signature is shown as text (its
 * HTML is never rendered here) and can be removed, and the file list shows names the upload policy already cleaned.
 */
@Composable
fun MailComposeContent(mode: MailComposeMode, state: ComposeState, cb: ComposeCallbacks) {
    val c = OpendeskTheme.colors
    var to by remember { mutableStateOf(state.to.joinToString(", ")) }
    var cc by remember { mutableStateOf(state.cc.joinToString(", ")) }
    var bcc by remember { mutableStateOf(state.bcc.joinToString(", ")) }
    // The store is the truth: recipients that arrive after the sheet opened (a continued draft, a restored copy) show up too, and what is being typed is left alone.
    LaunchedEffect(state.to) { if (parseRecipients(to) != state.to) to = state.to.joinToString(", ") }
    LaunchedEffect(state.cc) { if (parseRecipients(cc) != state.cc) cc = state.cc.joinToString(", ") }
    LaunchedEffect(state.bcc) { if (parseRecipients(bcc) != state.bcc) bcc = state.bcc.joinToString(", ") }
    var more by remember { mutableStateOf(state.cc.isNotEmpty() || state.bcc.isNotEmpty()) }
    LaunchedEffect(state.cc, state.bcc) { if (state.cc.isNotEmpty() || state.bcc.isNotEmpty()) more = true }
    Box(Modifier.fillMaxWidth().testTag("mail-compose-sheet")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(when (mode) { MailComposeMode.New -> R.string.mail_new; MailComposeMode.Reply -> R.string.mail_reply; MailComposeMode.ReplyAll -> R.string.mail_reply_all; MailComposeMode.Forward -> R.string.mail_forward }), style = OdType.title)
                Text(stringResource(when (state.saveState) { SaveState.Saved -> R.string.mail_compose_saved; SaveState.Saving -> R.string.mail_compose_saving; SaveState.Failed -> R.string.mail_compose_failed; SaveState.Idle -> R.string.mail_compose_saved }).takeIf { state.saveState != SaveState.Idle } ?: "", style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.testTag("compose-save-state"))
            }
            if (state.senders.size > 1) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.mail_compose_from), style = MaterialTheme.typography.labelSmall, color = c.fg3)
                state.senders.forEach { s -> Chip(s.line, s.id == state.sender?.id, { cb.onSender(s.id) }, tag = "compose-sender-${s.email}") }
            } else state.sender?.let { Text(stringResource(R.string.mail_compose_from) + ": " + it.line, style = MaterialTheme.typography.labelMedium, color = c.fg3) }
            OutlinedTextField(to, { to = it; cb.onTo(parseRecipients(it)) }, label = { Text(stringResource(R.string.mail_compose_to)) }, singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Email), shape = RoundedCornerShape(OdRadius.Control), modifier = Modifier.fillMaxWidth().testTag("compose-to"))
            if (!more) Text(stringResource(R.string.mail_compose_cc) + " / " + stringResource(R.string.mail_compose_bcc), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.padding(4.dp).testTag("compose-more").clickableNoRipple { more = true })
            if (more) {
                OutlinedTextField(cc, { cc = it; cb.onCc(parseRecipients(it)) }, label = { Text(stringResource(R.string.mail_compose_cc)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("compose-cc"))
                OutlinedTextField(bcc, { bcc = it; cb.onBcc(parseRecipients(it)) }, label = { Text(stringResource(R.string.mail_compose_bcc)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("compose-bcc"))
            }
            OutlinedTextField(state.subject, cb.onSubject, label = { Text(stringResource(R.string.mail_compose_subject)) }, singleLine = true, shape = RoundedCornerShape(OdRadius.Control), modifier = Modifier.fillMaxWidth().testTag("compose-subject"))
            OutlinedTextField(state.body, cb.onBody, label = { Text(stringResource(R.string.mail_compose_body)) }, minLines = 5, shape = RoundedCornerShape(OdRadius.Control), modifier = Modifier.fillMaxWidth().testTag("compose-body"))
            if (!state.signatureRemoved && state.signatureHtml.isNotEmpty()) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.mail_compose_signature), style = MaterialTheme.typography.labelSmall, color = c.fg3)
                Text(HtmlText.toPlain(state.signatureHtml), style = MaterialTheme.typography.bodySmall, color = c.fg3, modifier = Modifier.testTag("compose-signature"))
                Text(stringResource(R.string.mail_compose_remove_signature), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(4.dp).testTag("compose-remove-signature").clickableNoRipple(cb.onRemoveSignature))
            }
            state.files.forEach { f ->
                Row(Modifier.fillMaxWidth().testTag("compose-file-${f.localId}"), Arrangement.SpaceBetween) {
                    Text(f.name + (f.failed?.let { " ($it)" } ?: if (f.uploading) " ..." else ""), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text("x", modifier = Modifier.padding(4.dp).clickableNoRipple { cb.onRemoveFile(f.localId) }.testTag("compose-file-remove-${f.localId}"))
                }
            }
            state.error?.let { Text(it, color = c.dangerFg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("compose-error")) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(stringResource(R.string.mail_compose_attach), cb.onAttach, Modifier.weight(1f), tag = "compose-attach")
                OutlineButton(stringResource(R.string.mail_compose_discard), cb.onDiscard, Modifier.weight(1f), tag = "compose-discard")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(stringResource(R.string.action_close), cb.onClose, Modifier.weight(1f), tag = "compose-close")
                InkButton(stringResource(R.string.mail_compose_send), cb.onSend, Modifier.weight(1f), enabled = !state.uploading, busy = state.sending, tag = "compose-send")
            }
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.tap(onClick = onClick)
