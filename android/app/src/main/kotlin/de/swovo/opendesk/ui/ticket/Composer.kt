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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.TextSnippet
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.SharedDraft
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
    val onSend: (solve: Boolean) -> Unit = {},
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
)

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
    sendAndSolve: Boolean,
    callbacks: ComposerCallbacks,
    modifier: Modifier = Modifier,
    /** The From line a reply goes out as (null for a chat with no email to send, or when nothing is known yet). */
    replyingAs: ReplyingAs? = null,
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
                if (state.kind == MessageKind.Reply && replyingAs != null) ReplyingAsRow(replyingAs, callbacks.onPickFrom)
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
                    if (state.text.contains("{{")) ToolIcon(Icons.Outlined.Preview, stringResource(R.string.composer_preview), callbacks.onPreview, "composer-preview")
                    Box(Modifier.weight(1f))
                    SendCapsule(
                        label = stringResource(if (note) R.string.composer_add_note else R.string.composer_send), enabled = state.canSend, busy = state.sending,
                        solveLabel = if (sendAndSolve && !note) stringResource(R.string.composer_send_solve) else null,
                        onSend = { callbacks.onSend(false) }, onSendSolve = { callbacks.onSend(true) },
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

/**
 * The ink send capsule: Send (or Add note), and "Send and solve" beside it for a reply, the two halves of one capsule. Nothing
 * is sent while it is empty, still uploading, or on its way.
 */
@Composable
private fun SendCapsule(label: String, enabled: Boolean, busy: Boolean, solveLabel: String?, onSend: () -> Unit, onSendSolve: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(Modifier.height(40.dp).clip(RoundedCornerShape(50)).background(if (enabled) c.inverse else c.inverse.copy(alpha = 0.35f)), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.height(40.dp).tap(enabled = enabled && !busy, onClick = onSend).padding(start = 16.dp, end = if (solveLabel == null) 16.dp else 12.dp).testTag("composer-send"), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (busy) Busy(color = c.inverseFg) else Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, tint = c.inverseFg, modifier = Modifier.size(16.dp))
            Text(label, style = OdType.text(14f, FontWeight.SemiBold), color = c.inverseFg, maxLines = 1)
        }
        if (solveLabel != null) {
            Box(Modifier.width(1.dp).height(18.dp).background(c.inverseFg.copy(alpha = 0.3f)))
            Box(Modifier.height(40.dp).tap(enabled = enabled && !busy, onClick = onSendSolve).padding(start = 12.dp, end = 16.dp).testTag("composer-send-solve"), Alignment.Center) {
                Text(solveLabel, style = OdType.text(14f, FontWeight.Medium), color = c.inverseFg, maxLines = 1)
            }
        }
    }
}
