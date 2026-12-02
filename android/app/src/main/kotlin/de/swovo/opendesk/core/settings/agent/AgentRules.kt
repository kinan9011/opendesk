package de.swovo.opendesk.core.settings.agent

import de.swovo.opendesk.core.settings.DisplayName
import de.swovo.opendesk.core.support.Ids
import java.net.URI

/** A text the way the server would store it, and what is wrong with it (a line for a person), or null. */
data class Cleaned(val text: String, val problem: String? = null)

/** A list the way the server would store it, and what is wrong with it, or null. */
data class CleanedList(val items: List<String>, val problem: String? = null)

/** Expectations the way the server would store them (kind to value), and what is wrong, or null. */
data class CleanedPairs(val items: List<Pair<String, String>>, val problem: String? = null)

/**
 * The Go cleaners of the agent pages, one rule per field: the character classes differ from place to place (Cf refused or kept, a backtick refused or fine, a control refused or
 * turned into a space), so each field has its own function and its own table in the tests. A person's typing goes through the same cleaning before it is sent, so a text the
 * server would refuse never leaves the app and what is shown is what the server stores.
 *
 * Sources: `internal/ai/bots/bots.go` (plainText 430, cleanName 460, cleanLanguage 475, PersonalityPatch.Apply 490, cleanTopics 560), `internal/helpdesk/hd/ai.go` (ValidateAIPatch 153),
 * `internal/ai/procedures.go` (213-262), `internal/ai/knowledge/api.go` (cleanName 281, prefixes 333, snippet 390) and `extract.go` (cleanLine 406), `internal/ai/agent_tests.go` (243-345).
 */
object AgentRules {
    private const val ZWJ = 0x200D

    /** Go's `unicode.IsSpace`: the ASCII spaces, U+0085, U+00A0 and every space separator (Java's `isWhitespace` leaves out the no-break spaces). */
    fun isSpace(cp: Int): Boolean {
        if (cp in 9..13 || cp == 32 || cp == 0x85 || cp == 0xA0) return true
        val type = Character.getType(cp)
        return type == Character.SPACE_SEPARATOR.toInt() || type == Character.LINE_SEPARATOR.toInt() || type == Character.PARAGRAPH_SEPARATOR.toInt()
    }

    private fun isControl(cp: Int) = Character.getType(cp) == Character.CONTROL.toInt()
    private fun isFormat(cp: Int) = Character.getType(cp) == Character.FORMAT.toInt()
    private fun count(s: String) = s.codePointCount(0, s.length)

