package de.swovo.opendesk.core.support

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InAppLinksTest {
    private val api = "https://api.example.com".toHttpUrl()
    private val app = "https://app.example.com".toHttpUrl()
    private fun d(url: String) = InAppLinks.decide(url, api, app)

    @Test fun routesOfTheAppOnTheInstancesOwnOriginsStayInTheApp() {
        assertEquals(DeepLink.Wiki("p1", null), d("https://api.example.com/wiki/p1"))
        assertEquals(DeepLink.Wiki("p1", null), d("https://app.example.com/wiki/p1?comment=t1#b1"))
        assertEquals(DeepLink.Pages("p2", null), d("https://app.example.com/pages/p2"))
        assertEquals(DeepLink.Article("a1"), d("https://app.example.com/kb/articles/a1"))
        assertEquals(DeepLink.Contact("c1"), d("https://app.example.com/contacts/c1"))
        assertEquals(DeepLink.Company("k1"), d("https://app.example.com/companies/k1"))
    }

    @Test fun anythingElseIsLeftToTheLinkPolicy() {
        assertNull(d("https://evil.example.com/wiki/p1")); assertNull(d("http://app.example.com/wiki/p1")); assertNull(d("https://app.example.com:8443/wiki/p1"))
        assertNull(d("https://u:p@app.example.com/wiki/p1")); assertNull(d("https://app.example.com/wiki/..%2fx")); assertNull(d("https://app.example.com/wiki/a b"))
        assertNull("a ticket route is not one of ours", d("https://app.example.com/inbox/mine/t1")); assertNull(d("javascript:alert(1)")); assertNull(d("/wiki/p1"))
        assertNull(d("https://app.example.com/wiki/" + "a".repeat(65)))
    }

    @Test fun aDotSegmentNeverBecomesAnId() {
        assertEquals("the URL parser resolves it first, so it is the knowledge base home and never a page called ..", DeepLink.Kb, d("https://app.example.com/wiki/../kb"))
        for (u in listOf("https://api.example.com/wiki/%2e%2e", "https://api.example.com/wiki/%2e")) assertNull("never a page id: $u", (d(u) as? DeepLink.Wiki)?.id)
        assertNull(d("https://api.example.com/wiki/a%2f..%2fb"))
    }
}
