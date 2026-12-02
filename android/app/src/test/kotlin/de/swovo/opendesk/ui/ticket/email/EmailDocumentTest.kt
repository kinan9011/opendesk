package de.swovo.opendesk.ui.ticket.email

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailDocumentTest {
    private val api = "https://api.opendesk.sh".toHttpUrl()
    private val theme = EmailTheme("#0a0a0a", "#2563eb", "#737373", false)

    @Test fun cspBlocksRemoteImagesByDefault() {
        val csp = EmailDocument.csp(ImageMode.OwnOnly, api)
        assertTrue(csp, "img-src data: https://api.opendesk.sh;" in csp)
        assertFalse("https:" in csp.substringAfter("img-src").substringBefore(";").trim().split(" "))
        for (directive in listOf("default-src 'none'", "script-src 'none'", "font-src 'none'", "frame-src 'none'", "connect-src 'none'", "form-action 'none'", "base-uri 'none'", "object-src 'none'", "media-src 'none'")) assertTrue(directive, directive in csp)
    }

    @Test fun cspAllowsHttpsImagesOnlyAfterTheTap() {
        val csp = EmailDocument.csp(ImageMode.All, api)
        assertTrue("img-src data: https:;" in csp)
        assertFalse("http:" in csp.replace("https:", ""))
        assertTrue("script-src 'none'" in csp)
    }

    @Test fun theOriginKeepsANonDefaultPort() {
        assertEquals("https://desk.acme.com:8443", EmailDocument.origin("https://desk.acme.com:8443/x".toHttpUrl()))
        assertEquals("https://desk.acme.com", EmailDocument.origin("https://desk.acme.com:443/x".toHttpUrl()))
    }

    @Test fun thePolicyComesFirstInTheHeadAndTheBodyFollows() {
        val doc = EmailDocument.build("<p>Hi</p><style>@import url(https://evil/x.css)</style>", theme, ImageMode.OwnOnly, api)
        assertTrue(doc.indexOf("Content-Security-Policy") < doc.indexOf("<style>"))
        assertTrue(doc.indexOf("Content-Security-Policy") < doc.indexOf("<p>Hi</p>"))
        assertTrue("""<meta name="referrer" content="no-referrer">""" in doc)
        assertTrue("color:#0a0a0a" in doc)
    }

    @Test fun remoteContentIsNoticedForTheBannerOnly() {
        assertTrue(EmailDocument.mayHoldRemoteContent("""<img src="https://t.example/p.gif">"""))
        assertTrue(EmailDocument.mayHoldRemoteContent("""<div style="background:url(https://x/y.png)">"""))
        assertTrue(EmailDocument.mayHoldRemoteContent("""<IMG SRC='//cdn/x.png'>"""))
        assertFalse(EmailDocument.mayHoldRemoteContent("<p>plain</p>"))
        assertFalse(EmailDocument.mayHoldRemoteContent("""<img src="data:image/png;base64,AAAA">"""))
    }
}
