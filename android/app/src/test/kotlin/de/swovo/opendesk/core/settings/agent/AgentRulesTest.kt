package de.swovo.opendesk.core.settings.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Go cleaners of the agent pages, one rule per field (lesson 50: the character classes differ from place to place, so each has its own table).
 * Go sources: `bots/bots.go` plainText 430, cleanName 460, cleanLanguage 475, PersonalityPatch.Apply 490, cleanTopics 560; `hd/ai.go` ValidateAIPatch 153;
 * `procedures.go` 213-262; `knowledge/api.go` cleanName 281, prefixes 333, snippet 390, `extract.go` cleanLine 406; `agent_tests.go` 243-345.
 */
class AgentRulesTest {
    private val zwj = "‍"
    private val zeroWidthSpace = "​"
    private val bom = "﻿"
    private val softHyphen = "­"

    // ---- bot text (`plainText`) ----

    @Test fun aBotTextRefusesAngleBracketsControlsAndFormatCharactersButKeepsZwj() {
        assertNotNull(AgentRules.botText("Role", "a<b", 60, false).problem)
        assertNotNull(AgentRules.botText("Role", "a>b", 60, false).problem)
        assertNotNull(AgentRules.botText("Role", "a\u0001b", 60, false).problem)
        assertNotNull(AgentRules.botText("Role", "a\u007Fb", 60, false).problem)
        for (cf in listOf(zeroWidthSpace, bom, softHyphen, "‮", "⁠")) assertNotNull("U+" + cf.codePointAt(0).toString(16), AgentRules.botText("Role", "a${cf}b", 60, false).problem)
        val family = "👨${zwj}👩"
        assertNull("a joiner between two emoji is the one format character the server keeps", AgentRules.botText("Role", family, 60, false).problem)
        assertEquals("a backtick is fine in a bot text", null, AgentRules.botText("Role", "a`b", 60, false).problem)
    }

    @Test fun aBotTextAllowsNewlinesOnlyWhereTheServerDoes() {
        // single line: every run of white space (a newline, a tab) becomes one space, nothing is refused
        assertEquals("a b c", AgentRules.botText("Role", " a \n b\tc ", 60, false).text)
        assertNull(AgentRules.botText("Role", "a\nb", 60, false).problem)
        // multi line: a newline stays, trailing spaces and tabs of each line go, the whole is trimmed, CRLF is LF
        assertEquals("l1\n\n l2", AgentRules.botText("Greeting", "  l1  \r\n\r\n l2 ", 300, true).text)
        assertNull(AgentRules.botText("Greeting", "l1\nl2", 300, true).problem)
        // a tab inside a line of a multi-line text is a control character: refused; at the end of a line it is trimmed
        assertNotNull(AgentRules.botText("Greeting", "a\tb", 300, true).problem)
        assertEquals("a", AgentRules.botText("Greeting", "a\t", 300, true).text)
        assertNull(AgentRules.botText("Greeting", "a\t", 300, true).problem)
        // the length is counted in characters (code points) after cleaning
        assertNull(AgentRules.botText("Role", "😀".repeat(60), 60, false).problem)
        assertNotNull(AgentRules.botText("Role", "😀".repeat(61), 60, false).problem)
    }

    @Test fun instructionsAllowTabAndNewlineAndHaveNoAngleBracketRule() {
        assertNull(AgentRules.instructions("Use <b>bold</b>\n\tindent").problem)
        assertEquals("Use <b>bold</b>\n\tindent", AgentRules.instructions("  Use <b>bold</b>\r\n\tindent \n").text)
        assertNotNull(AgentRules.instructions("a\u0001b").problem)
        assertNotNull(AgentRules.instructions("a\rb").problem)
        assertNotNull(AgentRules.instructions("a${zeroWidthSpace}b").problem)
        assertNull(AgentRules.instructions("a${zwj}b").problem)
        assertNull(AgentRules.instructions("x".repeat(4000)).problem)
        assertNotNull(AgentRules.instructions("x".repeat(4001)).problem)
        assertNull("characters, not bytes", AgentRules.instructions("é".repeat(4000)).problem)
    }

