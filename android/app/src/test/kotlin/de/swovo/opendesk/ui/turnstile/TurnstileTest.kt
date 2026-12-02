package de.swovo.opendesk.ui.turnstile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnstileTest {
    @Test
    fun pageRendersTheSiteKeyAndPostsToTheBridge() {
        val html = Turnstile.page("0x4AAAAAAA_key-1")
        assertTrue(html.contains("sitekey:'0x4AAAAAAA_key-1'"))
        assertTrue(html.contains("odTurnstile.postMessage(t)"))
        assertTrue(html.contains("src=\"https://challenges.cloudflare.com/turnstile/v0/api.js"))
        // Only Cloudflare's script is loaded, and nothing is evaluated from a URL.
        assertEquals(1, Regex("<script src=").findAll(html).count())
        assertFalse(html.contains("eval("))
    }

    @Test
    fun siteKeyThatCouldBreakOutOfTheScriptIsRefused() {
        for (bad in listOf("", "a'b", "a\"b", "a</script>", "a b", "a;alert(1)", "x".repeat(101), "a\nb")) {
            assertThrows(IllegalArgumentException::class.java) { Turnstile.page(bad) }
        }
    }

    @Test
    fun originIsHttpsOnlyAndCanonical() {
        assertEquals("https://app.opendesk.sh", Turnstile.origin("https://App.Opendesk.sh/"))
        assertEquals("https://desk.example.com:8443", Turnstile.origin(" https://desk.example.com:8443 "))
        for (bad in listOf("http://app.opendesk.sh", "https://app.opendesk.sh/path", "https://a.b/?x=1", "https://user@a.b", "javascript:alert(1)", "https://", "app.opendesk.sh", "")) {
            assertThrows(IllegalArgumentException::class.java) { Turnstile.origin(bad) }
        }
    }

    @Test
    fun onlyATokenIsAToken() {
        assertEquals("0.abc_DEF-123", Turnstile.token("0.abc_DEF-123"))
        assertNull(Turnstile.token(Turnstile.ERROR_MESSAGE))
        assertNull(Turnstile.token(null))
        assertNull(Turnstile.token(""))
        assertNull(Turnstile.token("a b"))
        assertNull(Turnstile.token("<script>"))
        assertNull(Turnstile.token("x".repeat(2049)))
    }
}
