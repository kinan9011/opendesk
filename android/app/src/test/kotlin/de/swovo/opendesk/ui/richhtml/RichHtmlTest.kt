package de.swovo.opendesk.ui.richhtml

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.EmailDocument
import de.swovo.opendesk.ui.ticket.email.EmailRequestPolicy
import de.swovo.opendesk.ui.ticket.email.ImageMode
import de.swovo.opendesk.ui.ticket.email.RemoteImageGate
import de.swovo.opendesk.ui.ticket.email.RequestVerdict
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RichHtmlTest {
    @get:Rule val rule = createComposeRule()
    private val api = "https://api.example.com".toHttpUrl()
    private val gate = RemoteImageGate()
    private fun env() = RichEnv(api, null, apiHttpClient(), gate, {}, {})

    @Test fun remoteImagesWaitForTheTapPerDocument() {
        val html = "<p>x</p><img src=\"https://tracker.example/p.png\">"
        rule.setContent { OpendeskTheme { androidx.compose.foundation.layout.Column { RichHtml(html, "kb:a1", env(), RichKind.Article); RichHtml(html, "kb:a2", env(), RichKind.Article) } } }
        rule.onNodeWithTag("load-images-kb:a1").assertIsDisplayed(); rule.onNodeWithTag("load-images-kb:a2").assertIsDisplayed()
        rule.onNodeWithTag("load-images-kb:a1").performClick()
        rule.waitForIdle()
        assertEquals(ImageMode.All, gate.mode("kb:a1")); assertEquals("another document stays held back", ImageMode.OwnOnly, gate.mode("kb:a2"))
        rule.onAllNodesWithTag("load-images-kb:a1").assertCountEquals(0); rule.onNodeWithTag("load-images-kb:a2").assertIsDisplayed()
    }

    @Test fun aDocumentWithNoRemoteContentOffersNoBanner() {
        rule.setContent { OpendeskTheme { RichHtml("<p>plain</p><img src=\"/v1/attachments/a1?exp=1&sig=s\">", "wiki:p1", env(), RichKind.Wiki) } }
        rule.onAllNodesWithTag("load-images-wiki:p1").assertCountEquals(0)
    }

    @Test fun theGateForgetsEveryDocumentWhenCleared() {
        gate.allow("kb:a1"); gate.allow("wiki:p1"); gate.clear()
        assertEquals(ImageMode.OwnOnly, gate.mode("kb:a1")); assertEquals(ImageMode.OwnOnly, gate.mode("wiki:p1"))
    }
}

class RichHtmlPolicyTest {
    private val api = "https://api.example.com".toHttpUrl()
    private fun verdict(url: String, images: ImageMode = ImageMode.All) = EmailRequestPolicy(api, images, isNonPublicHost = { it.startsWith("10.") || it == "localhost" }).decide("GET", url)

    @Test fun kbAndWikiPathsOnTheOwnOriginStayRefused() {
        for (path in listOf("/v1/kb/articles/a1", "/v1/wiki/pages/p1", "/v1/tickets/t1", "/v1/attachments/../tickets/t1", "/v1/wiki/pages/p1/export", "/_help/files/f1", "/v1/attachment/a1", "/", "/v1/collab/threads/t1", "/v1/me")) {
            assertEquals("refused: $path", RequestVerdict.Block, verdict("https://api.example.com$path", ImageMode.OwnOnly))
        }
    }

    @Test fun onlyTheDocumentedAttachmentPrefixesLoadWithoutTheTap() {
        assertTrue(verdict("https://api.example.com/v1/attachments/a1?exp=1&sig=s", ImageMode.OwnOnly) is RequestVerdict.Fetch)
        assertTrue(verdict("https://api.example.com/v1/collab/attachments/m1/0?exp=1&sig=s", ImageMode.OwnOnly) is RequestVerdict.Fetch)
        assertEquals("another origin", RequestVerdict.Block, verdict("https://other.example.com/v1/attachments/a1", ImageMode.OwnOnly))
        assertEquals("another port", RequestVerdict.Block, verdict("https://api.example.com:8443/v1/attachments/a1", ImageMode.OwnOnly))
        assertEquals("http", RequestVerdict.Block, verdict("http://api.example.com/v1/attachments/a1", ImageMode.OwnOnly))
    }

