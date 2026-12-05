package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.ReplyRecipients
import de.swovo.opendesk.core.model.SharedDraft
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.stores.ComposerState
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass

class ComposerCallbacks(
    val onOpen: (MessageKind) -> Unit = {},
    val onClose: () -> Unit = {},
    val onText: (String) -> Unit = {},
    /** Send (null) or send and set the ticket to a status; a note is always sent with null. */
    val onSend: (TicketStatus?) -> Unit = {},
    val onAttach: () -> Unit = {},
    val onRemoveAttachment: (String) -> Unit = {},
    val onSavedReplies: () -> Unit = {},
    val onPreview: () -> Unit = {},
    val onUseSharedDraft: () -> Unit = {},
    val onDiscardSharedDraft: () -> Unit = {},
    /** The "Replying as" row was tapped: open the picker of addresses a reply may go out from. */
    val onPickFrom: () -> Unit = {},
    /** Side: write to someone else about this ticket (opens the side conversation sheet). */
    val onSide: () -> Unit = {},
    /** The To, Cc and Bcc fields changed (the whole list each time); the fields are open or closed; Reply all went on or off. */
    val onTo: (List<String>) -> Unit = {},
    val onCc: (List<String>) -> Unit = {},
    val onBcc: (List<String>) -> Unit = {},
    val onCopies: (Boolean) -> Unit = {},
    val onReplyAll: (Boolean) -> Unit = {},
    /** Where answers go changed: "address", "mailbox" or an email address. */
    val onReplyTo: (String) -> Unit = {},
)

/**
 * What the "Answers go to" row shows for a reply from one of the member's own addresses: the address [shown], the [mode] it comes from ("address", "mailbox" or an
 * address typed), the personal address itself ([own]) and the ticket's reply address ([mailbox], null when it has none).
 */
class AnswersGoToUi(val shown: String, val mode: String, val own: String, val mailbox: String?)

/** What the To line needs: the customer's reply address, and the others on their latest email that Reply all would copy. */
class ReplyRecipientsUi(val defaultTo: String, val replyAllExtras: List<String> = emptyList())

