package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.TextFormat
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.support.ComposerSuggestions
import de.swovo.opendesk.core.support.MentionToken
import de.swovo.opendesk.core.support.RichSpan
import de.swovo.opendesk.core.support.RichText
import de.swovo.opendesk.core.support.SpanKind
import de.swovo.opendesk.core.support.VariableToken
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
import de.swovo.opendesk.core.model.WhatsAppWindow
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
    /** A mark or a list was tapped for the selection (start, end; equal for a caret). */
    val onFormat: (SpanKind, Int, Int) -> Unit = { _, _, _ -> },
    /** A link was entered for the selection; true when it was applied, false when the address is refused (the row stays open with the reason). */
    val onLink: (Int, Int, String) -> Boolean = { _, _, _ -> true },
    val onUnlink: (Int, Int) -> Unit = { _, _ -> },
    /** A variable or a teammate was chosen from the list that `{{` or `@` opened. */
    val onInsertVariable: (VariableToken, String) -> Unit = { _, _ -> },
    val onInsertMention: (MentionToken, Member) -> Unit = { _, _ -> },
    /** The caret moved without typing. */
    val onCaretMoved: () -> Unit = {},
    /** "Send later" was chosen in the send menu: open the time sheet. */
    val onSendLater: () -> Unit = {},
    /** The WhatsApp bar's "Send template" was tapped: open the template sheet. */
    val onTemplates: () -> Unit = {},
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
    /** The ticket's variables and what each is for this ticket (`{{` lists them in a reply). */
    variables: Map<String, String> = emptyMap(),
    /** The workspace's members (`@` lists the ones who can be mentioned in a note). */
    members: List<Member> = emptyList(),
    /** A reply on this ticket can be scheduled: the send menu offers "Send later" (never for a note). */
    canSchedule: Boolean = false,
    /** A WhatsApp ticket's window: outside it only a template can go out, so the free-form send is off. Null on any other ticket. */
    whatsapp: WhatsAppBarUi? = null,
    /** Why Send is off when the text cannot go as written (a limit of the channel); null when nothing blocks it. */
    sendBlock: String? = null,
) {
    val c = OpendeskTheme.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(state.open) { if (state.open) runCatching { focus.requestFocus() } }
    val note = state.kind == MessageKind.Note
    val shape = RoundedCornerShape(22.dp)
    // The field keeps its own selection; the store's text wins whenever it changed the text itself (a list ended, an insertion, AI text).
    var field by remember { mutableStateOf(TextFieldValue(state.text, TextRange(state.text.length))) }
    LaunchedEffect(state.text, state.spans, state.caret) {
        if (field.text != state.text) field = TextFieldValue(state.text, TextRange((state.caret ?: state.text.length).coerceIn(0, state.text.length)))
    }
    var formatOpen by remember { mutableStateOf(false) }
    var linkRange by remember { mutableStateOf<TextRange?>(null) }
    // `{{` and `@` open a list while the caret is at the end of what was typed; Escape, a tap away or leaving the token closes it.
    val token = field.selection.takeIf { it.collapsed }?.let { ComposerSuggestions.token(field.text, it.start, state.kind) }
    var dismissed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(token != null) { if (token == null) dismissed = null }
    val variableChoices = (token as? VariableToken)?.let { ComposerSuggestions.variables(variables, it.query) }.orEmpty()
    val memberChoices = (token as? MentionToken)?.let { ComposerSuggestions.members(members, it.query) }.orEmpty()
    val listOpen = token != null && dismissed != token.start && (variableChoices.isNotEmpty() || memberChoices.isNotEmpty())
    var focused by remember { mutableStateOf(false) }
    val transformation = remember(state.spans, c.fg3, c.info) { RichTransformation(state.spans, c.fg3, c.info) }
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
                if (state.kind == MessageKind.Reply && whatsapp != null) WhatsAppStrip(whatsapp, callbacks.onTemplates)
                if (state.kind == MessageKind.Reply && recipients != null) RecipientsBlock(state, recipients, callbacks)
                if (state.kind == MessageKind.Reply && replyingAs != null) ReplyingAsRow(replyingAs, callbacks.onPickFrom)
                if (state.kind == MessageKind.Reply && answers != null) AnswersGoToRow(answers, callbacks.onReplyTo)
                val hint = stringResource(if (note) R.string.composer_note_hint else R.string.composer_reply_hint)
                Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp)) {
                    if (field.text.isEmpty()) Text(hint, style = OdType.text(15.5f), color = c.fg3)
                    BasicTextField(
                        value = field,
                        onValueChange = { v ->
                            val before = field
                            field = v
                            if (v.text != before.text) callbacks.onText(v.text) else if (v.selection != before.selection) callbacks.onCaretMoved()
                        },
                        minLines = 2, maxLines = 8, visualTransformation = transformation,
                        textStyle = OdType.text(15.5f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint }.trackTyping()
                            .onPreviewKeyEvent { e -> if (listOpen && e.key == Key.Escape && e.type == KeyEventType.KeyDown) { dismissed = token?.start; true } else false }
                            // Leaving the field closes the list (a tap away, or the Escape the screen turns into a blur).
                            .onFocusChanged { s -> if (focused && !s.isFocused && listOpen) dismissed = token?.start; focused = s.isFocused }
                            .testTag("composer-field"),
                    )
                }
                if (listOpen && token is VariableToken) SuggestionList(stringResource(R.string.composer_variables_title)) {
                    for (v in variableChoices) VariableRow(v.key, v.value) { callbacks.onInsertVariable(token, v.key) }
                }
                if (listOpen && token is MentionToken) SuggestionList(stringResource(R.string.composer_mentions_title)) {
                    for (m in memberChoices) MemberRow(m) { callbacks.onInsertMention(token, m) }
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
                sendBlock?.let { Text(it, style = OdType.text(13f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("composer-send-block")) }
                if (formatOpen) FormatRow(
                    active = RichText.active(state.spans, field.selection.min, field.selection.max, state.pending), linkOpen = linkRange != null,
                    onFormat = { kind -> callbacks.onFormat(kind, field.selection.min, field.selection.max) },
                    onLink = {
                        val sel = field.selection
                        if (SpanKind.Link in RichText.active(state.spans, sel.min, sel.max, emptyMap())) { linkRange = null; callbacks.onUnlink(sel.min, sel.max) }
                        else linkRange = if (linkRange == null) TextRange(sel.min, sel.max) else null
                    },
                )
                linkRange?.let { range ->
                    LinkRow(
                        onAdd = { url -> callbacks.onLink(range.min, range.max, url).also { if (it) { linkRange = null; runCatching { focus.requestFocus() } } } },
                        onClose = { linkRange = null; runCatching { focus.requestFocus() } },
                    )
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                    // The tools scroll when the bar is narrow, so the send capsule is always in reach.
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                        ToolIcon(Icons.Outlined.AttachFile, stringResource(R.string.composer_attach), callbacks.onAttach, "composer-attach")
                        ToolIcon(Icons.Outlined.TextSnippet, stringResource(R.string.composer_saved_replies), callbacks.onSavedReplies, "composer-saved-replies")
                        ToolIcon(Icons.Outlined.TextFormat, stringResource(R.string.composer_format), { formatOpen = !formatOpen; if (!formatOpen) linkRange = null }, "composer-format")
                        if (state.kind == MessageKind.Reply && state.text.isNotBlank()) ToolIcon(Icons.Outlined.Preview, stringResource(R.string.composer_preview), callbacks.onPreview, "composer-preview")
                    }
                    // A WhatsApp reply outside the window cannot go as free-form text; a note always can (it never reaches the customer).
                    val windowShut = !note && whatsapp != null && whatsapp.mode != WhatsAppWindow.Mode.Open
                    SendCapsule(
                        label = stringResource(if (note) R.string.composer_add_note else R.string.composer_send), enabled = state.canSend && sendBlock == null && !windowShut, busy = state.sending,
                        statuses = if (note) emptyList() else statuses, later = canSchedule && !note,
                        onSend = { callbacks.onSend(null) }, onSendStatus = callbacks.onSend, onSendLater = callbacks.onSendLater,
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

/**
 * The text as the field draws it: marks, links and mentions styled, and a bullet or number before each list line. The typed text is untouched;
 * the offsets are mapped so the caret and selection stay on the typed characters.
 */
private class RichTransformation(private val spans: List<RichSpan>, private val markerColor: Color, private val accent: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val clean = RichText.normalize(text.text, spans)
        val markers = RichText.prefixes(text.text, clean)
        val map = RichText.markerMapping(markers)
        val shown = StringBuilder(text.length + markers.sumOf { it.text.length })
        var at = 0
        for (m in markers) { shown.append(text.text, at, m.start).append(m.text); at = m.start }
        shown.append(text.text, at, text.length)
        val styles = ArrayList<AnnotatedString.Range<SpanStyle>>()
        for (sp in clean) {
            val style = when (sp.kind) {
                SpanKind.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                SpanKind.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                SpanKind.Underline -> SpanStyle(textDecoration = TextDecoration.Underline)
                SpanKind.Link -> SpanStyle(color = accent, textDecoration = TextDecoration.Underline)
                SpanKind.Mention -> SpanStyle(color = accent, fontWeight = FontWeight.Medium)
                else -> null
            } ?: continue
            styles += AnnotatedString.Range(style, map.toTransformed(sp.start), map.toTransformed(sp.end))
        }
        for (m in markers) { val end = map.toTransformed(m.start); styles += AnnotatedString.Range(SpanStyle(color = markerColor), end - m.text.length, end) }
        return TransformedText(AnnotatedString(shown.toString(), styles), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = map.toTransformed(offset)
            override fun transformedToOriginal(offset: Int) = map.toOriginal(offset).coerceIn(0, text.length)
        })
    }
}

/** Bold, italic, underline, link and the two lists, each a 44 dp button named for TalkBack and marked selected while the selection has it. */
@Composable
private fun FormatRow(active: Set<SpanKind>, linkOpen: Boolean, onFormat: (SpanKind) -> Unit, onLink: () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("composer-format-row"), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        FormatButton(Icons.Outlined.FormatBold, stringResource(R.string.composer_bold), SpanKind.Bold in active, { onFormat(SpanKind.Bold) }, "format-bold")
        FormatButton(Icons.Outlined.FormatItalic, stringResource(R.string.composer_italic), SpanKind.Italic in active, { onFormat(SpanKind.Italic) }, "format-italic")
        FormatButton(Icons.Outlined.FormatUnderlined, stringResource(R.string.composer_underline), SpanKind.Underline in active, { onFormat(SpanKind.Underline) }, "format-underline")
        FormatButton(Icons.Outlined.Link, stringResource(R.string.composer_link), SpanKind.Link in active || linkOpen, onLink, "format-link")
        FormatButton(Icons.Outlined.FormatListBulleted, stringResource(R.string.composer_bulleted), SpanKind.Bullet in active, { onFormat(SpanKind.Bullet) }, "format-bullet")
        FormatButton(Icons.Outlined.FormatListNumbered, stringResource(R.string.composer_numbered), SpanKind.Numbered in active, { onFormat(SpanKind.Numbered) }, "format-numbered")
    }
}

