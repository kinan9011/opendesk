package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.SelectBox
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius

private val EMAIL = Regex("""^[^\s<>"',;:\\@]+@[^\s<>"',;:\\@]+\.[^\s<>"',;:\\@]+$""")

/** Addresses typed into a recipients field: separated by commas, semicolons or spaces; null when one is not an address, none is given, or there are more than 20. */
fun parseRecipients(text: String): List<String>? {
    val parts = text.split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (parts.isEmpty() || parts.size > 20) return null
    return parts.takeIf { list -> list.all { it.length <= 254 && EMAIL.matches(it) } }
}

/** What a new side conversation sends. */
data class NewThread(val to: List<String>, val cc: List<String>, val subject: String, val text: String, val includeHistory: Boolean)

/** Start a conversation with someone outside the customer's: recipients, a subject, the first message, and whether the ticket's history goes along. */
@Composable
fun NewThreadContent(onCreate: (NewThread) -> Unit, onDismiss: () -> Unit) {
    var to by remember { mutableStateOf("") }
    var cc by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(true) }
    var invalid by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("new-thread")) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.thread_new_title), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(to, { to = it; invalid = false }, label = { Text(stringResource(R.string.thread_to)) }, singleLine = true, modifier = Modifier.fillMaxWidth().trackTyping().testTag("thread-to"))
            OutlinedTextField(cc, { cc = it }, label = { Text(stringResource(R.string.thread_cc)) }, singleLine = true, modifier = Modifier.fillMaxWidth().trackTyping().testTag("thread-cc"))
            OutlinedTextField(subject, { subject = it }, label = { Text(stringResource(R.string.thread_subject)) }, singleLine = true, modifier = Modifier.fillMaxWidth().trackTyping().testTag("thread-subject"))
            OutlinedTextField(text, { text = it }, minLines = 3, maxLines = 8, label = { Text(stringResource(R.string.thread_message)) }, modifier = Modifier.fillMaxWidth().trackTyping().testTag("thread-text"))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                SelectBox(history, { history = it }, stringResource(R.string.thread_history), tag = "thread-history")
                Text(stringResource(R.string.thread_history), style = MaterialTheme.typography.bodyMedium)
            }
            if (invalid) Text(stringResource(R.string.thread_invalid), color = OpendeskTheme.colors.dangerFg, style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("thread-invalid"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f), tag = "thread-cancel")
                PrimaryButton(stringResource(R.string.composer_send), {
                    val recipients = parseRecipients(to)
                    val copies = if (cc.isBlank()) emptyList() else parseRecipients(cc)
                    if (recipients == null || copies == null || subject.isBlank() || text.isBlank()) invalid = true
                    else onCreate(NewThread(recipients, copies, subject.trim(), text, history))
                }, Modifier.weight(1f), tag = "thread-create")
            }
        }
    }
}

/** A side conversation: its messages, a reply field, and Close or Reopen. */
@Composable
fun ThreadContent(thread: SideThread, messages: List<Message>, onReply: (String) -> Unit, onToggle: () -> Unit, onDismiss: () -> Unit) {
    var reply by remember { mutableStateOf("") }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("thread-view")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(thread.displaySubject, style = MaterialTheme.typography.titleMedium)
            Text(thread.to.joinToString(", "), style = MaterialTheme.typography.labelSmall, color = OpendeskTheme.colors.fg3)
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                for (m in messages) Column {
                    Text(m.authorName, style = MaterialTheme.typography.labelMedium)
                    Text(HtmlText.toPlain(m.bodyHtml).ifEmpty { m.bodyText }, style = MaterialTheme.typography.bodyMedium)
                    if (m.deliveryStatus == "failed") Text(stringResource(R.string.ticket_not_delivered), color = OpendeskTheme.colors.dangerFg, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (thread.status == ThreadStatus.Open) {
                OutlinedTextField(reply, { reply = it }, minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth().trackTyping().testTag("thread-reply"))
                PrimaryButton(stringResource(R.string.composer_send), { if (reply.isNotBlank()) { onReply(reply); reply = "" } }, enabled = reply.isNotBlank(), tag = "thread-send")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(if (thread.status == ThreadStatus.Open) R.string.thread_close else R.string.thread_reopen), onToggle, Modifier.weight(1f), tag = "thread-toggle")
                SecondaryButton(stringResource(R.string.action_close), onDismiss, Modifier.weight(1f), tag = "thread-dismiss")
            }
        }
    }
}

/** Edit a note's text; saved as escaped text. */
@Composable
fun EditNoteContent(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    Surface(shape = RoundedCornerShape(Radius.Panel), color = OpendeskTheme.colors.raised, modifier = Modifier.testTag("edit-note")) {
        Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.note_edit_title), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(text, { text = it }, minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth().trackTyping().testTag("note-field"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f), tag = "note-cancel")
                PrimaryButton(stringResource(R.string.action_save), { if (text.isNotBlank()) onSave(text) }, Modifier.weight(1f), enabled = text.isNotBlank(), tag = "note-save")
            }
        }
    }
}
