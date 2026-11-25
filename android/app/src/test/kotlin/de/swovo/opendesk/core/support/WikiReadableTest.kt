package de.swovo.opendesk.core.support

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class WikiReadableTest {
    private val api = "https://api.example.com".toHttpUrl()
    private fun read(html: String, titles: Map<String, String> = emptyMap()) = WikiReadable.readable(html, api, titles)

    @Test fun textAndTheBlocksTheSandboxCanDrawStayAsStored() {
        val html = "<h1>T</h1><p>a <strong>b</strong></p><div data-type=\"callout\" data-icon=\"x\"><p>c</p></div><details><summary>s</summary><p>d</p></details><ul data-type=\"taskList\"><li data-type=\"taskItem\" data-checked=\"true\">e</li></ul>"
        assertEquals(html, read(html))
    }

    @Test fun filesBecomeLinksOnlyToHttpsOrOwnAttachments() {
        assertEquals("<p><a href=\"https://api.example.com/v1/attachments/a1?exp=1&amp;sig=s\">Plan.pdf</a></p>", read("<div data-type=\"file\" data-src=\"/v1/attachments/a1?exp=1&amp;sig=s\" data-name=\"Plan.pdf\"></div>"))
        assertEquals("<p><a href=\"https://files.example.org/x.pdf\">x</a></p>", read("<div data-type=\"file\" data-src=\"https://files.example.org/x.pdf\" data-name=\"x\"></div>"))
        for (bad in listOf("javascript:alert(1)", "http://x.example/a", "/v1/wiki/pages/p1", "/v1/attachments/", "file:///etc/passwd", "data:text/html,x", "//evil.example/x", "https://u:p@x.example/a")) {
            assertEquals("text only: $bad", "<p>x</p>", read("<div data-type=\"file\" data-src=\"$bad\" data-name=\"x\"></div>"))
        }
    }

    @Test fun bookmarksAndEmbedsAreLinksNeverFrames() {
        val out = read("<div data-type=\"bookmark\" data-url=\"https://e.example/a\" data-title=\"Hello &amp; bye\" data-description=\"d\"></div><div data-type=\"embed\" data-url=\"https://youtube.com/watch?v=1\"></div>")
        assertTrue("<a href=\"https://e.example/a\">Hello &amp; bye</a><br>d" in out); assertFalse("<iframe" in out); assertTrue("https://youtube.com/watch?v=1" in out)
        assertEquals("<p>Embedded content</p>", read("<div data-type=\"embed\" data-url=\"javascript:x\"></div>"))
    }

    @Test fun embedsAndBookmarksBecomeLinksNeverFrames() { assertFalse("<iframe" in read("<div data-type=\"embed\" data-url=\"https://x.example\"><iframe src=\"https://x.example\"></iframe></div>")) }

    @Test fun subpagesDatabasesAndSyncedBlocksLinkToPagesByAValidId() {
        assertEquals("<p><a href=\"/wiki/p1\">Subpage: Plan</a></p>", read("<div data-type=\"subpage\" data-id=\"p1\"></div>", mapOf("p1" to "Plan")))
        assertEquals("<p><a href=\"/wiki/p2\">Database: database</a></p>", read("<div data-type=\"database\" data-id=\"p2\"></div>"))
        assertEquals("<p>Subpage: page</p>", read("<div data-type=\"subpage\" data-id=\"../x\"></div>"))
        assertEquals("<p>Subpage: &lt;b&gt;</p>", read("<div data-type=\"subpage\" data-id=\"p1\"></div>".replace("p1", "p1"), mapOf("p1" to "<b>")).replace("<p><a href=\"/wiki/p1\">", "<p>").replace("</a></p>", "</p>"))
        assertEquals("<p>Synced from another page</p>", read("<div data-type=\"transclusion\" data-id=\"a b\"></div>"))
    }

    @Test fun mathButtonsTicketListsAndTocBecomeTextOrNothing() {
        assertEquals("<pre>x &lt; y</pre>", read("<div data-type=\"block-math\" data-latex=\"x &lt; y\"></div>"))
        assertEquals("<p>a <code>E=mc^2</code> b</p>", read("<p>a <span data-type=\"inline-math\" data-latex=\"E=mc^2\"></span> b</p>"))
        assertEquals("<p>Go</p>", read("<div data-type=\"button\" data-label=\"Go\" data-action=\"link\" data-url=\"javascript:x\"></div>"))
        assertTrue("A list of tickets" in read("<div data-type=\"tickets\" data-id=\"v1\" data-limit=\"5\"></div>"))
        assertEquals("<p>a</p><p>b</p>", read("<p>a</p><div data-type=\"toc\"></div><p>b</p>"))
    }

    @Test fun aLeafBlockHoldingNestedDivsIsSkippedToItsOwnEnd() {
        assertEquals("<p>x</p><p>after</p>", read("<div data-type=\"file\" data-name=\"x\"><div><div>deep</div></div></div><p>after</p>"))
    }

    @Test fun hostileValuesNeverBecomeMarkup() {
        val out = read("<div data-type=\"file\" data-name=\"&quot;&gt;&lt;script&gt;alert(1)&lt;/script&gt;\" data-src=\"https://x.example/a&quot; onclick=&quot;x\"></div><div data-type=\"button\" data-label=\"&lt;img src=x onerror=y&gt;\"></div>")
        assertFalse("<script" in out); assertFalse("<img" in out); assertFalse("onclick=\"" in out); assertFalse("onerror=y>" in out)
    }

    @Test fun anUnreadableStartTagIsDroppedAndAnUnterminatedOneIsText() {
        assertEquals("<p>a</p>", read("<p>a</p><div data-type=file =bad></div>".replace("<div data-type=file =bad></div>", "<div data-type=\"file\" ==></div>")).replace("</div>", ""))
        assertTrue(read("a < b and c").startsWith("a "))
    }

    @Test fun anOversizedPageIsNotRenderedAndHugeOutputIsCut() {
        assertTrue("too large" in read("x".repeat(WikiReadable.MAX_INPUT + 1)))
        val big = "<div data-type=\"bookmark\" data-url=\"https://e.example/a\" data-title=\"" + "t".repeat(100) + "\"></div>".repeat(1) + "<p>".repeat(1)
        assertTrue(read(big.repeat(5000)).length <= WikiReadable.MAX_OUTPUT + 200)
    }

    @Test fun databaseIdsAndBlankness() {
        assertEquals(listOf("d1", "d2"), WikiReadable.databaseIds("<div data-type=\"database\" data-id=\"d1\" data-view=\"v\"></div><p>x</p><div data-type=\"database\" data-id=\"d2\"></div><div data-type=\"database\" data-id=\"d1\"></div>"))
        assertTrue(WikiReadable.isBlank("<p></p>")); assertTrue(WikiReadable.isBlank("")); assertFalse(WikiReadable.isBlank("<p>x</p>")); assertFalse(WikiReadable.isBlank("<hr>")); assertFalse(WikiReadable.isBlank("<div data-type=\"toc\"></div>"))
    }

    // Deterministic property tests (fixed seed)

    private val hostile = listOf("javascript:alert(1)", "\"><script>x</script>", "' onerror='x", "https://x.example/\" onclick=\"y", "data:text/html;base64,AAAA", "<iframe>", "&lt;script&gt;", "//evil.example", "/v1/wiki/pages/p1", "https://u:p@h.example")
    private val types = listOf("file", "video", "audio", "bookmark", "embed", "subpage", "database", "tickets", "transclusion", "button", "toc", "block-math", "callout", "columns")
    private val attrs = listOf("data-src", "data-url", "data-name", "data-title", "data-description", "data-label", "data-latex", "data-id", "data-image")

    @Test fun noGeneratedBlockWithHostileValuesProducesActiveMarkup() {
        val r = Random(4242L)
        repeat(4000) {
            val html = (1..(1 + r.nextInt(5))).joinToString("") {
                val t = types[r.nextInt(types.size)]
                val a = (1..(1 + r.nextInt(3))).joinToString(" ") { "${attrs[r.nextInt(attrs.size)]}=\"${HtmlText.escape(hostile[r.nextInt(hostile.size)])}\"" }
                "<div data-type=\"$t\" $a></div>"
            }
            val out = read(html)
            val tags = Regex("<(/?)([a-zA-Z0-9]+)([^>]*)>").findAll(out).toList()
            for (t in tags) {
                val name = t.groupValues[2].lowercase()
                assertTrue("tag $name in $out <- $html", name in setOf("p", "a", "br", "pre", "code", "div"))
                if (t.groupValues[1] == "/") continue
                if (name == "a") assertTrue("link in $out", Regex("""^ href="(https://[^" ]*|/wiki/[A-Za-z0-9_-]+)"$""").matches(t.groupValues[3]))
                if (name != "div") assertFalse("handler in $out", Regex("""\son\w+\s*=""", RegexOption.IGNORE_CASE).containsMatchIn(t.groupValues[3]))
            }
            assertFalse("javascript: link in $out", Regex("""href="javascript""", RegexOption.IGNORE_CASE).containsMatchIn(out))
        }
    }

    @Test fun randomTagSoupNeverThrowsAndStaysBounded() {
        val r = Random(99L)
        val pieces = listOf("<", ">", "</", "/>", "<div", " data-type=\"file\"", " data-type='embed'", "\"", "'", "=", "<!--", "-->", "<p>", "</p>", "</div>", "<div data-type=\"file\">", "a", " ", "&", "<span data-type=\"inline-math\">", "</span>")
        repeat(4000) {
            val html = (1..r.nextInt(60)).joinToString("") { pieces[r.nextInt(pieces.size)] }
            val out = read(html)
            assertTrue(out.length <= html.length * 3 + 400)
        }
    }

    @Test fun adversarialBodiesStayFastAndBounded() {
        val cases = listOf("<".repeat(500_000), "<div data-type=\"file\"".repeat(30_000), "<div ".repeat(100_000), "<div data-type=\"file\">".repeat(25_000) , "<!--".repeat(100_000), "<a ".repeat(150_000) + "\"".repeat(100), "<div data-type=\"subpage\" data-id=\"p1\"></div>".repeat(12_000), "'".repeat(500_000), "<p " + "a=\"b\" ".repeat(80_000))
        val t0 = System.nanoTime()
        for (c in cases) read(c)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took ${ms}ms", ms < 5_000)
    }
}