@Composable
private fun FormatButton(icon: ImageVector, description: String, on: Boolean, onClick: () -> Unit, tag: String) {
    val c = OpendeskTheme.colors
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(if (on) c.active else Color.Transparent).tap(onClick = onClick)
            .semantics { contentDescription = description; selected = on }.testTag(tag),
        Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = if (on) c.fg else c.fg2, modifier = Modifier.size(20.dp)) }
}

/**
 * The address of a link, asked for in a line of its own (the pattern of the "Answers go to" row): Done or Add link applies it to the selection the
 * row was opened for, and an address the store refuses stays here with the reason. Escape closes it.
 */
@Composable
private fun LinkRow(onAdd: (String) -> Boolean, onClose: () -> Unit) {
    val c = OpendeskTheme.colors
    var url by remember { mutableStateOf("") }
    var refused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val label = stringResource(R.string.composer_link_hint)
    fun commit() { if (!onAdd(url)) refused = true }
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        Row(Modifier.fillMaxWidth().height(36.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Box(Modifier.weight(1f), Alignment.CenterStart) {
                if (url.isEmpty()) Text(label, style = OdType.text(13.5f), color = c.fg3)
                BasicTextField(
                    value = url, onValueChange = { url = it; refused = false }, singleLine = true,
                    textStyle = OdType.text(13.5f).copy(color = c.fg), cursorBrush = SolidColor(c.fg),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { commit() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label }
                        .onPreviewKeyEvent { e -> if (e.key == Key.Escape && e.type == KeyEventType.KeyDown) { onClose(); true } else false }.testTag("link-input"),
                )
            }
            ActionChip(stringResource(R.string.composer_link_add), { commit() }, tag = "link-add")
        }
        if (refused) Text(stringResource(R.string.composer_link_refused), style = OdType.text(12f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.testTag("link-error"))
    }
}

/** The list `{{` or `@` opens, between the field and the tools: a short column that scrolls, announced to TalkBack when it appears. */
@Composable
private fun SuggestionList(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(12.dp)).background(OpendeskTheme.colors.hover).verticalScroll(rememberScrollState())
            .semantics { paneTitle = title; liveRegion = LiveRegionMode.Polite }.testTag("suggestions"),
        content = content,
    )
}