    @Test fun otherSitesLoadOnlyAfterTheTapAndOnlyOverHttpsToPublicHosts() {
        assertEquals(RequestVerdict.Block, verdict("https://cdn.example.org/i.png", ImageMode.OwnOnly))
        assertTrue(verdict("https://cdn.example.org/i.png") is RequestVerdict.Fetch)
        assertEquals(RequestVerdict.Block, verdict("http://cdn.example.org/i.png")); assertEquals(RequestVerdict.Block, verdict("https://10.0.0.5/i.png")); assertEquals(RequestVerdict.Block, verdict("https://localhost/i.png"))
        assertEquals(RequestVerdict.Block, verdict("https://u:p@cdn.example.org/i.png"))
    }
}

class RichHtmlDocumentTest {
    private val api = "https://api.example.com".toHttpUrl()
    private val theme = de.swovo.opendesk.ui.ticket.email.EmailTheme("#111111", "#2563eb", "#666666", false)

    @Test fun theDocumentIsTheEmailDocumentWithTheReadersRulesAfterTheBaseRules() {
        val doc = EmailDocument.build("<p>x</p>", theme, ImageMode.OwnOnly, api, ReaderCss.WIKI)
        assertTrue(doc.indexOf("Content-Security-Policy") < doc.indexOf("<style>")); assertTrue(doc.indexOf("blockquote{margin") < doc.indexOf("div[data-type=callout]"))
        assertEquals("the email document is unchanged without extra rules", EmailDocument.build("<p>x</p>", theme, ImageMode.OwnOnly, api), EmailDocument.build("<p>x</p>", theme, ImageMode.OwnOnly, api, ""))
    }

    @Test fun cspHasNoFrameOrScriptAndRemoteImagesOnlyAfterTheTap() {
        val held = EmailDocument.csp(ImageMode.OwnOnly, api)
        for (token in listOf("default-src 'none'", "script-src 'none'", "frame-src 'none'", "object-src 'none'", "connect-src 'none'", "form-action 'none'", "base-uri 'none'", "font-src 'none'")) assertTrue(token, token in held)
        assertTrue("img-src data: https://api.example.com;" in held); assertFalse("img-src data: https:;" in held); assertTrue("img-src data: https:;" in EmailDocument.csp(ImageMode.All, api))
    }

    @Test fun theReadersRulesFetchNothing() {
        for (css in listOf(ReaderCss.ARTICLE, ReaderCss.WIKI)) { assertFalse(css.contains("url(", true)); assertFalse(css.contains("@import", true)); assertFalse(css.contains("@font-face", true)) }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RichHtmlInterceptTest {
    private val context: android.app.Application = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private val links = mutableListOf<de.swovo.opendesk.ui.ticket.email.LinkAction>()
    private val kept = mutableListOf<String>()
    private val api = "https://api.example.com".toHttpUrl()
    private fun client(keep: Boolean) = de.swovo.opendesk.ui.ticket.email.EmailWebViewClient(
        de.swovo.opendesk.ui.ticket.email.EmailImageFetcher(apiHttpClient(), EmailRequestPolicy(api, ImageMode.OwnOnly)), { links += it }, {}, {}, { kept += it; keep },
    )
    private class Req(val target: String, val gesture: Boolean) : android.webkit.WebResourceRequest {
        override fun getUrl() = android.net.Uri.parse(target)
        override fun isForMainFrame() = true
        override fun isRedirect() = false
        override fun hasGesture() = gesture
        override fun getMethod() = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    @Test fun aLinkTheOwnerKeepsInsideTheAppNeverReachesTheLinkPolicy() {
        assertTrue(client(true).shouldOverrideUrlLoading(android.webkit.WebView(context), Req("https://api.example.com/wiki/p1", gesture = true)))
        assertEquals(listOf("https://api.example.com/wiki/p1"), kept); assertTrue(links.isEmpty())
    }

    @Test fun anyOtherLinkIsJudgedByTheLinkPolicyAndNeverLoadsInside() {
        assertTrue(client(false).shouldOverrideUrlLoading(android.webkit.WebView(context), Req("https://example.org/x", gesture = true)))
        assertEquals(1, links.size); assertTrue(links[0] is de.swovo.opendesk.ui.ticket.email.LinkAction.Tab)
        assertTrue(client(true).shouldOverrideUrlLoading(android.webkit.WebView(context), Req("https://api.example.com/wiki/p1", gesture = false))); assertEquals("a navigation nobody asked for is dropped", 1, kept.size)
    }
}
