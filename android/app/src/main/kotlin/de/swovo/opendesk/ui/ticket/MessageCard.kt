package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.files.AttachmentPolicy
import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.MessageTime
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Radius
import de.swovo.opendesk.ui.ticket.email.EmailDocument
import de.swovo.opendesk.ui.ticket.email.EmailTheme
import de.swovo.opendesk.ui.ticket.email.EmailWebView
import de.swovo.opendesk.ui.ticket.email.ImageMode
import de.swovo.opendesk.ui.ticket.email.LinkAction
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/** What a message card needs from outside: where our own files live, the HTTP client for them, and what to do with a tap. */
class MessageEnv(
    val apiOrigin: HttpUrl,
    val http: OkHttpClient,
    val onLink: (LinkAction) -> Unit,
    val onLoadImages: (messageId: String) -> Unit,
    val onAttachment: (Attachment) -> Unit,
    val onRetry: (Message) -> Unit,
    val onDiscard: (Message) -> Unit,
    val onToggleOriginal: (Message) -> Unit,
    val meId: String? = null,
    val canRetract: (Message) -> Boolean = { false },
    val onEditNote: (Message) -> Unit = {},
    val onDelete: (Message) -> Unit = {},
    val onRetract: (Message) -> Unit = {},
)

fun Color.cssHex(): String = "#%06x".format(toArgb6())
private fun Color.toArgb6(): Int = ((red * 255 + 0.5f).toInt() shl 16) or ((green * 255 + 0.5f).toInt() shl 8) or (blue * 255 + 0.5f).toInt()

@Composable
fun emailTheme(): EmailTheme {
    val c = OpendeskTheme.colors
    val dark = c.fg.red > 0.5f
    return EmailTheme(fg = c.fg.cssHex(), link = if (dark) "#93c5fd" else "#2563eb", quote = c.fg3.cssHex(), dark = dark)
}

/**
 * One message in the thread: who and when, the body (stored email HTML in the sandboxed view, or its text), a banner to
 * load remote images for this message, its attachments, and Retry or Discard when it was not delivered.
 */
@Composable
fun MessageCard(message: Message, expanded: Boolean, images: ImageMode, original: String?, env: MessageEnv, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val note = message.isNote
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .background(if (note) c.warn.copy(alpha = 0.08f) else c.surface, RoundedCornerShape(Radius.Control))
            .padding(12.dp).testTag("message-${message.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message.authorName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (note) Pill(stringResource(R.string.ticket_note), Tone.Warn)
            if (message.ai) Pill("Ollie", Tone.Violet)
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            Text(MessageTime.format(message.createdAt), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        }
        if (message.to.isNotEmpty() && expanded) Text(stringResource(R.string.ticket_to, message.to.joinToString(", ")), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        if (message.cc.isNotEmpty() && expanded) Text(stringResource(R.string.ticket_cc, message.cc.joinToString(", ")), style = MaterialTheme.typography.labelSmall, color = c.fg3)
        if (!expanded) {
            Text(HtmlText.toPlain(message.bodyHtml).ifEmpty { message.bodyText }.lines().firstOrNull().orEmpty(), style = MaterialTheme.typography.bodyMedium, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            val html = original ?: message.bodyHtml
            if (html.isNotBlank()) {
                if (images == ImageMode.OwnOnly && EmailDocument.mayHoldRemoteContent(html)) {
                    Row(Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(Radius.Small)).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(stringResource(R.string.ticket_images_hidden), style = MaterialTheme.typography.labelSmall, color = c.fg3, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.ticket_load_images), style = MaterialTheme.typography.labelMedium, color = c.fg, modifier = Modifier.clickable { env.onLoadImages(message.id) }.padding(4.dp).testTag("load-images-${message.id}"))
                    }
                }
                EmailWebView(html, images, env.apiOrigin, emailTheme(), env.http, env.onLink)
            } else if (message.bodyText.isNotBlank()) {
                Text(message.bodyText, style = MaterialTheme.typography.bodyMedium)
            }
            if (message.hasQuoted && original == null) Text(stringResource(R.string.ticket_show_quoted), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.clickable { env.onToggleOriginal(message) }.padding(vertical = 4.dp).testTag("show-quoted-${message.id}"))
            if (original != null) Text(stringResource(R.string.ticket_hide_quoted), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.clickable { env.onToggleOriginal(message) }.padding(vertical = 4.dp))
        }
        for (a in message.attachments.filter { !it.inline }) AttachmentRow(a, env.onAttachment)
        if (env.meId != null && message.author.user?.id == env.meId && !message.isLocal && (note || env.canRetract(message))) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (note) Text(stringResource(R.string.action_edit), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.clickable { env.onEditNote(message) }.padding(4.dp).testTag("edit-${message.id}"))
                if (note) Text(stringResource(R.string.bulk_delete), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.clickable { env.onDelete(message) }.padding(4.dp).testTag("delete-${message.id}"))
                if (!note) Text(stringResource(R.string.action_take_back), style = MaterialTheme.typography.labelMedium, color = c.fg3, modifier = Modifier.clickable { env.onRetract(message) }.padding(4.dp).testTag("retract-${message.id}"))
            }
        }
        if (message.deliveryStatus == "failed") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ticket_not_delivered), style = MaterialTheme.typography.labelMedium, color = c.dangerFg)
                Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.labelMedium, modifier = Modifier.clickable { env.onRetry(message) }.padding(4.dp).testTag("retry-${message.id}"))
                if (message.isLocal) Text(stringResource(R.string.action_discard), style = MaterialTheme.typography.labelMedium, modifier = Modifier.clickable { env.onDiscard(message) }.padding(4.dp).testTag("discard-${message.id}"))
            }
        }
    }
}

@Composable
fun AttachmentRow(a: Attachment, onClick: (Attachment) -> Unit) {
    val c = OpendeskTheme.colors
    Row(
        Modifier.fillMaxWidth().background(c.sunken, RoundedCornerShape(Radius.Small)).clickable { onClick(a) }.padding(horizontal = 10.dp, vertical = 8.dp).testTag("attachment-${a.id}"),
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Text(AttachmentPolicy.cleanFilename(a.filename), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(sizeText(a.sizeBytes), style = MaterialTheme.typography.labelSmall, color = c.fg3)
    }
}

fun sizeText(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}