    // ---- blocked topics ----

    @Test fun theWorkspaceTopicRuleRefusesBackticksAndHasNoFormatRule() {
        assertNotNull(AgentRules.workspaceTopics(listOf("a`b")).problem)
        assertNotNull(AgentRules.workspaceTopics(listOf("a<b")).problem)
        assertNotNull(AgentRules.workspaceTopics(listOf("a\u0001b")).problem)
        assertNull("hd/ai.go has no Cf check", AgentRules.workspaceTopics(listOf("ab${zeroWidthSpace}cd")).problem)
        assertEquals("a tab or newline is folded to a space before the control check", listOf("legal advice"), AgentRules.workspaceTopics(listOf("legal\n\tadvice")).items)
    }

    @Test fun theBotTopicRuleHasTheOtherCharacterClasses() {
        assertNull("a backtick is allowed in a bot topic", AgentRules.botTopics(listOf("a`b")).problem)
        assertNotNull(AgentRules.botTopics(listOf("ab${zeroWidthSpace}cd")).problem)
        assertNotNull(AgentRules.botTopics(listOf("a<b")).problem)
        assertNull(AgentRules.botTopics(listOf("a${zwj}b")).problem)
        // a blank entry is dropped by the workspace rule and refused by the bot rule (it is shorter than two characters)
        assertEquals(listOf("legal"), AgentRules.workspaceTopics(listOf("  ", "legal")).items)
        assertNotNull(AgentRules.botTopics(listOf("  ", "legal")).problem)
    }

    @Test fun aTopicIsTwoToHundredCharactersAndDuplicatesAreCaseInsensitive() {
        for (rule in listOf<(List<String>) -> CleanedList>(AgentRules::workspaceTopics, AgentRules::botTopics)) {
            assertNotNull(rule(listOf("a")).problem)
            assertNull(rule(listOf("ab")).problem)
            assertNull(rule(listOf("x".repeat(100))).problem)
            assertNotNull(rule(listOf("x".repeat(101))).problem)
            assertEquals(listOf("Legal", "Tax"), rule(listOf("Legal", "legal", "Tax", "LEGAL")).items)
            assertNull(rule((1..20).map { "topic $it" }).problem)
            assertNotNull(rule((1..21).map { "topic $it" }).problem)
        }
    }

    @Test fun toneRefusesBackticks() {
        assertEquals("friendly", AgentRules.tone("   ").text)
        assertEquals("professional", AgentRules.tone("Professional").text)
        assertEquals("Warm but brief", AgentRules.tone(" Warm  but\nbrief ").text)
        assertNotNull(AgentRules.tone("a`b").problem)
        assertNotNull(AgentRules.tone("a<b").problem)
        assertNotNull(AgentRules.tone("a\u0001b").problem)
        assertNull(AgentRules.tone("x".repeat(200)).problem)
        assertNotNull(AgentRules.tone("x".repeat(201)).problem)
    }

    // ---- names and language ----

    @Test fun aBotNameIsFortyCharactersNotBytes() {
        val letter = "𝐀" // MATHEMATICAL BOLD CAPITAL A: one letter, one code point, two UTF-16 units, four bytes
        assertNull(AgentRules.botName(letter.repeat(40)).problem)
        assertNotNull(AgentRules.botName(letter.repeat(41)).problem)
        assertNotNull(AgentRules.botName("   ").problem)
        assertEquals("Ollie Bot", AgentRules.botName("  Ollie   Bot ").text)
    }

    @Test fun aLanguageTagIsTheBcp47Pattern() {
        for (ok in listOf("", "en", "de", "pt-BR", "zh-Hans-CN", " en ", "fil")) assertNull(ok, AgentRules.language(ok).problem)
        for (bad in listOf("e", "english", "en_US", "en-", "pt-BR-x-y-z", "en-1", "12", "en-US-abcdefghi")) assertNotNull(bad, AgentRules.language(bad).problem)
        assertEquals("pt-BR", AgentRules.language(" pt-BR ").text)
    }

    // ---- procedures ----