    private inline fun forEachCodePoint(s: String, block: (Int) -> Unit) {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            block(cp)
        }
    }

    /** Go's `strings.ToValidUTF8(s, "")`: a lone surrogate is dropped. */
    fun validUtf8(s: String): String {
        var clean = true
        for (i in s.indices) {
            val c = s[i]
            if (Character.isHighSurrogate(c) && (i + 1 >= s.length || !Character.isLowSurrogate(s[i + 1]))) { clean = false; break }
            if (Character.isLowSurrogate(c) && (i == 0 || !Character.isHighSurrogate(s[i - 1]))) { clean = false; break }
        }
        if (clean) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1])) { out.append(c).append(s[i + 1]); i += 2; continue }
            if (!Character.isSurrogate(c)) out.append(c)
            i++
        }
        return out.toString()
    }

    /** Go's `strings.Fields`. */
    fun fields(s: String): List<String> = fieldsWhere(s) { isSpace(it) }

    private inline fun fieldsWhere(s: String, separator: (Int) -> Boolean): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        forEachCodePoint(s) { cp ->
            if (separator(cp)) { if (current.isNotEmpty()) { out += current.toString(); current.setLength(0) } } else current.appendCodePoint(cp)
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }

    /** Go's `strings.TrimSpace`. */
    fun trim(s: String): String {
        var start = 0
        var end = s.length
        while (start < end) { val cp = s.codePointAt(start); if (!isSpace(cp)) break; start += Character.charCount(cp) }
        while (end > start) { val cp = s.codePointBefore(end); if (!isSpace(cp)) break; end -= Character.charCount(cp) }
        return s.substring(start, end)
    }

    private fun mapToSpace(s: String): String {
        val out = StringBuilder(s.length)
        forEachCodePoint(s) { cp -> if (isControl(cp) || isFormat(cp)) out.append(' ') else out.appendCodePoint(cp) }
        return out.toString()
    }

    private fun lines(s: String) = s.replace("\r\n", "\n")

    // ---- bots ----

    /** `plainText` of a bot's text: single line (white space folded) or multi line (a newline kept, trailing spaces of each line trimmed); `<` `>`, controls and format characters (except the joiner) refused. */
    fun botText(label: String, raw: String, max: Int, multiline: Boolean): Cleaned {
        var s = lines(raw)
        s = if (multiline) trim(s).split('\n').joinToString("\n") { it.trimEnd(' ', '\t') } else fields(s).joinToString(" ")
        if (count(s) > max) return Cleaned(s, "Keep $label to $max characters.")
        if ('<' in s || '>' in s) return Cleaned(s, "$label can't contain < or >.")
        var bad = false
        forEachCodePoint(s) { cp -> if ((isControl(cp) && !(multiline && cp == '\n'.code)) || (isFormat(cp) && cp != ZWJ)) bad = true }
        return if (bad) Cleaned(s, "$label has characters that aren't allowed.") else Cleaned(s)
    }

    /** A personality's instructions: a tab and a newline kept, no `<>` rule, controls and format characters (except the joiner) refused. */
    fun instructions(raw: String, max: Int = 4000): Cleaned {
        val s = trim(lines(raw))
        if (count(s) > max) return Cleaned(s, "Keep the instructions to $max characters.")
        var bad = false
        forEachCodePoint(s) { cp -> if ((isControl(cp) && cp != '\n'.code && cp != '\t'.code) || (isFormat(cp) && cp != ZWJ)) bad = true }
        return if (bad) Cleaned(s, "The instructions have characters that aren't allowed.") else Cleaned(s)
    }

    /** The workspace's blocked topics (`hd/ai.go` 236-254): blank ones dropped, a topic 2 to 100 characters without `<` `>` or a backtick or a control character; no format-character rule. */
    fun workspaceTopics(raw: List<String>): CleanedList {
        val out = mutableListOf<String>()
        for (entry in raw) {
            val t = fields(entry).joinToString(" ")
            if (t.isEmpty()) continue
            val n = count(t)
            var control = false
            forEachCodePoint(t) { if (isControl(it)) control = true }
            if (n < 2 || n > 100 || '<' in t || '>' in t || '`' in t || control) return CleanedList(out, "Each topic is 2 to 100 characters of plain text.")
            if (out.none { it.equals(t, ignoreCase = true) }) out += t
        }
        return if (out.size > 20) CleanedList(out, "Keep it to 20 topics.") else CleanedList(out)
    }

    /** A bot's blocked topics (`cleanTopics`): the bot text rule on each, then 2 characters at least (a blank one is refused, not dropped); case-insensitive repeats dropped; at most 20. */
    fun botTopics(raw: List<String>): CleanedList {
        val out = mutableListOf<String>()
        for (entry in raw) {
            val cleaned = botText("A topic", entry, 100, false)
            if (cleaned.problem != null) return CleanedList(out, cleaned.problem)
            if (count(cleaned.text) < 2) return CleanedList(out, "Each topic is 2 to 100 characters.")
            if (out.none { it.equals(cleaned.text, ignoreCase = true) }) out += cleaned.text
        }
        return if (out.size > 20) CleanedList(out, "Keep it to 20 topics.") else CleanedList(out)
    }

    private val namedTones = listOf("friendly", "professional", "concise")

    /** The workspace tone (`hd/ai.go` 188): empty is friendly, a named tone is lower-cased, free text up to 200 characters without `<` `>` a backtick or a control character. */
    fun tone(raw: String): Cleaned {
        var t = fields(raw).joinToString(" ")
        if (t.isEmpty()) t = "friendly"
        var control = false
        forEachCodePoint(t) { if (isControl(it)) control = true }
        if (count(t) > 200 || '<' in t || '>' in t || '`' in t || control) return Cleaned(t, "The tone is up to 200 characters of plain text.")
        if (t.lowercase() in namedTones) t = t.lowercase()
        return Cleaned(t)
    }

    const val BOT_NAME_MAX = 40

    /** A bot's name: the workspace name rule, then 40 characters (`cleanName`). */
    fun botName(raw: String): Cleaned {
        val text = DisplayName.normalize(raw)
        val problem = DisplayName.problem("The name", raw) ?: if (count(text) > BOT_NAME_MAX) "Keep the name to $BOT_NAME_MAX characters." else null
        return Cleaned(text, problem)
    }

    private val languageTag = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}$")

    /** A BCP 47 tag or empty (the customer's own language). */
    fun language(raw: String): Cleaned {
        val s = trim(raw)
        return if (s.isNotEmpty() && !languageTag.matches(s)) Cleaned(s, "Use a language tag like en, de or pt-BR, or leave it empty.") else Cleaned(s)
    }

    // ---- procedures ----

    /** `cleanProcedureName`: controls and format characters become spaces, then the name is normalised; 1 to 80 characters. Cleaned, never refused for its characters. */
    fun procedureName(raw: String): Cleaned {
        val s = DisplayName.normalize(mapToSpace(validUtf8(raw)))
        return if (s.isEmpty() || count(s) > 80) Cleaned(s, "The name is 1 to 80 characters.") else Cleaned(s)
    }

    /** `cleanProcedureWhen`: one line, controls, format characters and white space all separate words; 3 to 300 characters. */
    fun procedureWhen(raw: String): Cleaned {
        val s = fieldsWhere(validUtf8(raw)) { isSpace(it) || isControl(it) || isFormat(it) }.joinToString(" ")
        val n = count(s)
        return if (n < 3 || n > 300) Cleaned(s, "\"Use this when\" is 3 to 300 characters.") else Cleaned(s)
    }

    /** `cleanProcedureInstructions`: a newline and a tab kept, other controls and format characters (except the joiner) dropped, trimmed; 1 to 8000 characters. */
    fun procedureInstructions(raw: String): Cleaned {
        val kept = StringBuilder()
        forEachCodePoint(lines(validUtf8(raw))) { cp ->
            if (cp == '\n'.code || cp == '\t'.code) kept.appendCodePoint(cp)
            else if (!(isControl(cp) || (isFormat(cp) && cp != ZWJ))) kept.appendCodePoint(cp)
        }
        val s = trim(kept.toString())
        return if (s.isEmpty() || count(s) > 8000) Cleaned(s, "The instructions are 1 to 8000 characters.") else Cleaned(s)
    }

    // ---- knowledge ----

    /** A source's name (`cleanName`): controls and format characters become spaces, then normalised; 1 to 100 characters. */
    fun knowledgeName(raw: String): Cleaned {
        val s = DisplayName.normalize(mapToSpace(raw))
        return if (s.isEmpty()) Cleaned(s, "Give it a name.") else if (count(s) > 100) Cleaned(s, "Keep the name to 100 characters.") else Cleaned(s)
    }

    /** `cleanLine`: controls and format characters become spaces, white space is folded, and the line is cut at 300 characters (the server cuts, it does not refuse). */
    fun cleanLine(raw: String): String {
        val s = fields(mapToSpace(raw)).joinToString(" ")
        if (count(s) <= 300) return s
        return trim(s.substring(0, s.offsetByCodePoints(0, 300)))
    }

    fun snippetQuestion(raw: String): Cleaned {
        val q = cleanLine(raw)
        return if (count(q) < 3) Cleaned(q, "The question is 3 to 300 characters.") else Cleaned(q)
    }

    fun snippetAnswer(raw: String): Cleaned {
        val a = trim(validUtf8(lines(raw)))
        val n = count(a)
        return if (n < 1 || n > 4000) Cleaned(a, "The answer is 1 to 4,000 characters.") else Cleaned(a)
    }

    /** Include and exclude path prefixes (`prefixes`): at most 20, each a path (an address is cut to its path), no space, `?` or `#`, at most 200 characters; repeats dropped. */
    fun prefixes(raw: List<String>): CleanedList {
        if (raw.size > 20) return CleanedList(emptyList(), "Keep it to 20 paths.")
        val out = mutableListOf<String>()
        for (entry in raw) {
            var p = trim(entry)
            if (p.isEmpty()) continue
            val host = runCatching { URI(p).host }.getOrNull()
            if (host != null) p = runCatching { URI(p).rawPath.orEmpty() }.getOrDefault("")
            if (!p.startsWith("/")) p = "/$p"
            var space = false
            forEachCodePoint(p) { if (isSpace(it)) space = true }
            if (count(p) > 200 || space || '?' in p || '#' in p) return CleanedList(out, "Use paths such as /docs: no spaces, no ? or #.")
            if (p !in out) out += p
        }
        return CleanedList(out)
    }

    // ---- tests ----

    /** `cleanTestName`: controls and format characters become spaces, normalised, cut at 100 characters with an ellipsis. */
    fun testName(raw: String): String {
        val s = DisplayName.normalize(mapToSpace(raw))
        if (count(s) <= 100) return s
        return trim(s.substring(0, s.offsetByCodePoints(0, 99))) + "…"
    }

    /** What is wrong with one message of a test (its role and its text), for the row that holds it. */
    fun testMessageProblem(role: String, text: String): String? {
        if (role != "visitor" && role != "agent") return "Each message is from the visitor or the agent."
        val t = trim(validUtf8(text))
        return if (t.isEmpty() || count(t) > 4000) "Each message is 1 to 4,000 characters." else null
    }

    /** What is wrong with a test's conversation (`cleanMessages`): 1 to 6 messages of 1 to 4000 characters, each from the visitor or the agent, the last the visitor's. */
    fun testMessagesProblem(rows: List<Pair<String, String>>): String? {
        if (rows.size !in 1..6) return "A test has 1 to 6 messages."
        for ((role, text) in rows) {
            if (role != "visitor" && role != "agent") return "Each message is from the visitor or the agent."
            val t = trim(validUtf8(text))
            if (t.isEmpty() || count(t) > 4000) return "Each message is 1 to 4,000 characters."
        }
        return if (rows.last().first != "visitor") "The last message must be the visitor's." else null
    }

    private val toolKey = Regex("^[a-zA-Z0-9_-]{1,64}$")
    private val expectationKinds = listOf("mentions", "not_mentions", "handoff", "no_handoff", "uses_tool", "cites_knowledge", "uses_procedure")

    /** One expectation (`cleanExpectations`): the value's rule per kind; a kind with no value has its value cleared. */
    fun expectation(kind: String, raw: String): Cleaned {
        val v = fields(validUtf8(raw)).joinToString(" ")
        return when (kind) {
            "mentions", "not_mentions" -> if (v.isEmpty() || count(v) > 1000) Cleaned(v, "Say what the answer should or shouldn't convey, in 1 to 1,000 characters.") else Cleaned(v)
            "uses_tool" -> if (!toolKey.matches(v)) Cleaned(v, "Choose the tool.") else Cleaned(v)
            "uses_procedure" -> if (!Ids.ok(v)) Cleaned(v, "Choose the procedure.") else Cleaned(v)
            "handoff", "no_handoff", "cites_knowledge" -> Cleaned("")
            else -> Cleaned(v, "That isn't a kind of expectation.")
        }
    }

    /** The expectations of a test as the server keeps them: 1 to 10 (counted before repeats go), repeats dropped, never both a handoff and no handoff. */
    fun expectations(raw: List<Pair<String, String>>): CleanedPairs {
        if (raw.size !in 1..10) return CleanedPairs(emptyList(), "A test has 1 to 10 expectations.")
        val out = mutableListOf<Pair<String, String>>()
        val seen = mutableSetOf<String>()
        for ((kind, value) in raw) {
            if (kind !in expectationKinds) return CleanedPairs(out, "That isn't a kind of expectation.")
            val cleaned = expectation(kind, value)
            if (cleaned.problem != null) return CleanedPairs(out, cleaned.problem)
            if (seen.add(kind + "\u0000" + cleaned.text.lowercase())) out += kind to cleaned.text
        }
        if ("handoff\u0000" in seen && "no_handoff\u0000" in seen) return CleanedPairs(out, "A test can't expect both a handoff and no handoff.")
        return CleanedPairs(out)
    }
}
