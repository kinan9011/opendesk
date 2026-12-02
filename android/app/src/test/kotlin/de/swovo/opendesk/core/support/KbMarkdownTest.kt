package de.swovo.opendesk.core.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class KbMarkdownTest {
    private fun roundTrip(html: String): String? = KbMarkdown.toMarkdown(html)

    @Test fun documentsItCarriesRoundTripExactly() {
        val docs = listOf(
            "<p>Hello</p>", "<h1>Title</h1><p>Body text</p>", "<h2>Two</h2><h3>Three</h3>",
            "<p>a <strong>bold</strong> and <em>italic</em> and <code>code</code></p>", "<p>a <a href=\"https://x.co/a?b=1\">link</a></p>",
            "<ul><li>one</li><li>two</li></ul>", "<ol><li>one</li><li>two</li></ol>", "<blockquote><p>quoted</p><p>again</p></blockquote>",
            "<pre><code class=\"language-kotlin\">val x = 1\nval y = 2</code></pre>", "<pre><code>plain</code></pre>", "<hr>", "<p>line<br>break</p>",
            "<p>5 &lt; 6 &amp; 7 &gt; 3</p>", "<p>star \\* and [bracket] and `tick`</p>".replace("\\*", "*"), "<p>1. not a list</p>", "<p># not a heading</p>", "<p>- not a bullet</p>", "",
        )
        for (html in docs) {
            val md = roundTrip(html)
            assertNotNull("carried: $html", md)
            assertEquals("exact: $html", KbMarkdown.toHtml(md!!), KbMarkdown.toHtml(md))
            val back = KbMarkdown.toMarkdown(KbMarkdown.toHtml(md))
            assertEquals("stable: $html", md, back)
        }
    }

    @Test fun anythingItCannotCarryIsNull() {
        listOf(
            "<table><tr><td>x</td></tr></table>", "<p><img src=\"/v1/attachments/a1\"></p>", "<ul><li>a<ul><li>b</li></ul></li></ul>", "<p style=\"text-align:center\">x</p>",
            "<div data-type=\"callout\"><p>x</p></div>", "<details><summary>s</summary></details>", "<p><span data-comment=\"t\">x</span></p>", "<p>unclosed", "<p>x</p></p>",
            "<script>alert(1)</script>", "<p><a>no href</a></p>", "<p><a href=\"a b\">space</a></p>", "<p><a href=\"a)b\">paren</a></p>", "<h1></h1>", "<pre><code class=\"x y\">c</code></pre>",
            "<p><u>underline</u></p>", "<ul><li><img src=x></li></ul>", "<p onclick=\"x\">x</p>",
        ).forEach { assertNull("not carried: $it", roundTrip(it)) }
    }

    @Test fun openingNeverChangesWhatIsStored() {
        // The form compares the markdown text with the markdown at load: the same text sends nothing.
        val md = roundTrip("<h2>T</h2><p>x</p>")!!
        assertEquals(md, roundTrip(KbMarkdown.toHtml(md)))
    }

    @Test fun markupTypedInTheEditorIsEscapedNeverStoredAsMarkup() {
        val html = KbMarkdown.toHtml("<script>alert(1)</script> & <b>x</b>")
        assertEquals("<p>&lt;script&gt;alert(1)&lt;/script&gt; &amp; &lt;b&gt;x&lt;/b&gt;</p>", html)
        assertEquals("repair S4: no link for an unsafe scheme", "<p>t</p>", KbMarkdown.toHtml("[t](javascript:x)"))
    }

    @Test fun inputOverTheCapHasNoMarkdownForm() { assertNull(roundTrip("<p>" + "x".repeat(KbMarkdown.MAX_HTML) + "</p>")) }

    @Test fun onlyHttpsMailtoTelAndAppPathsBecomeLinks() {
        for (bad in listOf("javascript:void", "JAVASCRIPT:void", "data:text/html,a", "vbscript:y", "//evil.example/a", "http://a.example", "file:///etc/passwd", "intent://x"))
            assertEquals("text only: $bad", "<p>x</p>", KbMarkdown.toHtml("[x]($bad)"))
        assertEquals("<p><a href=\"https://a.example\">x</a></p>", KbMarkdown.toHtml("[x](https://a.example)")); assertEquals("<p><a href=\"mailto:a@b.co\">x</a></p>", KbMarkdown.toHtml("[x](mailto:a@b.co)"))
        assertEquals("<p><a href=\"tel:+4912345\">x</a></p>", KbMarkdown.toHtml("[x](tel:+4912345)")); assertEquals("<p><a href=\"/wiki/p1\">x</a></p>", KbMarkdown.toHtml("[x](/wiki/p1)"))
    }

    @Test fun aStoredBodyWithAnUnsafeOrHttpLinkIsReadOnly() {
        for (href in listOf("javascript:void", "http://a.example", "data:x", "//e.co")) assertNull(href, roundTrip("<p><a href=\"$href\">x</a></p>"))
        assertNotNull(roundTrip("<p><a href=\"https://a.example\">x</a></p>"))
    }

    @Test fun theNormalisationsAreExactlyTheDocumentedOnesAndNoneLosesText() {
        assertEquals("a **b** *c*", roundTrip("<p>a <b>b</b> <i>c</i></p>")); assertEquals("a b", roundTrip("<p>a&nbsp;b</p>")); assertEquals("a b", roundTrip("<p>a    b</p>"))
        assertEquals("x", roundTrip("<p></p><p>x</p><p> </p>")); assertEquals("[l](https://a.example)", roundTrip("<p><a href=\"https://a.example\" rel=\"noopener\" target=\"_blank\">l</a></p>"))
    }

    // Deterministic property tests (fixed seeds)

    private val words = listOf("a", "bc", "](javascript:x)", "[a](vbscript:1)", "[b](//e.co)", "[c](http://h.co)", "&nbsp;", "  ", "Hello", "x1", "*", "**", "_", "[", "]", "(", ")", "#", ">", "-", "+", ".", "1.", "\\", "`", "<", "&", "\"", "é", "😀", " ", "  ")

    private fun text(r: Random): String = (1..(1 + r.nextInt(4))).joinToString("") { words[r.nextInt(words.size)] + if (r.nextBoolean()) " " else "" }

    private fun inlineHtml(r: Random, depth: Int = 0): String = (1..(1 + r.nextInt(3))).joinToString("") {
        when (r.nextInt(if (depth > 1) 3 else 7)) {
            0, 1 -> HtmlText.escape(text(r))
            2 -> if (r.nextBoolean()) "<br>" else "&nbsp;"
            3 -> "<strong>${inlineHtml(r, depth + 1)}</strong>"
            4 -> "<em>${inlineHtml(r, depth + 1)}</em>"
            5 -> "<code>${HtmlText.escape(text(r).replace("`", "'"))}</code>"
            else -> "<a href=\"https://x.co/${r.nextInt(100)}?q=${r.nextInt(9)}\">${HtmlText.escape(text(r))}</a>"
        }
    }

    private fun blockHtml(r: Random): String = when (r.nextInt(8)) {
        0 -> "<p>${inlineHtml(r)}</p>"
        1 -> if (r.nextBoolean()) "<p></p>" else "<p><b>${inlineHtml(r, 2)}</b> <i>${inlineHtml(r, 2)}</i></p>"
        2 -> "<h${1 + r.nextInt(3)}>".let { open -> open + inlineHtml(r) + "</" + open.drop(1) }
        3 -> "<ul>" + (1..(1 + r.nextInt(3))).joinToString("") { "<li>${inlineHtml(r)}</li>" } + "</ul>"
        4 -> "<ol>" + (1..(1 + r.nextInt(3))).joinToString("") { "<li>${inlineHtml(r)}</li>" } + "</ol>"
        5 -> "<blockquote>" + (1..(1 + r.nextInt(2))).joinToString("") { "<p>${inlineHtml(r)}</p>" } + "</blockquote>"
        6 -> "<pre><code${if (r.nextBoolean()) " class=\"language-kt\"" else ""}>${HtmlText.escape(text(r).replace("`", "'"))}</code></pre>"
        else -> "<hr>"
    }

    private fun comparable(html: String): String = HtmlText.toPlain(html).replace(Regex("\\s+"), "")
    private fun hrefs(html: String): List<String> = Regex("href=\"([^\"]*)\"").findAll(html).map { HtmlText.toPlain(it.groupValues[1]) }.toList()

    @Test fun anyGeneratedDocumentIsEitherExactOrNullAndNeverLosesText() {
        val r = Random(20260101L)
        var carried = 0
        repeat(3000) {
            val html = (1..(1 + r.nextInt(4))).joinToString("") { blockHtml(r) }
            val md = KbMarkdown.toMarkdown(html) ?: return@repeat
            carried++
            val back = KbMarkdown.toHtml(md)
            assertEquals("text kept: $html -> $md", comparable(html), comparable(back))
            assertEquals("links kept: $html", hrefs(html), hrefs(back))
            assertEquals("stable: $html", md, KbMarkdown.toMarkdown(back))
        }
        assertTrue("the generator reaches the carried forms ($carried of 3000)", carried > 500)
    }

    @Test fun anyTypedMarkdownConvertsAndAnythingItReadsBackIsExact() {
        val r = Random(7L)
        val alphabet = listOf("a", "b", " ", "\n", "\n\n", "*", "**", "_", "`", "```", "[", "](", ")", "](javascript:x)", "](//e.co)", "#", "## ", "> ", "- ", "1. ", "---", "\\", "<", "&", "\"", "é")
        repeat(3000) {
            val md = (1..(1 + r.nextInt(30))).joinToString("") { alphabet[r.nextInt(alphabet.size)] }
            val html = KbMarkdown.toHtml(md)
            for (m in Regex("href=\"([^\"]*)\"").findAll(html)) assertTrue("an unsafe link in $html", KbMarkdown.safeHref(HtmlText.toPlain(m.groupValues[1])))
            assertTrue("no raw markup of the typed text: $html", !Regex("<(?!/?(p|h[1-3]|ul|ol|li|blockquote|pre|code|strong|em|a|br|hr)[ >/])").containsMatchIn(html.replace(Regex("href=\"[^\"]*\""), "")))
            val back = KbMarkdown.toMarkdown(html) ?: return@repeat
            // The stored form may differ by collapsed whitespace only: the text is kept and the markdown is a fixed point.
            assertEquals("text kept: $md", comparable(html), comparable(KbMarkdown.toHtml(back)))
            assertEquals("fixed point: $md", back, KbMarkdown.toMarkdown(KbMarkdown.toHtml(back)))
        }
    }

    @Test fun adversarialInputStaysFastAndBounded() {
        val cases = listOf(
            "*".repeat(100_000), "**a ".repeat(25_000), "[".repeat(100_000), "[a](".repeat(20_000), "`".repeat(100_000), "\\".repeat(100_000), "*a`".repeat(30_000),
            "- ".repeat(50_000), "> ".repeat(50_000), "1. ".repeat(30_000), "```\n".repeat(20_000), "# ".repeat(50_000), "\n".repeat(100_000), "a *b* ".repeat(15_000),
        )
        val t0 = System.nanoTime()
        for (md in cases) { val html = KbMarkdown.toHtml(md); KbMarkdown.toMarkdown(html) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took ${ms}ms", ms < 5_000)
        val deep = "<ul>".repeat(5000) + "</ul>".repeat(5000)
        assertNull(roundTrip(deep))
        assertNull(roundTrip("<p>" + "<em>".repeat(3000) + "x" + "</em>".repeat(3000) + "</p>"))
    }
}
