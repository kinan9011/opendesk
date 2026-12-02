package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.files.AttachmentPolicy
import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.MessageTime
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.OllieMark
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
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
 * One message in the thread (`TicketMessageCell.swift`): a card in the colour of who wrote it (the customer's on white, the team's
 * reply in soft blue, an internal note in cream with a dashed edge, Ollie's with a violet edge), the author's 30 dp mark, the
 * time and what became of the delivery, then the body (stored email HTML in the sandboxed view, or its text), a pill to show the
 * quoted text, its attachments, and Retry or Discard when it was not delivered.
 */
@Composable
fun MessageCard(message: Message, expanded: Boolean, images: ImageMode, original: String?, env: MessageEnv, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val x = OpendeskTheme.extras
    val note = message.isNote
    val team = !note && !message.isInbound
    val shape = RoundedCornerShape(OdRadius.Card)
    val fill = when { note -> x.note; team -> x.reply; else -> c.surface }
    val edge = when { note -> x.noteLine; team -> x.replyLine; else -> c.line }
    val violet = c.violet
    val edged = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).clip(shape).background(fill, shape)
        .then(if (note) Modifier.drawBehind { drawDashedEdge(edge, 14.dp.toPx()) } else Modifier.border(1.dp, edge, shape))
        .then(if (message.ai) Modifier.drawBehind { drawRect(violet, Offset.Zero, Size(3.dp.toPx(), size.height)) } else Modifier)
    Column(modifier.then(edged).padding(start = if (message.ai) 15.dp else 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp).testTag("message-${message.id}"), Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().tap(onClick = onToggle), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (message.ai) OllieMark(30.dp) else Avatar(message.authorName.ifEmpty { "?" }, size = 30.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(message.authorName, style = OdType.text(14f, FontWeight.SemiBold), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (note) TonePill(stringResource(R.string.tp_internal_note), Hue.Amber)
                    if (message.ai) TonePill(stringResource(R.string.tp_ollie), Hue.Violet)
                }
                Text(MessageTime.format(message.createdAt), style = OdType.mono(11.5f), color = c.fg3, maxLines = 1)
            }
            DeliveryGlyph(message)
        }
        if (message.to.isNotEmpty() && expanded) Text(stringResource(R.string.ticket_to, message.to.joinToString(", ")), style = OdType.text(12f), color = c.fg3)
        if (message.cc.isNotEmpty() && expanded) Text(stringResource(R.string.ticket_cc, message.cc.joinToString(", ")), style = OdType.text(12f), color = c.fg3)
        if (!expanded) {
            Text(HtmlText.toPlain(message.bodyHtml).ifEmpty { message.bodyText }.lines().firstOrNull().orEmpty(), style = OdType.callout, color = c.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            val html = original ?: message.bodyHtml
            if (html.isNotBlank()) {
                if (images == ImageMode.OwnOnly && EmailDocument.mayHoldRemoteContent(html)) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(OdRadius.Control)).background(c.sunken).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Text(stringResource(R.string.ticket_images_hidden), style = OdType.text(12f), color = c.fg3, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.ticket_load_images), style = OdType.text(13f, FontWeight.Medium), color = c.fg, modifier = Modifier.tap { env.onLoadImages(message.id) }.padding(4.dp).testTag("load-images-${message.id}"))
                    }
                }
                EmailWebView(html, images, env.apiOrigin, emailTheme(), env.http, env.onLink)
            } else if (message.bodyText.isNotBlank()) {
                Text(message.bodyText, style = OdType.body, color = c.fg)
            }
            if (message.hasQuoted && original == null) QuotedPill(stringResource(R.string.ticket_show_quoted), { env.onToggleOriginal(message) }, "show-quoted-${message.id}")
            if (original != null) QuotedPill(stringResource(R.string.ticket_hide_quoted), { env.onToggleOriginal(message) }, "hide-quoted-${message.id}")
        }
        for (a in message.attachments.filter { !it.inline }) AttachmentRow(a, env.onAttachment)
        if (env.meId != null && message.author.user?.id == env.meId && !message.isLocal && (note || env.canRetract(message))) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (note) TextAction(stringResource(R.string.action_edit), "edit-${message.id}") { env.onEditNote(message) }
                if (note) TextAction(stringResource(R.string.bulk_delete), "delete-${message.id}") { env.onDelete(message) }
                if (!note) TextAction(stringResource(R.string.action_take_back), "retract-${message.id}") { env.onRetract(message) }
            }
        }
        if (message.deliveryStatus == "failed") {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(OdRadius.Control)).background(Hue.Red.soft).padding(horizontal = 10.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = Hue.Red.text, modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.ticket_not_delivered), style = OdType.text(13f, FontWeight.Medium), color = Hue.Red.text, modifier = Modifier.weight(1f))
                TextAction(stringResource(R.string.action_retry), "retry-${message.id}") { env.onRetry(message) }
                if (message.isLocal) TextAction(stringResource(R.string.action_discard), "discard-${message.id}") { env.onDiscard(message) }
            }
        }
    }
}