    @Test fun aProcedureNameMapsControlsAndFormatCharactersToSpaces() {
        assertEquals("Refund a b", AgentRules.procedureName("Refund\u0001a${zeroWidthSpace}b").text)
        assertNull(AgentRules.procedureName("Refund\u0001a").problem)
        assertNotNull(AgentRules.procedureName("   ").problem)
        assertNotNull(AgentRules.procedureName("\u0001​").problem)
        assertNull(AgentRules.procedureName("x".repeat(80)).problem)
        assertNotNull(AgentRules.procedureName("x".repeat(81)).problem)
    }

    @Test fun aProcedureWhenIsOneLineThreeToThreeHundred() {
        assertEquals("a customer asks for a refund", AgentRules.procedureWhen(" a customer\nasks\tfor${zeroWidthSpace}a\u0001refund ").text)
        assertNotNull(AgentRules.procedureWhen("ab").problem)
        assertNull(AgentRules.procedureWhen("abc").problem)
        assertNull(AgentRules.procedureWhen("x".repeat(300)).problem)
        assertNotNull(AgentRules.procedureWhen("x".repeat(301)).problem)
        assertNotNull("controls and format characters count as separators, not as text", AgentRules.procedureWhen("a\u0001${zeroWidthSpace}").problem)
    }

    @Test fun procedureInstructionsKeepTabAndNewlineAndDropTheRest() {
        assertEquals("a\n\tb c${zwj}d", AgentRules.procedureInstructions("  a\r\n\tb\u0001 c${zeroWidthSpace}${zwj}d \n").text)
        assertNotNull(AgentRules.procedureInstructions(" \n ").problem)
        assertNull(AgentRules.procedureInstructions("x".repeat(8000)).problem)
        assertNotNull(AgentRules.procedureInstructions("x".repeat(8001)).problem)
        assertNull("characters, not bytes", AgentRules.procedureInstructions("é".repeat(8000)).problem)
    }

    // ---- knowledge ----

    @Test fun aKnowledgeNameMapsFormatCharactersToSpaces() {
        assertEquals("Help center docs", AgentRules.knowledgeName("Help${zeroWidthSpace}center\u0001docs").text)
        assertNotNull(AgentRules.knowledgeName("  ").problem)
        assertNull(AgentRules.knowledgeName("x".repeat(100)).problem)
        assertNotNull(AgentRules.knowledgeName("x".repeat(101)).problem)
    }

    @Test fun aSnippetQuestionIsThreeToThreeHundred() {
        assertNotNull(AgentRules.snippetQuestion("ab").problem)
        assertNull(AgentRules.snippetQuestion("abc").problem)
        assertEquals("a b", AgentRules.snippetQuestion("a\n${zeroWidthSpace}b").text)
        // the server cuts a longer question at 300 characters (cleanLine) and accepts it
        val cut = AgentRules.snippetQuestion("x".repeat(400))
        assertNull(cut.problem)
        assertEquals(300, cut.text.length)
        assertNull(AgentRules.snippetAnswer("é".repeat(4000)).problem)
        assertNotNull(AgentRules.snippetAnswer("é".repeat(4001)).problem)
        assertNotNull(AgentRules.snippetAnswer("  ").problem)
        assertEquals("a\nb", AgentRules.snippetAnswer(" a\r\nb ").text)
    }

    @Test fun aKnowledgePrefixIsAPathWithoutQueryOrSpaces() {
        assertEquals(listOf("/docs"), AgentRules.prefixes(listOf("docs")).items)
        assertEquals(listOf("/docs", "/blog"), AgentRules.prefixes(listOf("/docs", "", " https://x.com/blog ", "/docs")).items)
        for (bad in listOf("/a b", "/a?x=1", "/a#b", "/" + "x".repeat(200))) assertNotNull(bad, AgentRules.prefixes(listOf(bad)).problem)
        assertNull(AgentRules.prefixes(listOf("/" + "x".repeat(199))).problem)
        assertNotNull(AgentRules.prefixes((1..21).map { "/p$it" }).problem)
        assertNull(AgentRules.prefixes((1..20).map { "/p$it" }).problem)
    }

