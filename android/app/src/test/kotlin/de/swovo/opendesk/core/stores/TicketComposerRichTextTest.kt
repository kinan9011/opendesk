package de.swovo.opendesk.core.stores

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MemberUser
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.stores.Desk.Companion.ticketJson
import de.swovo.opendesk.core.support.ComposerSuggestions
import de.swovo.opendesk.core.support.MentionToken
import de.swovo.opendesk.core.support.RichSpan
import de.swovo.opendesk.core.support.SpanKind
import de.swovo.opendesk.core.support.VariableToken
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** Rich text in the reply bar: formatting, links, lists, variables and mentions, and what is sent, saved and restored. */
class TicketComposerRichTextTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var desk: Desk
    private lateinit var store: TicketStore
    private lateinit var drafts: DraftStore
    private lateinit var composer: TicketComposer
    private val ada = UserRef("me", "Ada")
    private val account = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), "me")
    private val bo = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val boMember = Member(MemberUser(bo, "Bo Peep", "bo@example.com"), Role.Agent)

    @Before fun setUp() {
        desk = Desk()
        desk.on("GET /v1/tickets/t1") { json(body = ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        store = TicketStore("t1", desk.client, desk.scope, { ada })
        runBlocking { store.load() }
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = SealedStore(PreferenceDataStoreFactory.create(scope = desk.scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key })
        drafts = DraftStore(sealed)
        composer = newComposer()
    }

    private fun newComposer() = TicketComposer("t1", drafts, { account }, store, null, desk.scope, { ada }, saveDebounceMs = 30)

    @After fun tearDown() { desk.close() }

    private val s get() = composer.state.value
    private fun sent() = composer.outgoing()!!
    private fun waitForDraft(kind: DraftKind = DraftKind.Reply, until: (Draft) -> Boolean = { true }) =
        desk.await { runBlocking { drafts.load(account, "t1", kind) }?.let(until) == true }

    // MARK: what goes out

    @Test fun plainTypingGoesOutAsBeforeWithItsPlainText() {
        composer.edit("Hi <b>there</b> & bye\n\nSecond")
        assertEquals("<p>Hi &lt;b&gt;there&lt;/b&gt; &amp; bye</p><p>Second</p>", sent().html)
        assertEquals("Hi <b>there</b> & bye\n\nSecond", sent().text)
    }

    @Test fun boldItalicAndUnderlineGoOutAsTags() {
        composer.edit("one two three")
        composer.format(SpanKind.Bold, 0, 3); composer.format(SpanKind.Italic, 4, 7); composer.format(SpanKind.Underline, 8, 13)
        assertEquals("<p><strong>one</strong> <em>two</em> <u>three</u></p>", sent().html)
        assertEquals("one two three", sent().text)
    }

    @Test fun aSecondTapRemovesTheMark() {
        composer.edit("one two")
        composer.format(SpanKind.Bold, 0, 3); composer.format(SpanKind.Bold, 0, 3)
        assertEquals("<p>one two</p>", sent().html)
        assertTrue(s.spans.isEmpty())
    }

    @Test fun aLinkGoesOutAsAnAnchorAndItsAddressIsInThePlainText() {
        composer.edit("see this")
        assertTrue(composer.link(4, 8, "example.com"))
        assertEquals("<p>see <a href=\"https://example.com\">this</a></p>", sent().html)
        assertEquals("see this (https://example.com)", sent().text)
    }

    @Test fun aRefusedLinkChangesNothing() {
        composer.edit("see this")
        for (bad in listOf("javascript:alert(1)", "data:text/html,x", "ftp://x.y", "tel:123", " ")) assertFalse(bad, composer.link(4, 8, bad))
        assertEquals("<p>see this</p>", sent().html)
        assertEquals("see this", s.text)
    }

    @Test fun aLinkWithNoSelectionInsertsItsAddress() {
        composer.edit("see ")
        assertTrue(composer.link(4, 4, "https://example.com/a"))
        assertEquals("see https://example.com/a", s.text)
        assertEquals("<p>see <a href=\"https://example.com/a\">https://example.com/a</a></p>", sent().html)
        assertEquals(25, s.caret)
    }

    @Test fun unlinkingKeepsTheText() {
        composer.edit("see this"); composer.link(4, 8, "https://example.com")
        composer.unlink(5, 5)
        assertEquals("<p>see this</p>", sent().html)
    }

    @Test fun bothKindsOfListGoOutAsLists() {
        composer.edit("one\ntwo\nthree\nfour")
        composer.format(SpanKind.Bullet, 0, 7)
        composer.format(SpanKind.Numbered, 8, 18)
        assertEquals("<ul><li>one</li><li>two</li></ul><ol><li>three</li><li>four</li></ol>", sent().html)
        assertEquals("- one\n- two\n1. three\n2. four", sent().text)
    }

    @Test fun anEnterContinuesAListAndAnEnterOnAnEmptyItemEndsIt() {
        composer.edit("one"); composer.format(SpanKind.Bullet, 0, 3)
        composer.edit("one\n"); composer.edit("one\ntwo")
        assertEquals("<ul><li>one</li><li>two</li></ul>", sent().html)
        composer.edit("one\ntwo\n"); composer.edit("one\ntwo\n\n")
        assertEquals("one\ntwo\n", s.text); assertEquals(8, s.caret)
        composer.edit("one\ntwo\nafter")
        assertEquals("<ul><li>one</li><li>two</li></ul><p>after</p>", sent().html)
    }

    @Test fun aMarkTurnedOnWithNoSelectionAppliesToTheNextTyping() {
        composer.edit("abc")
        composer.format(SpanKind.Bold, 3, 3)
        assertEquals(mapOf(SpanKind.Bold to true), s.pending)
        composer.edit("abcXY")
        assertEquals("<p>abc<strong>XY</strong></p>", sent().html)
        assertTrue(s.pending.isEmpty())
        composer.edit("abcXYZ")
        assertEquals("<p>abc<strong>XYZ</strong></p>", sent().html)
    }

    @Test fun movingTheCaretDropsAPendingMark() {
        composer.edit("abc"); composer.format(SpanKind.Bold, 3, 3)
        composer.moved()
        assertTrue(s.pending.isEmpty())
        composer.edit("abcXY")
        assertEquals("<p>abcXY</p>", sent().html)
    }

    @Test fun aListOnAnEmptyFieldStartsWithTheFirstCharacter() {
        composer.format(SpanKind.Bullet, 0, 0)
        composer.edit("a")
        assertEquals("<ul><li>a</li></ul>", sent().html)
    }

    @Test fun typingAtTheEndOfABoldWordKeepsItBold() {
        composer.edit("Hello"); composer.format(SpanKind.Bold, 0, 5)
        composer.edit("Hello!")
        assertEquals("<p><strong>Hello!</strong></p>", sent().html)
    }

    @Test fun pastedLineBreaksAreNormalised() {
        composer.edit("a\r\nb\rc")
        assertEquals("a\nb\nc", s.text)
    }

    // MARK: variables and mentions

    @Test fun aVariableIsInsertedAsItsTagAndSentForTheServerToFill() {
        composer.edit("Hi {{ con")
        val token = ComposerSuggestions.token(s.text, 9, MessageKind.Reply) as VariableToken
        assertTrue(composer.insertVariable(token, "contact.name"))
        assertEquals("Hi {{ contact.name }}", s.text); assertEquals(21, s.caret)
        assertEquals("<p>Hi {{ contact.name }}</p>", sent().html)
        assertEquals("Hi {{ contact.name }}", sent().text)
    }

    @Test fun aVariableIsNotInsertedInANote() {
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        composer.edit("Hi {{ con")
        val token = VariableToken("con", 3, 9)
        assertFalse(composer.insertVariable(token, "contact.name"))
        assertEquals("Hi {{ con", s.text)
    }

    @Test fun aMentionInANoteGoesOutWithTheMembersId() {
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        composer.edit("ping @bo")
        val token = ComposerSuggestions.token(s.text, 8, MessageKind.Note) as MentionToken
        assertTrue(composer.insertMention(token, boMember))
        assertEquals("ping @Bo Peep ", s.text); assertEquals(14, s.caret)
        val out = sent()
        assertEquals(MessageKind.Note, out.kind)
        assertEquals("<p>ping <span data-type=\"mention\" data-id=\"$bo\" class=\"mention\">@Bo Peep</span> </p>", out.html)
        assertEquals("ping @Bo Peep ", out.text)
    }

    @Test fun aMentionIsRefusedInAReply() {
        composer.edit("ping @bo")
        assertFalse(composer.insertMention(MentionToken("bo", 5, 8), boMember))
        assertEquals("ping @bo", s.text)
        assertTrue(s.spans.isEmpty())
    }

    @Test fun editingAMentionedNameLeavesPlainTextAndNoMention() {
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        composer.edit("@b"); composer.insertMention(MentionToken("b", 0, 2), boMember)
        composer.edit("@Bo Pep ")
        assertEquals("<p>@Bo Pep </p>", sent().html)
    }

    @Test fun aNoteTakesFormattingToo() {
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        composer.edit("remember this"); composer.format(SpanKind.Bold, 9, 13)
        assertEquals("<p>remember <strong>this</strong></p>", sent().html)
        assertEquals(MessageKind.Note, sent().kind)
    }

    // MARK: sending, drafts, undo

    @Test fun theSentRequestCarriesTheFormattedHtmlAndThePlainText() {
        desk.on("POST /v1/tickets/t1/messages") { json(201, """{"id":"m1","ticket_id":"t1","kind":"reply","direction":"outbound","author":{"type":"user"},"body_html":"<p>x</p>"}""") }
        composer.edit("Hello world"); composer.format(SpanKind.Bold, 0, 5)
        // The thread shows the queued message from its plain text until the server's copy arrives.
        assertEquals("Hello world", sent().text)
        assertTrue(runBlocking { composer.send() })
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, """"body_html":"<p><strong>Hello</strong> world</p>"""" in body)
        assertTrue(s.spans.isEmpty()); assertTrue(s.pending.isEmpty()); assertEquals("", s.text)
    }

    @Test fun aDraftKeepsItsFormattingForTheNextSession() {
        composer.edit("Hello world"); composer.format(SpanKind.Bold, 0, 5); composer.link(6, 11, "https://example.com")
        waitForDraft { it.spans.size == 2 }
        val again = newComposer()
        runBlocking { again.restore() }
        assertEquals("Hello world", again.state.value.text)
        assertEquals(composer.state.value.spans, again.state.value.spans)
        assertEquals("<p><strong>Hello</strong> <a href=\"https://example.com\">world</a></p>", again.outgoing()!!.html)
    }

    @Test fun aDraftSavedBeforeFormattingExistedStillLoadsAsPlainText() {
        runBlocking { drafts.save(account, "t1", DraftKind.Reply, Draft("old plain draft")) }
        val again = newComposer(); runBlocking { again.restore() }
        assertEquals("old plain draft", again.state.value.text)
        assertTrue(again.state.value.spans.isEmpty())
        assertEquals("<p>old plain draft</p>", again.outgoing()!!.html)
    }

    @Test fun aStoredDraftWithSpansOutsideItsTextIsMadeSafe() {
        runBlocking { drafts.save(account, "t1", DraftKind.Reply, Draft("short", spans = listOf(RichSpan(0, 99, SpanKind.Bold), RichSpan(2, 3, SpanKind.Link, "javascript:alert(1)")))) }
        val again = newComposer(); runBlocking { again.restore() }
        assertEquals(listOf(RichSpan(0, 5, SpanKind.Bold)), again.state.value.spans)
        assertEquals("<p><strong>short</strong></p>", again.outgoing()!!.html)
    }

    @Test fun aStoredDraftIsMergedWithWhatWasTypedMeanwhileKeepingBothFormats() {
        runBlocking { drafts.save(account, "t1", DraftKind.Reply, Draft("stored text", spans = listOf(RichSpan(0, 6, SpanKind.Bold)))) }
        composer.edit("typed"); composer.format(SpanKind.Italic, 0, 5)
        runBlocking { composer.restore() }
        assertEquals("stored text\n\ntyped", s.text)
        assertEquals("<p><strong>stored</strong> text</p><p><em>typed</em></p>", sent().html)
    }

    @Test fun replyAndNoteDraftsKeepTheirOwnFormatting() {
        composer.edit("reply"); composer.format(SpanKind.Bold, 0, 5); waitForDraft { it.spans.isNotEmpty() }
        composer.setKind(MessageKind.Note); desk.await { s.kind == MessageKind.Note }
        assertEquals("", s.text); assertTrue(s.spans.isEmpty())
        composer.setKind(MessageKind.Reply); desk.await { s.text == "reply" }
        assertEquals("<p><strong>reply</strong></p>", sent().html)
    }

    @Test fun savedReplyTextIsAddedAfterWhatWasFormatted() {
        composer.edit("Hi"); composer.format(SpanKind.Bold, 0, 2)
        composer.useSavedReply(SavedReply("r1", "Greeting", null, "<p>Dear {{customer.name}}</p>"))
        assertEquals("Hi\n\nDear {{customer.name}}", s.text)
        assertEquals("<p><strong>Hi</strong></p><p>Dear {{customer.name}}</p>", sent().html)
    }

    @Test fun aTextTheAiRewritesIsPlainAndUndoBringsBackTheFormatting() {
        composer.edit("Hello"); composer.format(SpanKind.Bold, 0, 5)
        composer.replaceWithAi("Rewritten text")
        assertEquals("<p>Rewritten text</p>", sent().html)
        runBlocking { composer.undoAi() }
        assertEquals("Hello", s.text)
        assertEquals("<p><strong>Hello</strong></p>", sent().html)
    }

    @Test fun anAiTextIsAddedAfterFormattedTextAndUndoRestoresIt() {
        composer.edit("Hello"); composer.format(SpanKind.Bold, 0, 5)
        runBlocking { composer.applyAi(MessageKind.Reply, "AI text") }
        assertEquals("Hello\n\nAI text", s.text)
        assertEquals("<p><strong>Hello</strong></p><p>AI text</p>", sent().html)
        runBlocking { composer.undoAi() }
        assertEquals("<p><strong>Hello</strong></p>", sent().html)
    }

    @Test fun aSharedDraftTakenIntoTheBarIsPlainText() {
        composer.edit("Mine"); composer.format(SpanKind.Bold, 0, 4)
        composer.takeText("A teammate's draft")
        assertTrue(s.spans.isEmpty())
        assertEquals("<p>A teammate&#39;s draft</p>", sent().html)
    }

    @Test fun theHtmlForThePreviewIsWhatWouldBeSent() {
        composer.edit("Hello {{ contact.name }}"); composer.format(SpanKind.Bold, 0, 5)
        assertEquals(sent().html, composer.html())
        assertEquals("<p><strong>Hello</strong> {{ contact.name }}</p>", composer.html())
    }
}