/** The mark of what became of a message: a clock while it is sending, a red mark when it failed, a tick once the customer's mail server has it. */
@Composable
private fun DeliveryGlyph(message: Message) {
    val c = OpendeskTheme.colors
    when {
        message.deliveryStatus == "failed" -> Icon(Icons.Outlined.ErrorOutline, contentDescription = stringResource(R.string.ticket_not_delivered), tint = Hue.Red.solid, modifier = Modifier.size(16.dp))
        message.isLocal || message.deliveryStatus == "queued" || message.deliveryStatus == "sending" ->
            Icon(Icons.Outlined.Schedule, contentDescription = stringResource(R.string.tp_sending), tint = c.fg3, modifier = Modifier.size(16.dp))
        !message.isNote && !message.isInbound && (message.deliveryStatus == "sent" || message.deliveryStatus == "delivered") ->
            Icon(Icons.Outlined.CheckCircleOutline, contentDescription = stringResource(R.string.tp_delivered), tint = Hue.Green.solid, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun QuotedPill(text: String, onClick: () -> Unit, tag: String) {
    val c = OpendeskTheme.colors
    Box(Modifier.tap(onClick = onClick).testTag(tag).padding(vertical = 4.dp).height(24.dp).clip(RoundedCornerShape(50)).background(c.active).padding(horizontal = 10.dp), Alignment.Center) {
        Text(text, style = OdType.text(12.5f, FontWeight.Medium), color = c.fg2, maxLines = 1)
    }
}

@Composable
private fun TextAction(text: String, tag: String, onClick: () -> Unit) {
    Text(text, style = OdType.text(13f, FontWeight.Medium), color = OpendeskTheme.colors.fg2, modifier = Modifier.tap(onClick = onClick).padding(4.dp).testTag(tag))
}

/** The dashed edge of a note: a 1 dp rounded outline broken into short dashes. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDashedEdge(color: Color, radius: Float) {
    drawRoundRect(color, cornerRadius = CornerRadius(radius), style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
}

@Composable
fun AttachmentRow(a: Attachment, onClick: (Attachment) -> Unit) {
    val c = OpendeskTheme.colors
    val shape = RoundedCornerShape(OdRadius.Control)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.surface.copy(alpha = 0.7f), shape).border(1.dp, c.line, shape).tap { onClick(a) }.padding(horizontal = 10.dp, vertical = 8.dp).testTag("attachment-${a.id}"),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(if (a.isImage) Icons.Outlined.Image else Icons.Outlined.AttachFile, contentDescription = null, tint = c.fg3, modifier = Modifier.size(16.dp))
        Text(AttachmentPolicy.cleanFilename(a.filename), style = OdType.callout, color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(sizeText(a.sizeBytes), style = OdType.mono(11.5f), color = c.fg3)
    }
}

fun sizeText(bytes: Int): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}