/**
 * The reply bar, a floating glass card over the foot of the thread (`TicketComposer.swift`; the pattern of `CommentBar` on the web):
 * one line until it is used, with the two ways to start; opened, the Reply and Note capsules, the text, a toolbar and the send
 * capsule. A note tints the card cream. It keeps an unsent draft for the ticket and steps the start buttons aside while a reply is
 * open. The text is typed text; what goes out is its escaped form, and `{{ }}` stays for the server to fill.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Composer(
    state: ComposerState,
    sharedDraft: SharedDraft?,
    /** What "Send and set status" offers (empty: just Send). */
    statuses: List<TicketStatus>,
    callbacks: ComposerCallbacks,
    modifier: Modifier = Modifier,
    /** The From line a reply goes out as (null for a chat with no email to send, or when nothing is known yet). */
    replyingAs: ReplyingAs? = null,
    /** Who an email reply goes to (null for a chat, which has no address to edit). */
    recipients: ReplyRecipientsUi? = null,
    /** The signature the chosen From address adds when the reply is sent, as plain text. */
    signature: String? = null,
    /** Where answers go, when the reply is sent from one of the member's own addresses (null: the ticket's reply address, nothing to choose). */
    answers: AnswersGoToUi? = null,
) {
    val c = OpendeskTheme.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(state.open) { if (state.open) runCatching { focus.requestFocus() } }
    val note = state.kind == MessageKind.Note
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("composer"), Arrangement.spacedBy(8.dp)) {
        if (sharedDraft != null) {
            Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Text(stringResource(R.string.composer_shared_draft, sharedDraft.by.name.ifEmpty { "A teammate" }), style = OdType.text(13f, FontWeight.Medium), color = c.violet, modifier = Modifier.weight(1f))
                ActionChip(stringResource(R.string.composer_use_draft), callbacks.onUseSharedDraft, tag = "use-shared-draft")
                ActionChip(stringResource(R.string.action_discard), callbacks.onDiscardSharedDraft, tag = "discard-shared-draft")
            }
        }
        Column(Modifier.fillMaxWidth().glass(shape).then(if (note && state.open) Modifier.background(OpendeskTheme.extras.note.copy(alpha = 0.6f)) else Modifier).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp)) {
            if (!state.open) {
                // One line, and the two ways to start.
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.composer_collapsed), style = OdType.text(15.5f), color = c.fg3, maxLines = 1,
                        modifier = Modifier.weight(1f).tap { callbacks.onOpen(MessageKind.Reply) }.padding(horizontal = 6.dp).testTag("composer-collapsed"),
                    )
                    ToolIcon(Icons.AutoMirrored.Outlined.ReplyAll, stringResource(R.string.composer_reply), { callbacks.onOpen(MessageKind.Reply) }, "composer-reply")
                    ToolIcon(Icons.Outlined.Notes, stringResource(R.string.ticket_note), { callbacks.onOpen(MessageKind.Note) }, "composer-note")
                }
            } else {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    ModeCapsule(stringResource(R.string.tp_mode_reply), Icons.AutoMirrored.Outlined.Reply, state.kind == MessageKind.Reply, { callbacks.onOpen(MessageKind.Reply) }, "kind-reply")
                    ModeCapsule(stringResource(R.string.tp_mode_note), Icons.Outlined.Notes, note, { callbacks.onOpen(MessageKind.Note) }, "kind-note")
                    ModeCapsule(stringResource(R.string.tp_mode_side), Icons.AutoMirrored.Outlined.CallSplit, false, callbacks.onSide, "kind-side")
                    Box(Modifier.weight(1f))
                    ToolIcon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.tp_close_composer), callbacks.onClose, "composer-close")
                }
                if (state.kind == MessageKind.Reply && recipients != null) RecipientsBlock(state, recipients, callbacks)
                if (state.kind == MessageKind.Reply && replyingAs != null) ReplyingAsRow(replyingAs, callbacks.onPickFrom)
                if (state.kind == MessageKind.Reply && answers != null) AnswersGoToRow(answers, callbacks.onReplyTo)
                val hint = stringResource(if (note) R.string.composer_note_hint else R.string.composer_reply_hint)
                Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
                    if (state.text.isEmpty()) Text(hint, style = OdType.text(15.5f), color = c.fg3)
                    BasicTextField(
                        value = state.text, onValueChange = callbacks.onText, minLines = 2, maxLines = 8,
                        textStyle = OdType.text(15.5f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint }.trackTyping().testTag("composer-field"),
                    )
                }
                if (state.kind == MessageKind.Reply && !signature.isNullOrBlank()) ReplySignature(signature)
                if (state.attachments.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    for (a in state.attachments) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AttachmentThumb(a.uri, a.name)
                        Chip(
                            (if (a.uploading) "… " else if (a.error != null) "! " else "") + a.name + (a.error?.let { " · $it" } ?: ""), a.attachment != null,
                            { callbacks.onRemoveAttachment(a.localId) }, tag = "attachment-chip-${a.localId}",
                        )
                    }
                }
                state.error?.let { Text(it, style = OdType.text(13f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.padding(horizontal = 6.dp).testTag("composer-error")) }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                    ToolIcon(Icons.Outlined.AttachFile, stringResource(R.string.composer_attach), callbacks.onAttach, "composer-attach")
                    ToolIcon(Icons.Outlined.TextSnippet, stringResource(R.string.composer_saved_replies), callbacks.onSavedReplies, "composer-saved-replies")
                    if (state.kind == MessageKind.Reply && state.text.isNotBlank()) ToolIcon(Icons.Outlined.Preview, stringResource(R.string.composer_preview), callbacks.onPreview, "composer-preview")
                    Box(Modifier.weight(1f))
                    SendCapsule(
                        label = stringResource(if (note) R.string.composer_add_note else R.string.composer_send), enabled = state.canSend, busy = state.sending,
                        statuses = if (note) emptyList() else statuses,
                        onSend = { callbacks.onSend(null) }, onSendStatus = callbacks.onSend,
                    )
                }
            }
        }
    }
}

