package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MessageKind

/** What is being typed at the caret that opens a list: `{{` in a reply, `@` in a note. [start] to [end] is the text a choice replaces. */
sealed interface ComposerToken {
    val query: String
    val start: Int
    val end: Int
}

data class VariableToken(override val query: String, override val start: Int, override val end: Int) : ComposerToken
data class MentionToken(override val query: String, override val start: Int, override val end: Int) : ComposerToken

/** A ticket variable to offer: its key and the value it has for this ticket (shown, never inserted). */
data class VariableChoice(val key: String, val value: String)

/**
 * The lists of the reply bar: `{{` offers the ticket's variables (`TicketStore.loadVariables`) in a reply, `@` offers teammates in a note
 * (the web's `suggestions.tsx`, iOS `ComposerToken`). A variable is inserted as its `{{ key }}` tag, for the server to fill when the reply is sent
 * (contracts/templates.md); a mention carries the id of the member picked from the list and never one typed.
 */
object ComposerSuggestions {
    private const val MAX_VARIABLES = 8
    private const val MAX_MEMBERS = 6
    private const val OPEN = "{{"
    private val MENTION = Regex("""(^|\s)@([\p{L}\p{N}._-]{0,30})\z""")
    private val KEY = Regex("^[A-Za-z0-9_.]{1,80}$")

    /** The token the caret is at the end of, for the kind of message being written; null when no list should be open. */
    fun token(text: String, caret: Int, kind: MessageKind): ComposerToken? {
        if (caret < 0 || caret > text.length) return null
        val before = text.substring(0, caret)
        return when (kind) {
            MessageKind.Reply -> variableToken(before)
            MessageKind.Note -> MENTION.find(before)?.let { MentionToken(it.groupValues[2], it.range.first + it.groupValues[1].length, caret) }
            else -> null
        }
    }

    /** The last two braces before the caret, then spaces, then only the letters, digits, `_` and `.` of a key: a variable being typed. The client only detects it; the server fills it. */
    private fun variableToken(before: String): VariableToken? {
        val open = before.lastIndexOf(OPEN)
        if (open < 0) return null
        val rest = before.substring(open + OPEN.length).trimStart()
        return if (rest.all { it.code < 128 && (it.isLetterOrDigit() || it == '_' || it == '.') }) VariableToken(rest, open, before.length) else null
    }

    /** The variables whose key holds [query], by key, with the value each has for this ticket. */
    fun variables(values: Map<String, String>, query: String): List<VariableChoice> =
        values.entries.filter { KEY.matches(it.key) && it.key.contains(query, ignoreCase = true) }.sortedBy { it.key }.take(MAX_VARIABLES).map { VariableChoice(it.key, it.value) }

    /** The teammates whose name holds [query] or whose address starts with it; a viewer cannot be mentioned (the web's rule). */
    fun members(members: List<Member>, query: String): List<Member> =
        members.filter { it.role.canWrite && it.user.name.isNotBlank() }
            .filter { query.isEmpty() || it.user.name.contains(query, ignoreCase = true) || it.user.email?.startsWith(query, ignoreCase = true) == true }
            .take(MAX_MEMBERS)

    /** Replaces the token with the tag of [key]; null when the token is no longer in the text or the key is not a plain variable name. */
    fun insertVariable(text: String, spans: List<RichSpan>, token: VariableToken, key: String): Edited? {
        if (!KEY.matches(key) || token.start < 0 || !text.startsWith(OPEN, token.start) || token.end > text.length || token.end < token.start + OPEN.length) return null
        val tag = "$OPEN $key }}"
        return RichText.replace(text, spans, token.start, token.end, tag)
    }

    /**
     * Replaces the token with `@Name` and a mention of [member], whose id is the one from the member list. Null for a viewer, a member with no name,
     * or a token that is no longer in the text. A space follows unless one does already, and the caret goes after it.
     */
    fun insertMention(text: String, spans: List<RichSpan>, token: MentionToken, member: Member): Edited? {
        val name = member.user.name.replace(Regex("\\s+"), " ").trim()
        if (!member.role.canWrite || name.isEmpty() || token.start < 0 || token.end > text.length || token.end <= token.start || text[token.start] != '@') return null
        val label = "@$name"
        val after = text.substring(token.end)
        val edit = RichText.replace(text, spans, token.start, token.end, label + if (after.isEmpty() || !after[0].isWhitespace()) " " else "")
        val to = token.start + label.length
        return Edited(edit.text, (edit.spans + RichSpan(token.start, to, SpanKind.Mention, member.user.id)).sortedWith(compareBy({ it.start }, { it.kind.ordinal })), to + 1)
    }
}
