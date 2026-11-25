package de.swovo.opendesk.ui.ticket.email

import android.content.Context
import android.graphics.Color
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * The client of a message view. Nothing navigates inside the view: a tap the reader made ([hasGesture])
 * is judged by [LinkPolicy] and handed on; a navigation nobody asked for (a meta refresh, a script-less
 * redirect) is dropped. Every sub-resource goes through the [EmailImageFetcher], which answers all of
 * them, so the engine never opens a connection itself.
 */
class EmailWebViewClient(
    private val fetcher: EmailImageFetcher,
    private val onLink: (LinkAction) -> Unit,
    private val onHeight: (Int) -> Unit,
    private val onGone: () -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (request.hasGesture()) onLink(LinkPolicy.decide(request.url.toString()))
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse =
        fetcher.fetch(request.method, request.url.toString())

    override fun onPageFinished(view: WebView, url: String?) { onHeight(view.contentHeight) }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onGone()
        return true
    }
}

/** A message view with every restriction in place and no way to run script, reach files or open a window. */
fun createEmailWebView(context: Context, client: EmailWebViewClient): WebView = WebView(context).also { web ->
    EmailWebSettings.apply(web.settings)
    web.setBackgroundColor(Color.TRANSPARENT)
    web.isVerticalScrollBarEnabled = false
    web.isHorizontalScrollBarEnabled = false
    web.overScrollMode = android.view.View.OVER_SCROLL_NEVER
    // A long press on a link would offer the system's own "open" and "copy" menu, outside the link policy.
    web.setOnLongClickListener { true }
    web.webViewClient = client
}

/**
 * Stored email HTML in a sandboxed WebView: JavaScript off, no file or content access, remote images
 * held back until [images] says [ImageMode.All] for this message, links judged by [LinkPolicy]. The
 * view sizes itself to the document.
 */
@Composable
fun EmailWebView(
    html: String,
    images: ImageMode,
    apiOrigin: HttpUrl,
    theme: EmailTheme,
    http: OkHttpClient,
    onLink: (LinkAction) -> Unit,
    modifier: Modifier = Modifier,
    onGone: () -> Unit = {},
) {
    var height by remember { mutableIntStateOf(80) }
    val link by rememberUpdatedState(onLink)
    val gone by rememberUpdatedState(onGone)
    val policy = remember(apiOrigin, images) { EmailRequestPolicy(apiOrigin, images) }
    val document = remember(html, theme, images, apiOrigin) { EmailDocument.build(html, theme, images, apiOrigin) }
    AndroidView(
        modifier = modifier.fillMaxWidth().height(height.dp).testTag("email-view"),
        onRelease = { it.destroy() },
        factory = { context ->
            createEmailWebView(context, EmailWebViewClient(EmailImageFetcher(http, policy), { link(it) }, { if (it > 0) height = it }, { gone() }))
        },
        update = { web ->
            web.webViewClient = EmailWebViewClient(EmailImageFetcher(http, policy), { link(it) }, { if (it > 0) height = it }, { gone() })
            if (web.tag != document) {
                web.tag = document
                web.loadDataWithBaseURL(EmailDocument.origin(apiOrigin) + "/", document, "text/html", "utf-8", null)
            }
        },
    )
}
