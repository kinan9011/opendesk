package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.AssistantRef
import de.swovo.opendesk.core.model.Folder
import de.swovo.opendesk.core.model.InboxScope
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.ticket.email.LinkPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeMarkdownTest {
    private fun spans(md: String) = (SafeMarkdown.parse(md).single() as MdBlock.Paragraph).spans

    @Test fun boldItalicCodeAndLinks() {
        val s = spans("a **b** *c* `d` [e](https://x.example/p)")
        assertEquals(MdSpan.Text("b", bold = true), s[1]); assertEquals(MdSpan.Text("c", italic = true), s[3]); assertEquals(MdSpan.Text("d", code = true), s[5])
        assertEquals(MdSpan.Link("e", "https://x.example/p"), s.last())
    }

    @Test fun aTableNeedsItsSeparatorLine() {
        val b = SafeMarkdown.parse("Before\n\n| Name | Open |\n| --- | :-: |\n| Ada | **3** |\n| Bo |\n\nAfter")
        assertEquals(3, b.size)
        val t = b[1] as MdBlock.Table
        assertEquals(listOf(MdSpan.Text("Name")), t.header[0])
        assertEquals(2, t.rows.size)
        assertEquals(listOf(MdSpan.Text("3", bold = true)), t.rows[0][1])
        assertEquals("a short row stays short", 1, t.rows[1].size)
        assertTrue(b[2] is MdBlock.Paragraph)
        // A bar line with no separator under it is only text.
        assertTrue(SafeMarkdown.parse("| a | b |\n| c | d |").single() is MdBlock.Paragraph)
    }

    @Test fun blocks() {
        val b = SafeMarkdown.parse("# Title\n\npara\n\n- one\n- two\n\n1. a\n2. b\n\n> quoted\n\n```\ncode <b>\nmore\n```")
        assertTrue(b[0] is MdBlock.Heading); assertTrue(b[1] is MdBlock.Paragraph); assertEquals(2, (b[2] as MdBlock.Bullets).items.size); assertEquals(2, (b[3] as MdBlock.Numbered).items.size)
        assertTrue(b[4] is MdBlock.Quote); assertEquals("code <b>\nmore", (b[5] as MdBlock.Code).text)
    }

    @Test fun htmlStaysLiteral() {
        val s = spans("<script>alert(1)</script> <img src=x onerror=1> &amp;")
        assertEquals("<script>alert(1)</script> <img src=x onerror=1> &amp;", s.filterIsInstance<MdSpan.Text>().joinToString("") { it.text })
    }

    @Test fun javascriptLinkRefusedAtTapTime() {
        val link = spans("[click](javascript:alert(1))").first() as MdSpan.Link
        assertEquals(LinkAction.Refuse, LinkPolicy.decide(link.target))
    }

    @Test fun userinfoLinkRefused() {
        assertEquals(LinkAction.Refuse, LinkPolicy.decide((spans("[x](https://user:pw@evil.example/)").single() as MdSpan.Link).target))
    }

    @Test fun mailtoSmugglingRefused() {
        val t = (spans("[x](mailto:a@b.co%3Fbcc=evil@y.co)").single() as MdSpan.Link).target
        assertEquals(LinkAction.Refuse, LinkPolicy.decide(t))
        assertEquals(LinkAction.Mail("a@b.co"), LinkPolicy.decide((spans("[x](mailto:a@b.co?bcc=evil@y.co)").single() as MdSpan.Link).target))
    }

    @Test fun imageBecomesAltTextAndNeverALink() {
        val s = spans("![tracking pixel](https://t.example/p.gif?x=1)")
        assertEquals("tracking pixel", (s.single() as MdSpan.Text).text); assertTrue(s.none { it is MdSpan.Link })
    }

    @Test fun unbalancedMarkersStayLiteral() {
        assertTrue(spans("a ** b `c [d](").filterIsInstance<MdSpan.Link>().isEmpty())
        assertTrue(spans("[broken](no end").all { it is MdSpan.Text })
    }

    @Test fun hostileInputIsLinear() {
        val t0 = System.nanoTime()
        SafeMarkdown.parse("[".repeat(60_000)); SafeMarkdown.parse("*".repeat(60_000)); SafeMarkdown.parse("[a](".repeat(15_000)); SafeMarkdown.parse("`".repeat(60_000)); SafeMarkdown.parse("- ".repeat(30_000))
        assertTrue("took ${(System.nanoTime() - t0) / 1_000_000} ms", (System.nanoTime() - t0) < 3_000_000_000L)
    }

    @Test fun sixteenAdversarialParagraphsStayFastAndEmphasisFollowsTheWordRules() {
        val line = ("[a" .repeat(2_000)) + "\n\n" + ("![a".repeat(1_300)) + "\n\n" + ("[a](b".repeat(800)) + "\n\n" + ("`a".repeat(2_000))
        val text = List(4) { line }.joinToString("\n\n")
        SafeMarkdown.parse(line) // warm up
        val t0 = System.nanoTime()
        SafeMarkdown.parse(text)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("took $ms ms", ms < 60)
        fun spans(t: String) = (SafeMarkdown.parse(t).single() as MdBlock.Paragraph).spans.filterIsInstance<MdSpan.Text>()
        // A closing underscore after a letter closes the emphasis; snake_case and 2*3*4 are plain text; a lone star does not italicise the rest.
        assertEquals(listOf("an " to false, "italic" to true, " word" to false), spans("an _italic_ word").map { it.text to it.italic })
        assertTrue(spans("snake_case_name and 2*3*4").none { it.italic })
        assertTrue(spans("5 *stars and more text").none { it.italic })
        assertTrue(spans("a * b * c").none { it.italic })
        assertEquals(listOf("one" to true), spans("*one*").map { it.text to it.italic })
    }

    @Test fun inputIsCutAtTheCap() {
        val out = SafeMarkdown.parse("x".repeat(SafeMarkdown.MAX_CHARS * 2))
        assertTrue(out.sumOf { (it as MdBlock.Paragraph).spans.sumOf { s -> (s as MdSpan.Text).text.length } } <= SafeMarkdown.MAX_CHARS)
    }
}

