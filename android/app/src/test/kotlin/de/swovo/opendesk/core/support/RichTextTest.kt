package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.support.SpanKind.Bold
import de.swovo.opendesk.core.support.SpanKind.Bullet
import de.swovo.opendesk.core.support.SpanKind.Italic
import de.swovo.opendesk.core.support.SpanKind.Link
import de.swovo.opendesk.core.support.SpanKind.Mention
import de.swovo.opendesk.core.support.SpanKind.Numbered
import de.swovo.opendesk.core.support.SpanKind.Underline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RichTextTest {
    private val uuid = "0b1f6d2e-3c4a-4d5e-8f60-7a8b9c0d1e2f"

    private fun s(start: Int, end: Int, kind: SpanKind, value: String = "") = RichSpan(start, end, kind, value)

    /** The list kind of each line: what a person sees as bullets, numbers or none. */
    private fun kinds(text: String, spans: List<RichSpan>) = RichText.lines(text, spans).map { it.list }

    // MARK: HTML, one mark at a time

    @Test fun noSpansIsExactlyThePlainParagraphs() {
        for (t in listOf("Hello", "a\nb", "a\n\nb", "\n\nHi <b> & \"q\" 'x'\n", "  spaced \n \nnext", "", "   ")) assertEquals(t, HtmlText.fromPlain(t), RichText.toHtml(t, emptyList()))
    }

    @Test fun boldItalicAndUnderlineEachHaveTheirTag() {
        assertEquals("<p>a <strong>bold</strong> b</p>", RichText.toHtml("a bold b", listOf(s(2, 6, Bold))))
        assertEquals("<p>a <em>it</em> b</p>", RichText.toHtml("a it b", listOf(s(2, 4, Italic))))
        assertEquals("<p>a <u>un</u> b</p>", RichText.toHtml("a un b", listOf(s(2, 4, Underline))))
    }

    @Test fun aLinkIsAnAnchorWithItsAddressOnly() {
        assertEquals("<p>see <a href=\"https://example.com/a?x=1&amp;y=2\">this</a></p>", RichText.toHtml("see this", listOf(s(4, 8, Link, "https://example.com/a?x=1&y=2"))))
    }

    @Test fun bulletedLinesAreOneListAndNumberedLinesAnother() {
        assertEquals("<ul><li>one</li><li>two</li></ul>", RichText.toHtml("one\ntwo", listOf(s(0, 7, Bullet))))
        assertEquals("<ol><li>one</li><li>two</li></ol>", RichText.toHtml("one\ntwo", listOf(s(0, 7, Numbered))))
    }

    @Test fun textAroundAListStaysInParagraphs() {
        assertEquals("<p>intro</p><ul><li>a</li><li>b</li></ul><p>outro</p>", RichText.toHtml("intro\na\nb\noutro", listOf(s(6, 9, Bullet))))
    }

    @Test fun twoKindsOfListNextToEachOtherAreTwoLists() {
        assertEquals("<ul><li>a</li></ul><ol><li>b</li></ol>", RichText.toHtml("a\nb", listOf(s(0, 1, Bullet), s(2, 3, Numbered))))
    }

    @Test fun anEmptyLineInsideAListDoesNotMakeAnEmptyItem() {
        assertEquals("<ul><li>a</li><li>b</li></ul>", RichText.toHtml("a\n\nb", listOf(s(0, 4, Bullet))))
    }

    @Test fun marksInsideAListItemStayInsideIt() {
        assertEquals("<ul><li>x <strong>y</strong></li></ul>", RichText.toHtml("x y", listOf(s(0, 3, Bullet), s(2, 3, Bold))))
    }

    // MARK: nesting and overlap

    @Test fun nestedMarksNestTheirTags() {
        assertEquals("<p><strong>a<em>b</em>c</strong></p>", RichText.toHtml("abc", listOf(s(0, 3, Bold), s(1, 2, Italic))))
    }

    @Test fun overlappingMarksNeverCrossTheirTags() {
        // Bold over [0,3) and italic over [2,5).
        val html = RichText.toHtml("abcde", listOf(s(0, 3, Bold), s(2, 5, Italic)))
        assertEquals("<p><strong>ab<em>c</em></strong><em>de</em></p>", html)
        assertBalanced(html)
    }

    @Test fun aLinkWithMarksOverlappingInsideIsBalanced() {
        val html = RichText.toHtml("go here now", listOf(s(0, 11, Link, "https://a.b"), s(3, 7, Bold), s(5, 9, Italic), s(6, 11, Underline)))
        assertBalanced(html)
        assertEquals("go here now", HtmlText.toPlain(html))
    }

    private fun assertBalanced(html: String) {
        val stack = ArrayDeque<String>()
        for (m in Regex("<(/?)([a-z]+)[^>]*>").findAll(html)) {
            val name = m.groupValues[2]
            if (name == "br") continue
            if (m.groupValues[1].isEmpty()) stack.addLast(name) else assertEquals("crossed tag in $html", stack.removeLastOrNull(), name)
        }
        assertTrue("unclosed tag in $html", stack.isEmpty())
    }

    // MARK: escaping and refused schemes

    @Test fun textAndLinkLabelsAreEscaped() {
        val text = "<img src=x onerror=1> & <b>"
        assertEquals("<p><strong>&lt;img src=x onerror=1&gt;</strong> &amp; <a href=\"https://a.b/\">&lt;b&gt;</a></p>", RichText.toHtml(text, listOf(s(0, 21, Bold), s(24, 27, Link, "https://a.b/"))))
    }

    @Test fun anAddressWithAQuoteCannotBreakOutOfTheAttribute() {
        assertEquals("<p>x</p>", RichText.toHtml("x", listOf(s(0, 1, Link, "https://a.b/\" onclick=\"1"))))
    }

    @Test fun onlyHttpsHttpAndMailtoLinksAreKept() {
        assertEquals("https://example.com", RichText.safeHref("https://example.com"))
        assertEquals("http://example.com/a", RichText.safeHref("http://example.com/a"))
        assertEquals("mailto:bo@example.com", RichText.safeHref("mailto:bo@example.com"))
        assertEquals("https://example.com", RichText.safeHref("  HTTPS://example.com  "))
        for (bad in listOf("javascript:alert(1)", "JaVaScRiPt:alert(1)", "data:text/html;base64,AAAA", "ftp://example.com", "tel:+123", "file:///etc/passwd", "vbscript:x", "//example.com", "", "   ", "https://", "https://a b.com", "https://a.com/\u0000", "https://a.com/\n", "https://a.com/\"", "https://a.com/<"))
            assertNull("refused: $bad", RichText.safeHref(bad))
    }

    @Test fun aBareDomainBecomesHttps() {
        assertEquals("https://example.com/path", RichText.safeHref("example.com/path"))
        assertEquals("https://www.example.com", RichText.safeHref("www.example.com"))
        assertNull(RichText.safeHref("not a link"))
        assertNull(RichText.safeHref("localhost"))
    }

    @Test fun aSpanWithARefusedAddressIsNeverSent() {
        assertEquals("<p>bad link</p>", RichText.toHtml("bad link", listOf(s(0, 3, Link, "javascript:alert(1)"))))
    }

    @Test fun aMentionIsTheSpanTheServerRecognises() {
        assertEquals("<p>hi <span data-type=\"mention\" data-id=\"$uuid\" class=\"mention\">@Ada &lt;3</span> ok</p>", RichText.toHtml("hi @Ada <3 ok", listOf(s(3, 10, Mention, uuid))))
    }

    @Test fun aMentionWhoseIdIsNotAnIdIsJustText() {
        assertEquals("<p>hi @Ada</p>", RichText.toHtml("hi @Ada", listOf(s(3, 7, Mention, "\"><script>"))))
        assertEquals("<p>hi @Ada</p>", RichText.toHtml("hi @Ada", listOf(s(3, 7, Mention, ""))))
    }

    @Test fun aMentionNameWithMarkupIsEscaped() {
        val html = RichText.toHtml("@<b>x</b>", listOf(s(0, 9, Mention, uuid)))
        assertTrue(html, html.contains("@&lt;b&gt;x&lt;/b&gt;</span>"))
        assertFalse(html, html.contains("<b>"))
    }

    // MARK: the plain text field

    @Test fun plainTextIsTheTextWhenThereIsNoListOrLink() {
        assertEquals("Hello\r\nthere  ", RichText.plain("Hello\r\nthere  ", listOf(s(0, 5, Bold), s(6, 7, Italic))))
        assertEquals("hi @Ada", RichText.plain("hi @Ada", listOf(s(3, 7, Mention, uuid))))
    }

    @Test fun plainTextMarksListLines() {
        assertEquals("- one\n- two", RichText.plain("one\ntwo", listOf(s(0, 7, Bullet))))
        assertEquals("intro\n1. a\n2. b\noutro", RichText.plain("intro\na\nb\noutro", listOf(s(6, 9, Numbered))))
    }

    @Test fun plainTextNamesALinksAddress() {
        assertEquals("see this (https://a.b/c)", RichText.plain("see this", listOf(s(4, 8, Link, "https://a.b/c"))))
        assertEquals("see https://a.b/c", RichText.plain("see https://a.b/c", listOf(s(4, 17, Link, "https://a.b/c"))))
    }

    // MARK: toggling marks and lists

    @Test fun boldOnASelectionAddsAndASecondTimeRemoves() {
        val on = RichText.toggle("hello world", emptyList(), Bold, 0, 5)
        assertEquals(listOf(s(0, 5, Bold)), on)
        assertEquals(emptyList<RichSpan>(), RichText.toggle("hello world", on, Bold, 0, 5))
    }

    @Test fun removingBoldFromTheMiddleSplitsIt() {
        assertEquals(listOf(s(0, 2, Bold), s(4, 6, Bold)), RichText.toggle("abcdef", listOf(s(0, 6, Bold)), Bold, 2, 4))
    }

    @Test fun boldOverPartlyBoldTextMakesAllOfItBold() {
        assertEquals(listOf(s(0, 8, Bold)), RichText.toggle("abcdefgh", listOf(s(0, 3, Bold), s(5, 8, Bold)), Bold, 1, 7))
    }

    @Test fun adjacentMarksOfTheSameKindMerge() {
        assertEquals(listOf(s(0, 6, Bold)), RichText.toggle("abcdef", listOf(s(0, 3, Bold)), Bold, 3, 6))
    }

    @Test fun marksOfDifferentKindsStayTogether() {
        val spans = RichText.toggle("abc", RichText.toggle("abc", emptyList(), Bold, 0, 3), Italic, 1, 2)
        assertEquals(setOf(Bold, Italic), RichText.active(spans, 1, 2, emptyMap()))
    }

    @Test fun anInlineToggleWithNoSelectionChangesNothing() {
        assertEquals(listOf(s(0, 2, Bold)), RichText.toggle("abc", listOf(s(0, 2, Bold)), Bold, 3, 3))
    }

    @Test fun aListToggleCoversWholeLinesOfTheSelection() {
        assertEquals(listOf(null, Bullet, Bullet), kinds("one\ntwo\nthree", RichText.toggle("one\ntwo\nthree", emptyList(), Bullet, 5, 9)))
    }

    @Test fun aListToggleWithACaretIsTheCaretsLine() {
        assertEquals(listOf(null, Numbered, null), kinds("one\ntwo\nthree", RichText.toggle("one\ntwo\nthree", emptyList(), Numbered, 5, 5)))
    }

    @Test fun aSelectionEndingAtALineStartDoesNotTakeThatLine() {
        assertEquals(listOf(Bullet, null), kinds("one\ntwo", RichText.toggle("one\ntwo", emptyList(), Bullet, 0, 4)))
    }

    @Test fun theOtherListKindIsReplacedAndTheSameKindIsTurnedOff() {
        val text = "one\ntwo"
        val bullet = RichText.toggle(text, emptyList(), Bullet, 0, 7)
        assertEquals(listOf(Bullet, Bullet), kinds(text, bullet))
        assertEquals(listOf(Numbered, Numbered), kinds(text, RichText.toggle(text, bullet, Numbered, 0, 7)))
        assertEquals(listOf(null, null), kinds(text, RichText.toggle(text, bullet, Bullet, 0, 7)))
        assertEquals(listOf(Bullet, null), kinds(text, RichText.toggle(text, bullet, Bullet, 4, 7)))
    }

    @Test fun aListOnAnEmptyLineWaitsForTheFirstCharacter() {
        assertTrue(RichText.needsPending("", emptyList(), Bullet, 0, 0))
        assertTrue(RichText.needsPending("one\n", listOf(s(0, 3, Bullet)), Bullet, 4, 4))
        assertFalse(RichText.needsPending("one", emptyList(), Bullet, 1, 1))
        assertFalse(RichText.needsPending("one\n", listOf(s(0, 4, Bullet)), Bullet, 4, 4))
        assertTrue(RichText.needsPending("abc", emptyList(), Bold, 1, 1))
        assertFalse(RichText.needsPending("abc", emptyList(), Bold, 0, 2))
        assertEquals(listOf(Bullet), kinds("a", RichText.adjust("", emptyList(), "a", mapOf(Bullet to true))))
    }

    @Test fun turnedOffOnAnEmptyListLineEndsTheList() {
        val text = "one\n"
        assertEquals(listOf(Bullet, null), kinds(text, RichText.toggle(text, listOf(s(0, 4, Bullet)), Bullet, 4, 4)))
    }

    // MARK: links

    @Test fun aLinkOnASelectionKeepsTheTextAndSetsTheAddress() {
        val e = RichText.link("see this", emptyList(), 4, 8, "example.com")!!
        assertEquals("see this", e.text)
        assertEquals(listOf(s(4, 8, Link, "https://example.com")), e.spans)
    }

    @Test fun aLinkOnACaretInsertsTheAddressAsTheText() {
        val e = RichText.link("see ", emptyList(), 4, 4, "https://example.com")!!
        assertEquals("see https://example.com", e.text)
        assertEquals(listOf(s(4, 23, Link, "https://example.com")), e.spans)
        assertEquals(23, e.caret)
    }

    @Test fun aRefusedAddressChangesNothing() {
        assertNull(RichText.link("see this", emptyList(), 4, 8, "javascript:alert(1)"))
        assertNull(RichText.link("see this", emptyList(), 4, 8, "  "))
    }

    @Test fun aNewLinkReplacesTheOneItOverlaps() {
        val e = RichText.link("abcdef", listOf(s(0, 4, Link, "https://old.example")), 2, 6, "https://new.example")!!
        assertEquals(listOf(s(0, 2, Link, "https://old.example"), s(2, 6, Link, "https://new.example")), e.spans)
    }

    @Test fun unlinkRemovesTheLinkAroundTheSelectionAndKeepsTheText() {
        assertEquals(emptyList<RichSpan>(), RichText.unlink(listOf(s(2, 6, Link, "https://a.b")), 3, 3))
        assertEquals(listOf(s(0, 1, Bold)), RichText.unlink(listOf(s(0, 1, Bold), s(2, 6, Link, "https://a.b")), 2, 5))
    }

    // MARK: following the text as it is edited

    @Test fun typingBeforeASpanShiftsIt() {
        assertEquals(listOf(s(3, 5, Bold)), RichText.adjust("abc", listOf(s(1, 3, Bold)), "xxabc", emptyMap()))
    }

    @Test fun typingAfterASpanLeavesItAlone() {
        assertEquals(listOf(s(0, 2, Bold)), RichText.adjust("ab cd", listOf(s(0, 2, Bold)), "ab cdX", emptyMap()))
    }

    @Test fun typingInsideASpanGrowsIt() {
        assertEquals(listOf(s(0, 4, Bold)), RichText.adjust("abc", listOf(s(0, 3, Bold)), "abXc", emptyMap()))
    }

    @Test fun typingAtTheEndOfAMarkContinuesIt() {
        assertEquals(listOf(s(0, 4, Bold)), RichText.adjust("abc", listOf(s(0, 3, Bold)), "abcd", emptyMap()))
    }

    @Test fun typingAtTheStartOfAMarkStaysOutsideIt() {
        assertEquals(listOf(s(1, 4, Bold)), RichText.adjust("abc", listOf(s(0, 3, Bold)), "Xabc", emptyMap()))
    }

    @Test fun typingAtTheEndOfALinkLeavesTheLink() {
        assertEquals(listOf(s(0, 3, Link, "https://a.b")), RichText.adjust("abc", listOf(s(0, 3, Link, "https://a.b")), "abc!", emptyMap()))
    }

    @Test fun deletingTextShrinksAndDropsSpans() {
        assertEquals(listOf(s(0, 2, Bold)), RichText.adjust("abcd", listOf(s(0, 4, Bold)), "ab", emptyMap()))
        assertEquals(listOf(s(0, 1, Bold)), RichText.adjust("abcd", listOf(s(0, 3, Bold)), "ad", emptyMap()))
        assertEquals(emptyList<RichSpan>(), RichText.adjust("abcd", listOf(s(1, 3, Bold)), "ad", emptyMap()))
    }

    @Test fun replacingASelectionInsideAMarkKeepsTheMark() {
        assertEquals(listOf(s(0, 4, Bold)), RichText.adjust("abcde", listOf(s(0, 5, Bold)), "aXYe", emptyMap()))
    }

    @Test fun editingInsideAMentionDropsTheMentionButNotTheText() {
        assertEquals(emptyList<RichSpan>(), RichText.adjust("hi @Ada x", listOf(s(3, 7, Mention, uuid)), "hi @AXda x", emptyMap()))
        assertEquals(emptyList<RichSpan>(), RichText.adjust("hi @Ada x", listOf(s(3, 7, Mention, uuid)), "hi @Ad x", emptyMap()))
        assertEquals("hi @Ad x", RichText.edit("hi @Ada x", listOf(s(3, 7, Mention, uuid)), "hi @Ad x", emptyMap()).text)
    }

    @Test fun aMentionStaysWhileTextAroundItChanges() {
        assertEquals(listOf(s(4, 8, Mention, uuid)), RichText.adjust("hi @Ada x", listOf(s(3, 7, Mention, uuid)), "hiX @Ada x", emptyMap()))
        assertEquals(listOf(s(3, 7, Mention, uuid)), RichText.adjust("hi @Ada x", listOf(s(3, 7, Mention, uuid)), "hi @Ada xy", emptyMap()))
    }

    @Test fun typingStraightAfterAMentionIsNotPartOfIt() {
        assertEquals(listOf(s(3, 7, Mention, uuid)), RichText.adjust("hi @Ada", listOf(s(3, 7, Mention, uuid)), "hi @Adaz", emptyMap()))
    }

    @Test fun aMarkTurnedOnWithNoSelectionAppliesToWhatIsTypedNext() {
        assertEquals(listOf(s(3, 5, Bold)), RichText.adjust("abc", emptyList(), "abcXY", mapOf(Bold to true)))
        assertEquals(listOf(s(0, 5, Bold)), RichText.adjust("abc", listOf(s(0, 3, Bold)), "abcXY", mapOf(Bold to true)))
    }

    @Test fun aMarkTurnedOffAtTheEndOfItStopsGrowing() {
        assertEquals(listOf(s(0, 3, Bold)), RichText.adjust("abc", listOf(s(0, 3, Bold)), "abcXY", mapOf(Bold to false)))
    }

    @Test fun aMarkTurnedOffInsideItSplitsIt() {
        assertEquals(listOf(s(0, 1, Bold), s(3, 4, Bold)), RichText.adjust("ab", listOf(s(0, 2, Bold)), "aXYb", mapOf(Bold to false)))
    }

    @Test fun anEnterAtTheEndOfAListLineStartsAnotherItem() {
        val e = RichText.edit("one", listOf(s(0, 3, Bullet)), "one\n", emptyMap())
        assertEquals("one\n", e.text)
        assertEquals(listOf(Bullet, Bullet), kinds(e.text, e.spans))
        val next = RichText.edit(e.text, e.spans, "one\ntwo", emptyMap())
        assertEquals("one\ntwo", next.text)
        assertEquals(listOf(Bullet, Bullet), kinds(next.text, next.spans))
    }

    @Test fun anEnterOnAnEmptyListItemEndsTheList() {
        val e = RichText.edit("one\n", listOf(s(0, 4, Bullet)), "one\n\n", emptyMap())
        assertEquals("one\n", e.text)
        assertEquals(listOf(Bullet, null), kinds(e.text, e.spans))
        assertEquals(4, e.caret)
    }

    @Test fun anEditCarriesACaretOnlyWhenItChangedTheTextItself() {
        assertNull(RichText.edit("ab", emptyList(), "abc", emptyMap()).caret)
    }

    // MARK: keeping spans valid

    @Test fun normalizeClampsSortsAndDropsWhatCannotBeSent() {
        val out = RichText.normalize("abcdef", listOf(
            s(4, 99, Bold), s(-3, 2, Italic), s(3, 3, Underline), s(5, 2, Bold), s(0, 3, Link, "javascript:x"), s(0, 2, Mention, ""), s(1, 3, Link, "https://a.b"),
        ))
        assertEquals(listOf(s(0, 2, Italic), s(1, 3, Link, "https://a.b"), s(4, 6, Bold)), out)
    }

    @Test fun normalizeMergesTouchingMarksOfTheSameKind() {
        assertEquals(listOf(s(0, 6, Bold)), RichText.normalize("abcdef", listOf(s(0, 3, Bold), s(3, 6, Bold))))
        assertEquals(listOf(s(0, 3, Link, "https://a.b"), s(3, 6, Link, "https://c.d")), RichText.normalize("abcdef", listOf(s(0, 3, Link, "https://a.b"), s(3, 6, Link, "https://c.d"))))
    }

    @Test fun normalizeDropsEverythingFromBlankText() {
        assertEquals(emptyList<RichSpan>(), RichText.normalize("", listOf(s(0, 3, Bold))))
    }

    @Test fun concatenatingKeepsBothSidesFormattingAndTrimsTheFirstEnd() {
        val e = RichText.concat("one  \n", listOf(s(0, 3, Bold)), "two", listOf(s(0, 3, Italic)))
        assertEquals("one\n\ntwo", e.text)
        assertEquals(listOf(s(0, 3, Bold), s(5, 8, Italic)), e.spans)
    }

    @Test fun concatenatingWithNothingBeforeIsTheSecondPart() {
        val e = RichText.concat("  ", emptyList(), "two", listOf(s(0, 3, Italic)))
        assertEquals("two", e.text)
        assertEquals(listOf(s(0, 3, Italic)), e.spans)
    }

    // MARK: active marks

    @Test fun activeMarksFollowTheSelectionAndTheCaret() {
        val spans = listOf(s(0, 3, Bold), s(2, 5, Italic), s(0, 5, Bullet))
        assertEquals(setOf(Bold, Bullet), RichText.active(spans, 0, 2, emptyMap()))
        assertEquals(setOf(Bullet), RichText.active(spans, 0, 5, emptyMap()))
        assertEquals(setOf(Bold, Bullet), RichText.active(spans, 1, 1, emptyMap()))
        assertEquals(setOf(Bold, Italic, Bullet), RichText.active(spans, 3, 3, emptyMap()))
        assertEquals(setOf(Bullet, Italic), RichText.active(spans, 3, 3, mapOf(Bold to false, Italic to true)))
    }

    // MARK: the list markers drawn in the field

    @Test fun listLinesGetMarkersAndNumbersCountUp() {
        val p = RichText.prefixes("a\nb\nplain\nc", listOf(s(0, 3, Numbered), s(10, 11, Bullet)))
        assertEquals(listOf(0 to "1. ", 2 to "2. ", 10 to "• "), p.map { it.start to it.text })
    }

    @Test fun numberingStartsAgainAfterAGap() {
        val p = RichText.prefixes("a\n\nb", listOf(s(0, 1, Numbered), s(3, 4, Numbered)))
        assertEquals(listOf("1. ", "1. "), p.map { it.text })
    }

    @Test fun markerOffsetsMapBothWays() {
        val map = RichText.markerMapping(RichText.prefixes("a\nb", listOf(s(0, 3, Bullet))))
        // "• a\n• b": a caret at a line start sits after its marker, and one inside a marker goes to the line start.
        assertEquals(listOf(2, 3, 6, 7), (0..3).map(map::toTransformed))
        assertEquals(listOf(0, 0, 0, 1, 2, 2, 2, 3), (0..7).map(map::toOriginal))
    }

    @Test fun anEmptyLineAtTheEndOfAListShowsItsMarkerSoTheListCanBeSeenToContinue() {
        assertEquals(listOf(0, 2), RichText.prefixes("a\n", listOf(s(0, 2, Bullet))).map { it.start })
        assertTrue(RichText.prefixes("a\n", listOf(s(0, 1, Bullet))).none { it.start == 2 })
    }
}