/** What the "Replying as" row shows: the name and address a reply goes out as, and where answers go when the provider cannot send as the alias. */
class ReplyingAs(val name: String, val email: String, val replyTo: String? = null, val pickable: Boolean = false)

/** "Replying as Name <address> v": one line that opens the picker (the web's `ReplyingAs`). */
@Composable
private fun ReplyingAsRow(from: ReplyingAs, onPick: () -> Unit) {
    val c = OpendeskTheme.colors
    val change = stringResource(R.string.composer_change_address)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().tap(enabled = from.pickable, onClick = onPick).semantics { contentDescription = change }.padding(horizontal = 6.dp).testTag("composer-from"),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.composer_replying_as), style = OdType.text(13f), color = c.fg3, maxLines = 1)
            Text(from.name, style = OdType.text(13f, FontWeight.Medium), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text("<${from.email}>", style = OdType.text(12.5f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (from.pickable) Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = c.fg3, modifier = Modifier.size(16.dp))
        }
        from.replyTo?.let { Text(stringResource(R.string.composer_replies_to, it), style = OdType.text(12f), color = c.fg3, modifier = Modifier.padding(horizontal = 6.dp).testTag("composer-replies-to")) }
    }
}

/**
 * "Answers go to a@b.com v": where the customer's answers go when the reply is sent from one of the member's own addresses (the web's `ReplyToLine`).
 * A menu of this address, the ticket's address and an address typed here; a typed address is checked with [ReplyRecipients.isEmail].
 */
