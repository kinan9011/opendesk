package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MemberUser
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerSuggestionsTest {
    private val ada = "0b1f6d2e-3c4a-4d5e-8f60-7a8b9c0d1e2f"
    private val bo = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val cy = "1b4e28ba-2fa1-11d2-883f-0016d3cca427"
    private fun member(id: String, name: String, email: String? = null, role: Role = Role.Agent) = Member(MemberUser(id, name, email), role)
    private val team = listOf(member(ada, "Ada Lovelace", "ada@example.com"), member(bo, "Bo Peep", "bo@example.com", Role.Admin), member(cy, "Cy Viewer", "cy@example.com", Role.Viewer))

    // MARK: the `{{` trigger

    @Test fun twoBracesOpenTheVariableList() {
        val t = ComposerSuggestions.token("Hi {{", 5, MessageKind.Reply) as VariableToken
        assertEquals("", t.query); assertEquals(3, t.start); assertEquals(5, t.end)
    }

    @Test fun whatFollowsTheBracesIsTheQuery() {
        val t = ComposerSuggestions.token("Hi {{ contact.fi", 16, MessageKind.Reply) as VariableToken
        assertEquals("contact.fi", t.query); assertEquals(3, t.start); assertEquals(16, t.end)
        assertEquals("ticket.nu", (ComposerSuggestions.token("{{ticket.nu", 11, MessageKind.Reply) as VariableToken).query)
    }

    @Test fun theTokenIsTheWordBeforeTheCaretNotTheEndOfTheText() {
        val text = "Hi {{ con and more"
        assertEquals("con", (ComposerSuggestions.token(text, 9, MessageKind.Reply) as VariableToken).query)
        assertNull(ComposerSuggestions.token(text, 18, MessageKind.Reply))
    }

    @Test fun aFinishedTagOrAPlainBraceDoesNotOpenTheList() {
        assertNull(ComposerSuggestions.token("Hi {{ contact.name }}", 21, MessageKind.Reply))
        assertNull(ComposerSuggestions.token("Hi {", 4, MessageKind.Reply))
        assertNull(ComposerSuggestions.token("Hi { {", 6, MessageKind.Reply))
        assertNull(ComposerSuggestions.token("Hi {{ a b", 9, MessageKind.Reply))
    }

    @Test fun variablesOpenInAReplyAndNeverInANote() {
        assertTrue(ComposerSuggestions.token("{{", 2, MessageKind.Reply) is VariableToken)
        assertNull(ComposerSuggestions.token("{{", 2, MessageKind.Note))
    }

    @Test fun aCaretOutsideTheTextIsNoToken() {
        assertNull(ComposerSuggestions.token("{{", 9, MessageKind.Reply))
        assertNull(ComposerSuggestions.token("{{", -1, MessageKind.Reply))
    }

    @Test fun variablesMatchTheirKeyAndComeSorted() {
        val values = mapOf("ticket.number" to "12", "contact.name" to "Bo", "contact.first_name" to "Bo", "agent.name" to "Ada")
        assertEquals(listOf("agent.name", "contact.first_name", "contact.name", "ticket.number"), ComposerSuggestions.variables(values, "").map { it.key })
        assertEquals(listOf("contact.first_name", "contact.name"), ComposerSuggestions.variables(values, "contact").map { it.key })
        assertEquals(listOf("contact.first_name"), ComposerSuggestions.variables(values, "first").map { it.key })
        assertEquals(listOf("12"), ComposerSuggestions.variables(values, "number").map { it.value })
        assertTrue(ComposerSuggestions.variables(values, "zzz").isEmpty())
    }

    @Test fun theVariableListIsShort() {
        val many = (1..30).associate { "custom.f$it" to "v" }
        assertEquals(8, ComposerSuggestions.variables(many, "").size)
    }

    @Test fun aChosenVariableReplacesTheTokenWithItsTag() {
        val token = ComposerSuggestions.token("Hi {{ con", 9, MessageKind.Reply) as VariableToken
        val e = ComposerSuggestions.insertVariable("Hi {{ con", emptyList(), token, "contact.name")!!
        assertEquals("Hi {{ contact.name }}", e.text); assertEquals(21, e.caret)
    }

    @Test fun textAfterTheCaretIsKeptWhenAVariableIsInserted() {
        val token = ComposerSuggestions.token("Hi {{ con, bye", 9, MessageKind.Reply) as VariableToken
        val e = ComposerSuggestions.insertVariable("Hi {{ con, bye", emptyList(), token, "contact.name")!!
        assertEquals("Hi {{ contact.name }}, bye", e.text); assertEquals(21, e.caret)
    }

    @Test fun aVariableKeepsTheFormattingAroundIt() {
        val spans = listOf(RichSpan(0, 3, SpanKind.Bold))
        val token = ComposerSuggestions.token("Hi {{ a", 7, MessageKind.Reply) as VariableToken
        val e = ComposerSuggestions.insertVariable("Hi {{ a", spans, token, "agent.name")!!
        assertEquals("<p><strong>Hi </strong>{{ agent.name }}</p>", RichText.toHtml(e.text, e.spans))
    }

    @Test fun onlyPlainKeysBecomeTags() {
        val token = ComposerSuggestions.token("{{", 2, MessageKind.Reply) as VariableToken
        assertNull(ComposerSuggestions.insertVariable("{{", emptyList(), token, "a }} {% if x %}"))
        assertNull(ComposerSuggestions.insertVariable("{{", emptyList(), token, ""))
    }

    @Test fun aStaleTokenInsertsNothing() {
        val token = ComposerSuggestions.token("Hi {{ con", 9, MessageKind.Reply) as VariableToken
        assertNull(ComposerSuggestions.insertVariable("Different text", emptyList(), token, "contact.name"))
    }

    // MARK: the `@` trigger

    @Test fun anAtOpensTheMentionListInANote() {
        val t = ComposerSuggestions.token("ping @", 6, MessageKind.Note) as MentionToken
        assertEquals("", t.query); assertEquals(5, t.start); assertEquals(6, t.end)
        assertEquals("ad", (ComposerSuggestions.token("@ad", 3, MessageKind.Note) as MentionToken).query)
        assertEquals("ad", (ComposerSuggestions.token("a\n@ad", 5, MessageKind.Note) as MentionToken).query)
    }

    @Test fun mentionsOpenInANoteAndNeverInAReply() {
        assertNull(ComposerSuggestions.token("ping @", 6, MessageKind.Reply))
    }

    @Test fun anAtInsideAWordIsNotAMention() {
        assertNull(ComposerSuggestions.token("write to ada@", 13, MessageKind.Note))
        assertNull(ComposerSuggestions.token("a@b", 3, MessageKind.Note))
    }

    @Test fun anAtThatAlreadyHasASpaceAfterItIsDone() {
        assertNull(ComposerSuggestions.token("@Ada Lovelace", 13, MessageKind.Note))
    }

    @Test fun membersMatchANameOrAnEmailStartAndSkipViewers() {
        assertEquals(listOf(ada, bo), ComposerSuggestions.members(team, "").map { it.id })
        assertEquals(listOf(ada), ComposerSuggestions.members(team, "love").map { it.id })
        assertEquals(listOf(ada), ComposerSuggestions.members(team, "AD").map { it.id })
        assertEquals(listOf(bo), ComposerSuggestions.members(team, "bo@").map { it.id })
        assertTrue("not in the middle of an email", ComposerSuggestions.members(team, "example").isEmpty())
        assertTrue("a viewer cannot be mentioned", ComposerSuggestions.members(team, "cy").isEmpty())
    }

    @Test fun theMemberListIsShort() {
        val many = (1..20).map { member("0b1f6d2e-3c4a-4d5e-8f60-7a8b9c0d1e%02d".format(it), "Agent $it") }
        assertEquals(6, ComposerSuggestions.members(many, "").size)
    }

    // MARK: inserting a mention

    @Test fun aChosenMemberBecomesAMentionWithTheirIdFromTheList() {
        val token = ComposerSuggestions.token("ping @ad", 8, MessageKind.Note) as MentionToken
        val e = ComposerSuggestions.insertMention("ping @ad", emptyList(), token, team[0])!!
        assertEquals("ping @Ada Lovelace ", e.text); assertEquals(19, e.caret)
        assertEquals(listOf(RichSpan(5, 18, SpanKind.Mention, ada)), e.spans)
    }

    @Test fun theMentionHtmlCarriesTheIdAndTheNameOnlyAsText() {
        val token = ComposerSuggestions.token("@x", 2, MessageKind.Note) as MentionToken
        val hostile = member(bo, "<script>alert(1)</script> \"Bo\" & co")
        val e = ComposerSuggestions.insertMention("@x", emptyList(), token, hostile)!!
        assertEquals(
            "<p><span data-type=\"mention\" data-id=\"$bo\" class=\"mention\">@&lt;script&gt;alert(1)&lt;/script&gt; &quot;Bo&quot; &amp; co</span> </p>",
            RichText.toHtml(e.text, e.spans),
        )
    }

    @Test fun aNameWithLineBreaksStaysOnOneLine() {
        val token = ComposerSuggestions.token("@x", 2, MessageKind.Note) as MentionToken
        val e = ComposerSuggestions.insertMention("@x", emptyList(), token, member(ada, " Ada\n\tLovelace "))!!
        assertEquals("@Ada Lovelace ", e.text)
        assertEquals(listOf(RichSpan(0, 13, SpanKind.Mention, ada)), e.spans)
    }

    @Test fun aMentionWithAnIdThatIsNotAnIdIsOnlyText() {
        val token = ComposerSuggestions.token("@x", 2, MessageKind.Note) as MentionToken
        val e = ComposerSuggestions.insertMention("@x", emptyList(), token, member("\"><b>", "Eve"))!!
        assertEquals("<p>@Eve </p>", RichText.toHtml(e.text, e.spans))
    }

    @Test fun aViewerOrAStaleTokenIsNeverMentioned() {
        val token = ComposerSuggestions.token("@x", 2, MessageKind.Note) as MentionToken
        assertNull(ComposerSuggestions.insertMention("@x", emptyList(), token, team[2]))
        assertNull(ComposerSuggestions.insertMention("other", emptyList(), token, team[0]))
    }

    @Test fun aMemberWithoutANameIsNeverMentioned() {
        val token = ComposerSuggestions.token("@x", 2, MessageKind.Note) as MentionToken
        assertNull(ComposerSuggestions.insertMention("@x", emptyList(), token, member(ada, "  ")))
    }

    @Test fun textAfterTheCaretSurvivesAMentionWithoutADoubleSpace() {
        val token = ComposerSuggestions.token("@a there", 2, MessageKind.Note) as MentionToken
        val e = ComposerSuggestions.insertMention("@a there", emptyList(), token, team[1])!!
        assertEquals("@Bo Peep there", e.text); assertEquals(9, e.caret)
        assertEquals(listOf(RichSpan(0, 8, SpanKind.Mention, bo)), e.spans)
    }

    @Test fun aMentionRightBeforeAWordGetsASpace() {
        val token = ComposerSuggestions.token("@athere", 2, MessageKind.Note) as MentionToken
        val e = ComposerSuggestions.insertMention("@athere", emptyList(), token, team[1])!!
        assertEquals("@Bo Peep there", e.text); assertEquals(9, e.caret)
    }
}
