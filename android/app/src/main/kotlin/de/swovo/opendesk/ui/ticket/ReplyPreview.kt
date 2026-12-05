package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.InkButton
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.EmailWebView
import de.swovo.opendesk.ui.ticket.email.ImageMode

/**
 * The email a reply sends, before it goes: [from] (the name and address, and where answers go when the provider cannot send as an alias), who it is
 * for, its subject and what the server made of it: the brand's layout, the reply filled, the signature of the chosen address or alias, and what is wrong
 * with its variables. [html] is the server's text and only ever drawn in the one sandboxed email view.
 */
class ReplyPreviewData(
    val from: ReplyingAs?,
    val to: String,
    val cc: List<String> = emptyList(),
    val bcc: List<String> = emptyList(),
    val subject: String = "",
    val html: String = "",
    val problems: List<String> = emptyList(),
)

@Composable
fun ReplyPreviewContent(preview: ReplyPreviewData, env: MessageEnv, onDone: () -> Unit) {
    val c = OpendeskTheme.colors
    Column(Modifier.fillMaxWidth().padding(24.dp).testTag("reply-preview"), Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.composer_preview_title), style = OdType.text(19f, FontWeight.SemiBold, -0.015f), color = c.fg, modifier = Modifier.semantics { heading() })
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(3.dp)) {
            preview.from?.let { f ->
                HeaderLine(stringResource(R.string.composer_preview_from), "${f.name} <${f.email}>", "preview-from")
                f.replyTo?.let { Text(stringResource(R.string.composer_replies_to, it), style = OdType.text(12f), color = c.fg3, modifier = Modifier.testTag("preview-replies-to")) }
            }
            if (preview.to.isNotBlank()) HeaderLine(stringResource(R.string.thread_to), preview.to, "preview-to")
            if (preview.cc.isNotEmpty()) HeaderLine(stringResource(R.string.thread_cc), preview.cc.joinToString(", "), "preview-cc")
            if (preview.bcc.isNotEmpty()) HeaderLine(stringResource(R.string.mail_compose_bcc), preview.bcc.joinToString(", "), "preview-bcc")
            if (preview.subject.isNotBlank()) HeaderLine(stringResource(R.string.thread_subject), preview.subject, "preview-subject")
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            if (preview.html.isNotBlank()) EmailWebView(preview.html, ImageMode.OwnOnly, env.apiOrigin, emailTheme(), env.http, env.onLink)
            if (preview.problems.isNotEmpty()) Text(stringResource(R.string.composer_preview_problems, preview.problems.joinToString(", ")), style = OdType.text(13f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.testTag("preview-problems"))
        }
        InkButton(stringResource(R.string.action_done), onDone, Modifier.fillMaxWidth(), tag = "preview-done")
    }
}

@Composable
private fun HeaderLine(label: String, value: String, tag: String) {
    val c = OpendeskTheme.colors
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(tag), Arrangement.spacedBy(8.dp), Alignment.Top) {
        Text(label, style = OdType.text(13f), color = c.fg3)
        Text(value, style = OdType.text(13f, FontWeight.Medium), color = c.fg, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}