class AssistantRefsTest {
    private fun ref(kind: String, id: String) = RefTarget.of(AssistantRef(kind, id, "Label ../x"))

    @Test fun onlyValidIdsNavigate() {
        assertEquals(RefTarget.Ticket("t1"), ref("ticket", "t1")); assertEquals(RefTarget.None, ref("ticket", "../x")); assertEquals(RefTarget.None, ref("contact", "a/b"))
        assertEquals(RefTarget.Contact("c1"), ref("contact", "c1")); assertEquals(RefTarget.View("v1"), ref("view", "v1")); assertEquals(RefTarget.Article("a1"), ref("article", "a1")); assertEquals(RefTarget.WikiPage("p1"), ref("wiki_page", "p1")); assertEquals(RefTarget.None, ref("wiki_page", "../x"))
    }

    @Test fun externalGoesThroughLinkPolicy() {
        assertTrue(ref("external", "https://ok.example/p") is RefTarget.Web); assertEquals(RefTarget.None, ref("external", "javascript:alert(1)")); assertEquals(RefTarget.None, ref("external", "http://plain.example"))
    }

    @Test fun labelNeverBuildsAPath() {
        assertEquals(RefTarget.None, RefTarget.of(AssistantRef("ticket", "../../etc", "t1"))); assertEquals(RefTarget.Ticket("t1"), RefTarget.of(AssistantRef("ticket", "t1", "../../etc")))
    }

    @Test fun unknownKindsAndMembersGoNowhere() { assertEquals(RefTarget.None, ref("member", "u1")); assertEquals(RefTarget.None, ref("automation", "x")); assertEquals(RefTarget.None, ref("zzz", "x")) }
}

class AssistantContextTest {
    @Test fun neverCarriesFreeText() {
        val c = PageContext.of("inbox", folder = "my customer Ada's secret", viewId = "bad id", ticketId = "Refund for Ada Lovelace")
        assertNull(c.folder); assertNull(c.viewId); assertNull(c.ticketId); assertEquals("inbox", c.page)
        assertEquals("other", PageContext.of("pizza").page)
    }

    @Test fun inboxScopesGiveFoldersAndIdsOnly() {
        assertEquals("mine", PageContext.inbox(InboxScope.FolderOf(Folder.Mine)).folder); assertEquals("v1", PageContext.inbox(InboxScope.View("v1")).viewId)
        assertNull(PageContext.inbox(InboxScope.View("bad id")).viewId); assertEquals("t1", PageContext.ticket("t1").ticketId); assertNull(PageContext.ticket("t 1").ticketId)
    }

    @Test fun mailPagesAreOther() { assertEquals("other", PageContext.of("mail").page); assertEquals("other", PageContext.other().page) }
}