@Composable
private fun AnswersGoToRow(a: AnswersGoToUi, onChange: (String) -> Unit) {
    val c = OpendeskTheme.colors
    var menu by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    var bad by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(typing) { if (typing) runCatching { focus.requestFocus() } }
    fun commit() {
        val v = typed.trim()
        if (v.length <= ReplyRecipients.MAX_LENGTH && ReplyRecipients.isEmail(v)) { onChange(v); typing = false; typed = ""; bad = null } else bad = v
    }
    val change = stringResource(R.string.composer_change_answers, a.shown)
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        Box {
            Row(
                Modifier.fillMaxWidth().tap(role = Role.Button) { menu = true }.semantics { contentDescription = change }.testTag("composer-answers"),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.composer_answers_go_to), style = OdType.text(13f), color = c.fg3, maxLines = 1)
                Text(a.shown, style = OdType.text(12.5f, FontWeight.Medium), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = c.fg3, modifier = Modifier.size(16.dp))
            }
            DropdownMenu(menu, { menu = false }) {
                @Composable fun item(text: String, tag: String, on: Boolean, run: () -> Unit) = DropdownMenuItem(
                    text = { Text(text) }, onClick = { menu = false; run() }, modifier = Modifier.testTag(tag),
                    trailingIcon = if (on) ({ Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                )
                item(stringResource(R.string.composer_answers_address, a.own), "answers-address", a.mode == "address") { onChange("address") }
                if (a.mailbox != null) item(stringResource(R.string.composer_answers_mailbox, a.mailbox), "answers-mailbox", a.mode == "mailbox") { onChange("mailbox") }
                if (a.mode != "address" && a.mode != "mailbox") item(a.mode, "answers-custom", true) {}
                item(stringResource(R.string.composer_answers_type), "answers-type", false) { typed = ""; bad = null; typing = true }
            }
        }
        if (typing) {
            Row(Modifier.fillMaxWidth().height(36.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Box(Modifier.weight(1f), Alignment.CenterStart) {
                    if (typed.isEmpty()) Text(stringResource(R.string.composer_answers_hint), style = OdType.text(13.5f), color = c.fg3)
                    BasicTextField(
                        value = typed, onValueChange = { typed = it; bad = null }, singleLine = true,
                        textStyle = OdType.text(13.5f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { commit() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = change }.testTag("answers-input"),
                    )
                }
                ActionChip(stringResource(R.string.composer_answers_use), { commit() }, tag = "answers-use")
            }
            bad?.let { Text(stringResource(R.string.composer_not_address, it), style = OdType.text(12f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.testTag("answers-error")) }
        }
    }
}

/** "To bo@x.com", the Reply all and Cc / Bcc switches, and, opened, the To, Cc and Bcc fields as chips (the web's recipients row). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecipientsBlock(state: ComposerState, r: ReplyRecipientsUi, callbacks: ComposerCallbacks) {
    val c = OpendeskTheme.colors
    val to = state.to ?: listOf(r.defaultTo)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Text(
                stringResource(R.string.composer_to_line, to.joinToString(", ")), style = OdType.text(13f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).tap { callbacks.onCopies(true) }.testTag("composer-to"),
            )
            if (r.replyAllExtras.isNotEmpty()) {
                val on = ReplyRecipients.replyAllOn(state.cc, state.replyAllAdded)
                Chip(stringResource(R.string.composer_reply_all), on, { callbacks.onReplyAll(!on) }, tag = "composer-reply-all")
            }
            Chip(stringResource(R.string.composer_copies), state.showCopies, { callbacks.onCopies(!state.showCopies) }, tag = "composer-copies")
        }
        if (state.showCopies) {
            RecipientRow(stringResource(R.string.thread_to), "to", to, callbacks.onTo)
            RecipientRow(stringResource(R.string.thread_cc), "cc", state.cc, callbacks.onCc)
            RecipientRow(stringResource(R.string.mail_compose_bcc), "bcc", state.bcc, callbacks.onBcc)
        }
    }
}

/**
 * One recipients field: its addresses as chips (a tap takes one off) and a field that turns what is typed into chips at a comma, a semicolon,
 * a space, Done or when it loses focus. What is not an address stays typed with the reason; nothing invalid is ever added.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecipientRow(label: String, key: String, values: List<String>, onChange: (List<String>) -> Unit) {
    val c = OpendeskTheme.colors
    var typed by remember { mutableStateOf("") }
    var rejected by remember { mutableStateOf<String?>(null) }
    fun commit(text: String) {
        val added = ReplyRecipients.add(values, text)
        if (added.values != values) onChange(added.values)
        typed = added.rejected.joinToString(" ")
        rejected = added.rejected.firstOrNull()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).testTag("recipients-$key")) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Top) {
            Text(label, style = OdType.text(13f), color = c.fg3, maxLines = 1, modifier = Modifier.width(28.dp).padding(top = 6.dp))
            FlowRow(Modifier.weight(1f), Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.Center) {
                for (a in values) {
                    val remove = stringResource(R.string.composer_remove_address, a)
                    ActionChip(a, { onChange(values.filter { it != a }) }, Modifier.semantics { contentDescription = remove }, tag = "recipient-chip-$key-$a")
                }
                Box(Modifier.widthIn(min = 120.dp).height(32.dp), Alignment.CenterStart) {
                    if (typed.isEmpty() && values.isEmpty()) Text(stringResource(R.string.composer_add_people), style = OdType.text(13.5f), color = c.fg3)
                    BasicTextField(
                        value = typed,
                        onValueChange = { v -> if (v.isNotEmpty() && v.last() in ",; \n") commit(v) else { typed = v; rejected = null } },
                        singleLine = true, textStyle = OdType.text(13.5f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { commit(typed) }),
                        modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused && typed.isNotBlank()) commit(typed) }.semantics { contentDescription = label }.testTag("recipient-input-$key"),
                    )
                }
            }
        }
        rejected?.let { bad ->
            Text(
                stringResource(if (ReplyRecipients.isEmail(bad)) R.string.composer_address_limit else R.string.composer_not_address, bad),
                style = OdType.text(12f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.padding(start = 36.dp).testTag("recipient-error"),
            )
        }
    }
}

/** The signature the chosen address adds when the reply goes out: plain text under the field (never its HTML), folded to three lines until tapped. */
@Composable
private fun ReplySignature(text: String) {
    val c = OpendeskTheme.colors
    var open by remember { mutableStateOf(false) }
    val long = text.trim().lines().size > 3 || text.trim().length > 160
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).testTag("composer-signature"), Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.composer_signature), style = OdType.text(11f, FontWeight.Medium), color = c.fg3)
        Text(text.trim(), style = OdType.text(13f), color = c.fg3, maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
        if (long) Text(
            stringResource(if (open) R.string.composer_signature_less else R.string.composer_signature_more), style = OdType.text(12f, FontWeight.Medium), color = c.fg2,
            modifier = Modifier.tap { open = !open }.padding(vertical = 2.dp).testTag("composer-signature-toggle"),
        )
    }
}

