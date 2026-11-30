package de.swovo.opendesk.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainTextTest {
    @Test fun table() {
        assertEquals("", PlainText.clean(null))
        assertEquals("a b", PlainText.clean("a\n\n b\t"))
        assertEquals("abc", PlainText.clean("a\u202Eb\u200Bc"))
        assertEquals("<script>alert(1)</script>", PlainText.clean("<script>alert(1)</script>"))
        assertEquals("a b c", PlainText.clean("\u0000a\u0007b\u2066 c\u2069"))
        assertEquals("no soft hyphen", PlainText.clean("no\u00AD soft\uFEFF hyphen"))
    }

    @Test fun boundedWithAnEllipsis() {
        val out = PlainText.clean("x".repeat(1000), 20)
        assertEquals(21, out.length)
        assertTrue(out.endsWith("…"))
        assertEquals("short", PlainText.clean("short", 20))
    }

    @Test fun adversarialInputStaysFastAndBounded() {
        val start = System.nanoTime()
        val hostile = "‮".repeat(5_000_000) + "tail"
        val out = PlainText.clean(hostile)
        assertTrue("a million overrides are looked at only up to a bound", System.nanoTime() - start < 1_000_000_000L)
        assertTrue(out.length <= PlainText.DEFAULT_MAX + 1)
        assertTrue(PlainText.clean("a ".repeat(2_000_000)).length <= PlainText.DEFAULT_MAX + 1)
    }

    @Test fun linesAreKeyValueAndBounded() {
        val lines = PlainText.lines(mapOf("k‮" to "v".repeat(500)) + (1..30).associate { "a$it" to "b" }, maxLines = 5)
        assertEquals(5, lines.size)
        assertTrue(lines.first().startsWith("k: v"))
        assertTrue(lines.first().length < 260)
    }
}

class OutboundUrlTest {
    @Test fun table() {
        assertNotNull(OutboundUrl.check("https://hooks.example.com/in"))
        assertNotNull(OutboundUrl.check("  HTTPS://hooks.example.com:8443/a?b=c  "))
        for (bad in listOf("", "http://example.com", "ftp://example.com", "https://user@example.com", "https://user:pw@example.com/", "javascript:alert(1)", "https://exa mple.com", "https://example.com/\u0000", "//example.com", "example.com", "https://" + "a".repeat(2100) + ".com")) {
            assertNull("refused: ${bad.take(30)}", OutboundUrl.check(bad))
        }
    }

    @Test fun theRefusalLineIsFixedText() {
        assertEquals("That address was refused. Use a public https address.", OutboundUrl.REFUSED)
    }
}