/** `{{ contact.name }}` and what it is for this ticket. */
@Composable
private fun VariableRow(key: String, value: String, onPick: () -> Unit) {
    val c = OpendeskTheme.colors
    val tag = "{{ $key }}"
    val insert = stringResource(R.string.composer_insert_variable, tag)
    Row(
        Modifier.fillMaxWidth().tap(role = Role.Button, onClick = onPick).semantics(mergeDescendants = true) { contentDescription = insert; if (value.isNotBlank()) stateDescription = value }
            .padding(horizontal = 12.dp, vertical = 4.dp).testTag("suggest-variable-$key"),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Text(tag, style = OdType.mono(13f), color = c.fg, maxLines = 1)
        Text(value, style = OdType.text(12.5f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** A teammate: the name, and the address beside it. */
@Composable
private fun MemberRow(member: Member, onPick: () -> Unit) {
    val c = OpendeskTheme.colors
    val mention = stringResource(R.string.composer_mention_person, member.user.name)
    Row(
        Modifier.fillMaxWidth().tap(role = Role.Button, onClick = onPick).semantics(mergeDescendants = true) { contentDescription = mention }
            .padding(horizontal = 12.dp, vertical = 4.dp).testTag("suggest-member-${member.id}"),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Text(member.user.name, style = OdType.text(14f, FontWeight.Medium), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(member.user.email.orEmpty(), style = OdType.text(12.5f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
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
private fun SendCapsule(label: String, enabled: Boolean, busy: Boolean, statuses: List<TicketStatus>, later: Boolean, onSend: () -> Unit, onSendStatus: (TicketStatus) -> Unit, onSendLater: () -> Unit) {
    val c = OpendeskTheme.colors
    var menu by remember { mutableStateOf(false) }
    val describe = stringResource(R.string.composer_send_status)
    val menuOffered = statuses.isNotEmpty() || later
    val laterWords = stringResource(R.string.composer_send_later)
    Row(Modifier.height(40.dp).clip(RoundedCornerShape(50)).background(if (enabled) c.inverse else c.inverse.copy(alpha = 0.35f)), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.height(40.dp).tap(enabled = enabled && !busy, onClick = onSend).padding(start = 16.dp, end = if (!menuOffered) 16.dp else 12.dp).testTag("composer-send"), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (busy) Busy(color = c.inverseFg) else Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, tint = c.inverseFg, modifier = Modifier.size(16.dp))
            Text(label, style = OdType.text(14f, FontWeight.SemiBold), color = c.inverseFg, maxLines = 1)
        }
        if (menuOffered) {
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
                    if (later) DropdownMenuItem(
                        text = { Text(laterWords) }, onClick = { menu = false; onSendLater() },
                        modifier = Modifier.semantics { contentDescription = laterWords }.testTag("send-later"),
                    )
                }
            }
        }
    }
}

/** A WhatsApp ticket's window above the bar: open with the time left, or closed with the way to a template, or the number is not connected. */
@Composable
private fun WhatsAppStrip(w: WhatsAppBarUi, onTemplates: () -> Unit) {
    val c = OpendeskTheme.colors
    val minutes = ((w.closesAtMs ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0) / 60_000
    val text = when (w.mode) {
        WhatsAppWindow.Mode.Open -> stringResource(R.string.wa_open, if (minutes >= 60) stringResource(R.string.wa_left_hours, (minutes / 60).toInt()) else stringResource(R.string.wa_left_minutes, minutes.toInt()))
        WhatsAppWindow.Mode.Closed -> stringResource(R.string.wa_closed)
        WhatsAppWindow.Mode.Disconnected -> stringResource(R.string.wa_disconnected)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(text, style = OdType.text(13f, FontWeight.Medium), color = if (w.mode == WhatsAppWindow.Mode.Open) c.fg3 else c.dangerFg, modifier = Modifier.weight(1f).testTag("whatsapp-window"))
        if (w.mode == WhatsAppWindow.Mode.Closed) ActionChip(stringResource(R.string.wa_template), onTemplates, tag = "whatsapp-template")
    }
}
