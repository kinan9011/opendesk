package de.swovo.opendesk.ui.richhtml

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.support.DeepLink
import de.swovo.opendesk.core.support.InAppLinks
import de.swovo.opendesk.core.support.WikiReadable
import de.swovo.opendesk.ui.components.ChipButton
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.ticket.email.EmailDocument
import de.swovo.opendesk.ui.ticket.email.EmailWebView
import de.swovo.opendesk.ui.ticket.email.ImageMode
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.RemoteImageGate
import de.swovo.opendesk.ui.ticket.emailTheme
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/** What a stored document is, which picks its reader rules: an article or a changelog entry, a wiki page, or a comment. */
enum class RichKind { Article, Wiki, Comment }

/** What a document view needs from the app: the instance's origins, the one public-only HTTP client, the per-document image gate and where links go. */
class RichEnv(
    val apiOrigin: HttpUrl,
    val appOrigin: HttpUrl?,
    val http: OkHttpClient,
    val gate: RemoteImageGate,
    val onLink: (LinkAction) -> Unit,
    val onApp: (DeepLink) -> Unit,
)

/**
 * Stored HTML (a knowledge base article, a changelog entry, a wiki page, a comment) in the app's one sandboxed document view, the same host
 * as an email: JavaScript off, no file or content access, a CSP, every sub-resource answered by the app's own fetcher. Only the instance's
 * own attachment links load at once; other https images wait for the reader's tap, **per document** ([docId], for example `kb:<id>`). A link
 * to a page of the instance stays in the app; everything else is judged by the link policy.
 */
@Composable
fun RichHtml(html: String, docId: String, env: RichEnv, kind: RichKind, modifier: Modifier = Modifier, titles: Map<String, String> = emptyMap()) {
    val c = OpendeskTheme.colors
    val allowed by env.gate.allowed.collectAsState()
    val images = if (docId in allowed) ImageMode.All else ImageMode.OwnOnly
    val body = remember(html, kind, titles, env.apiOrigin) { if (kind == RichKind.Wiki) WikiReadable.readable(html, env.apiOrigin, titles) else html }
    val css = when (kind) { RichKind.Wiki -> ReaderCss.WIKI; RichKind.Article -> ReaderCss.ARTICLE; RichKind.Comment -> "" }
    Column(modifier.fillMaxWidth().testTag("rich-$docId"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (images == ImageMode.OwnOnly && EmailDocument.mayHoldRemoteContent(html)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(OdRadius.Control)).background(c.sunken).border(BorderStroke(1.dp, c.line), RoundedCornerShape(OdRadius.Control)).padding(start = 12.dp, end = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(stringResource(R.string.ticket_images_hidden), style = OdType.footnote, color = c.fg3, modifier = Modifier.weight(1f))
                ChipButton(stringResource(R.string.ticket_load_images), { env.gate.allow(docId) }, tag = "load-images-$docId")
            }
        }
        EmailWebView(
            html = body, images = images, apiOrigin = env.apiOrigin, theme = emailTheme(), http = env.http, onLink = env.onLink, extraCss = css,
            intercept = { url -> InAppLinks.decide(url, env.apiOrigin, env.appOrigin)?.also(env.onApp) != null },
        )
    }
}