    // ---- tests ----

    @Test fun aTestNameIsCutAtOneHundredWithAnEllipsis() {
        assertEquals("a b", AgentRules.testName("a\u0001${zeroWidthSpace}b"))
        val cut = AgentRules.testName("x".repeat(150))
        assertEquals(100, cut.codePointCount(0, cut.length))
        assertTrue(cut.endsWith("…"))
        assertEquals("x".repeat(100), AgentRules.testName("x".repeat(100)))
    }

    @Test fun aTestMessageIsOneToFourThousandCharactersAndTheLastIsTheVisitors() {
        fun m(vararg rows: Pair<String, String>) = AgentRules.testMessagesProblem(rows.toList())
        assertNull(m("visitor" to "hi"))
        assertNotNull(m())
        assertNotNull("the last message must be the visitor's", m("visitor" to "hi", "agent" to "hello"))
        assertNull(m("visitor" to "hi", "agent" to "hello", "visitor" to "and?"))
        assertNotNull(m("bot" to "hi"))
        assertNotNull(m("visitor" to "   "))
        assertNull(m("visitor" to "é".repeat(4000)))
        assertNotNull(m("visitor" to "é".repeat(4001)))
        assertNull(m(*Array(6) { "visitor" to "x" }))
        assertNotNull("seven messages", m(*Array(7) { "visitor" to "x" }))
    }

    @Test fun expectationValueRulesPerKind() {
        assertNull(AgentRules.expectation("mentions", "the refund policy").problem)
        assertNotNull(AgentRules.expectation("mentions", " ").problem)
        assertNull(AgentRules.expectation("not_mentions", "x".repeat(1000)).problem)
        assertNotNull(AgentRules.expectation("not_mentions", "x".repeat(1001)).problem)
        assertNull(AgentRules.expectation("uses_tool", "linear__create_issue").problem)
        assertNotNull(AgentRules.expectation("uses_tool", "linear create").problem)
        assertNotNull(AgentRules.expectation("uses_tool", "x".repeat(65)).problem)
        assertNull(AgentRules.expectation("uses_tool", "x".repeat(64)).problem)
        assertNull(AgentRules.expectation("uses_procedure", "abc_123-DEF").problem)
        assertNotNull(AgentRules.expectation("uses_procedure", "not an id").problem)
        for (kind in listOf("handoff", "no_handoff", "cites_knowledge")) assertEquals("", AgentRules.expectation(kind, "ignored").text)
        assertNotNull(AgentRules.expectation("unknown", "x").problem)
        assertEquals("a b", AgentRules.expectation("mentions", " a\n\tb ").text)
    }

    @Test fun aDuplicateExpectationIsDroppedAndHandoffWithNoHandoffIsRefused() {
        val kept = AgentRules.expectations(listOf("mentions" to "Refund", "mentions" to "refund", "handoff" to "", "handoff" to "x", "cites_knowledge" to ""))
        assertNull(kept.problem)
        assertEquals(listOf("mentions" to "Refund", "handoff" to "", "cites_knowledge" to ""), kept.items)
        assertNotNull(AgentRules.expectations(listOf("handoff" to "", "no_handoff" to "")).problem)
        assertNotNull(AgentRules.expectations(emptyList()).problem)
        assertNull(AgentRules.expectations((1..10).map { "mentions" to "m$it" }).problem)
        assertNotNull(AgentRules.expectations((1..11).map { "mentions" to "m$it" }).problem)
        assertNotNull("the count is taken before duplicates go", AgentRules.expectations((1..11).map { "mentions" to "same" }).problem)
    }

    @Test fun goWhiteSpaceIsNotJavaWhiteSpace() {
        // strings.Fields splits on a no-break space and a line separator; Java's isWhitespace does not for U+00A0
        assertEquals(listOf("a", "b", "c"), AgentRules.fields("a b c"))
        assertEquals(listOf("a", "b"), AgentRules.fields("\u0085a　b "))
        assertFalse(AgentRules.isSpace('x'.code))
    }
}