/** A 44 dp tap target with a 20 dp mark, for the bar's small controls. */
@Composable
private fun ToolIcon(icon: ImageVector, description: String, onClick: () -> Unit, tag: String) {
    Box(Modifier.size(44.dp).tap(onClick = onClick).semantics { contentDescription = description }.testTag(tag), Alignment.Center) {
        Icon(icon, contentDescription = null, tint = OpendeskTheme.colors.fg2, modifier = Modifier.size(21.dp))
    }
}

/** Reply or Note: a capsule, filled grey when it is the mode in use. */
@Composable
private fun ModeCapsule(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit, tag: String) {
    val c = OpendeskTheme.colors
    Box(Modifier.tap(role = Role.Tab, onClick = onClick).semantics { this.selected = selected }.testTag(tag), Alignment.Center) {
        Row(
            Modifier.height(32.dp).clip(RoundedCornerShape(50)).background(if (selected) c.active else androidx.compose.ui.graphics.Color.Transparent).padding(horizontal = 12.dp),
            Arrangement.spacedBy(5.dp), Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = if (selected) c.fg else c.fg3, modifier = Modifier.size(15.dp))
            Text(label, style = OdType.text(13.5f, FontWeight.Medium), color = if (selected) c.fg else c.fg3, maxLines = 1)
        }
    }
}

/** The words of one item of the status menu. */
@Composable
private fun statusLabel(status: TicketStatus) = when (status) {
    TicketStatus.Pending -> stringResource(R.string.composer_send_pending)
    TicketStatus.OnHold -> stringResource(R.string.composer_send_on_hold)
    TicketStatus.Solved -> stringResource(R.string.composer_send_solve)
    else -> stringResource(R.string.composer_send_mark, status.title.lowercase())
}

/**
 * The ink send capsule: Send (or Add note), and for a reply a chevron beside it, the two halves of one capsule. The chevron opens a menu that
 * sends and sets the ticket's status ([statuses]); a popover that closes on a tap outside and on Back or Escape. Nothing is sent while it is
 * empty, still uploading, or on its way.
 */
@Composable
private fun SendCapsule(label: String, enabled: Boolean, busy: Boolean, statuses: List<TicketStatus>, onSend: () -> Unit, onSendStatus: (TicketStatus) -> Unit) {
    val c = OpendeskTheme.colors
    var menu by remember { mutableStateOf(false) }
    val describe = stringResource(R.string.composer_send_status)
    Row(Modifier.height(40.dp).clip(RoundedCornerShape(50)).background(if (enabled) c.inverse else c.inverse.copy(alpha = 0.35f)), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.height(40.dp).tap(enabled = enabled && !busy, onClick = onSend).padding(start = 16.dp, end = if (statuses.isEmpty()) 16.dp else 12.dp).testTag("composer-send"), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (busy) Busy(color = c.inverseFg) else Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, tint = c.inverseFg, modifier = Modifier.size(16.dp))
            Text(label, style = OdType.text(14f, FontWeight.SemiBold), color = c.inverseFg, maxLines = 1)
        }
        if (statuses.isNotEmpty()) {
            Box(Modifier.width(1.dp).height(18.dp).background(c.inverseFg.copy(alpha = 0.3f)))
            Box {
                Box(
                    Modifier.height(40.dp).tap(enabled = enabled && !busy, role = Role.Button) { menu = true }.semantics { contentDescription = describe }.padding(horizontal = 10.dp).testTag("composer-send-status"),
                    Alignment.Center,
                ) {
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = c.inverseFg, modifier = Modifier.size(20.dp))
                }
                DropdownMenu(menu, { menu = false }) {
                    for (status in statuses) DropdownMenuItem(
                        text = { Text(statusLabel(status)) }, onClick = { menu = false; onSendStatus(status) },
                        modifier = Modifier.testTag("send-status-" + TicketPatch.wire(status)),
                    )
                }
            }
        }
    }
}
