package de.swovo.opendesk.ui.ticket.email

import android.app.Application
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.core.net.apiHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EmailWebViewTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val links = mutableListOf<LinkAction>()
    private var gone = 0
    private val fetcher = EmailImageFetcher(apiHttpClient(), EmailRequestPolicy("https://api.opendesk.sh".toHttpUrl(), ImageMode.OwnOnly))
    private val client = EmailWebViewClient(fetcher, { links += it }, {}, { gone++ }, baseUrl = "https://api.opendesk.sh/", document = { "<p>hello</p>" })

    private class Req(val target: String, val gesture: Boolean, val main: Boolean = true) : WebResourceRequest {
        override fun getUrl() = android.net.Uri.parse(target)
        override fun isForMainFrame() = main
        override fun isRedirect() = false
        override fun hasGesture() = gesture
        override fun getMethod() = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    @Test fun javascriptAndFileAccessAreOffOnTheRealView() {
        val web = createEmailWebView(context, client)
        val s = web.settings
        assertFalse(s.javaScriptEnabled); assertFalse(s.javaScriptCanOpenWindowsAutomatically); assertFalse(s.supportMultipleWindows())
        assertFalse(s.allowFileAccess); assertFalse(s.allowContentAccess); assertFalse(s.domStorageEnabled)
        assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, s.mixedContentMode); assertEquals(WebSettings.LOAD_NO_CACHE, s.cacheMode)
        assertFalse(s.builtInZoomControls)
    }

    @Test fun aTapOnALinkIsJudgedAndNeverLoadsInside() {
        val web = WebView(context)
        assertTrue(client.shouldOverrideUrlLoading(web, Req("https://example.com/x", gesture = true)))
        assertEquals(1, links.size); assertTrue(links[0] is LinkAction.Tab)
    }

    @Test fun navigationNeverLoadsInsideTheWebView() {
        val web = WebView(context)
        // A meta refresh or any navigation the reader did not make is dropped, whatever it points at.
        assertTrue(client.shouldOverrideUrlLoading(web, Req("https://example.com/x", gesture = false)))
        assertEquals(0, links.size)
        assertTrue(client.shouldOverrideUrlLoading(web, Req("javascript:alert(1)", gesture = true)))
        assertEquals(listOf<LinkAction>(LinkAction.Refuse), links)
    }

    @Test fun everySubresourceIsAnsweredByTheFetcher() {
        val web = WebView(context)
        val script = client.shouldInterceptRequest(web, Req("https://evil.example/x.js", gesture = false))!!
        assertEquals(403, script.statusCode)
        assertEquals(403, client.shouldInterceptRequest(web, Req("file:///etc/passwd", gesture = false))!!.statusCode)
    }

    @Test fun theDocumentItselfIsNeverAnsweredWithTheFetchersEmpty403() {
        val web = WebView(context)
        // The data document is the engine's to render: no response of ours, no network.
        assertEquals(null, client.shouldInterceptRequest(web, Req("data:text/html;charset=utf-8,%3Cp%3Ehi", gesture = false)))
        assertEquals(null, client.shouldInterceptRequest(web, Req("about:blank", gesture = false)))
        // A reload or restore asks for the base address: that is this same document, served from memory.
        val page = client.shouldInterceptRequest(web, Req("https://api.opendesk.sh/", gesture = false))!!
        assertEquals(200, page.statusCode); assertEquals("text/html", page.mimeType)
        assertEquals("<p>hello</p>", page.data.readBytes().toString(Charsets.UTF_8))
        // Any other page is still blocked, and so is a sub-resource under the base address.
        assertEquals(403, client.shouldInterceptRequest(web, Req("https://api.opendesk.sh/v1/tickets", gesture = false))!!.statusCode)
        assertEquals(403, client.shouldInterceptRequest(web, Req("https://api.opendesk.sh/", gesture = false, main = false))!!.statusCode)
    }

    @Test fun renderProcessGoneShowsAPlaceholder() {
        val detail = object : RenderProcessGoneDetail() {
            override fun didCrash() = true
            override fun rendererPriorityAtExit() = 0
        }
        assertTrue(client.onRenderProcessGone(WebView(context), detail))
        assertEquals(1, gone)
    }

    @Test fun theLongPressMenuIsOff() {
        val web = createEmailWebView(context, client)
        val listener = org.robolectric.Shadows.shadowOf(web as android.view.View).onLongClickListener
        assertTrue("a listener consumes the long press, so the system's link menu never opens", listener != null && listener.onLongClick(web))
    }
}
