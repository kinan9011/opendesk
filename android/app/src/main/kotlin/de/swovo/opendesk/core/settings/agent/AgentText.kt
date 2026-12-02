package de.swovo.opendesk.core.settings.agent

import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.StepUp

/**
 * Fixed lines the agent pages say where the server's own words carry the workspace's data (a `bot_in_use` detail names widgets, mailbox addresses and key names): the code is mapped to
 * a local line, and the page shows what answers as the bot from the bot's own `usage`, as plain text (lesson 51).
 */
object AgentText {
    const val BOT_IS_DEFAULT = "The default bot can't be deleted. Make another bot the default first."
    const val BOT_IN_USE = "This bot still answers on a widget, a mailbox, an API key or a procedure, or has replies waiting to send. Pick another bot there first, or wait for the replies."

    const val AI_DISABLED = "AI isn't set up on this server, so nothing here can be changed."

    const val PLAY_BUSY = "The AI provider is busy. Try again in a moment."
    const val PLAY_REFUSED = "The model declined this message."
    const val PLAY_UNAVAILABLE = "The AI provider couldn't answer. Try again."
    const val PLAY_NO_FUNDS = "The AI provider account behind this workspace's key is out of funds. Fix it in the AI settings."
    const val PLAY_KEY = "The AI provider rejected this workspace's key. Fix it in the AI settings."
    const val PLAY_RATE = "Too many tries. Wait a minute and try again."
    const val PLAY_INVALID = "That message can't be sent."
    const val PLAY_GENERIC = "The agent couldn't answer. Try again."
    const val PLAY_CUT = "The answer was cut off before it finished. Send it again."
    const val RUN_ACTIVE = "Tests are already running. Wait for that run to finish or stop it."
    const val NO_TESTS = "Add a test first."
    const val RUN_RATE = "Too many test runs. Try again later."
    const val TEST_GONE = "One of the tests is gone. Reload and try again."
    const val TOOL_UNKNOWN = "That tool isn't offered by this server any more. Read the tools again."
    const val TOOL_CONFLICT = "The server changed while saving. Reload and try again."
    const val KNOWLEDGE_SYNCING = "It is already syncing. Wait for it to finish."
    const val KNOWLEDGE_LIMIT = "This workspace reached a limit on knowledge sources, documents or text. Remove some first."

    /** The words for a tool server's status: the app's own, for the code. The server's `error` is never shown beside it. */
    fun toolStatus(status: String?): String = when (status) {
        "connected" -> "Connected"
        "needs_auth" -> "Needs sign-in on the web"
        "error" -> "Couldn't connect"
        "connecting" -> "Connecting"
        else -> "Unknown"
    }

    /** The line for a playground failure, by the server's code (the server's own words are never shown: the stream carries the problem body of whatever went wrong). */
    fun playLine(code: String?, status: Int = 0): String = when {
        code == "ai_disabled" -> AI_DISABLED
        code == "rate_limited" || status == 429 -> PLAY_RATE
        code == "ai_busy" -> PLAY_BUSY
        code == "ai_refused" -> PLAY_REFUSED
        code == "ai_bad_output" || code == "ai_unavailable" -> PLAY_UNAVAILABLE
        code == "ai_key_no_funds" -> PLAY_NO_FUNDS
        code == "ai_key_rejected" -> PLAY_KEY
        code == "validation_failed" -> PLAY_INVALID
        else -> PLAY_GENERIC
    }

    private val entities = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")
    private val blockEnds = setOf("p", "div", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "ul", "ol", "pre")

    /** [answerText] of the server's html, or [fallback] when the html was not empty but had no text in it (what had streamed). The html is only ever an argument of this. */
    fun answerTextOr(html: String, fallback: String): String = answerText(html).ifEmpty { if (html.isEmpty()) "" else fallback }

    /**
     * The text of an answer the server sent as sanitised HTML: tags dropped, block ends and `<br>` as line breaks, a few entities decoded, nothing rendered. One forward pass that looks at no more than
     * a bound of its input (a hostile page of `<` is linear), cut at [max] characters. Everything else goes through [de.swovo.opendesk.core.settings.PlainText.block].
     */
    fun answerText(html: String, max: Int = de.swovo.opendesk.core.settings.PlainText.BLOCK_MAX): String {
        val limit = minOf(html.length, max * 8 + 64)
        val out = StringBuilder(minOf(limit, max + 16))
        var i = 0
        while (i < limit && out.length < max + 16) {
            val c = html[i]
            if (c == '<') {
                val end = html.indexOf('>', i)
                if (end < 0 || end >= limit + 4096) break
                var j = i + 1
                val closing = j < end && html[j] == '/'
                if (closing) j++
                val nameStart = j
                while (j < end && html[j].isLetterOrDigit()) j++
                val name = html.substring(nameStart, j).lowercase()
                if (name == "br" || (closing && name in blockEnds)) out.append('\n')
                i = end + 1
                if (!closing && (name == "script" || name == "style")) {
                    val close = html.indexOf("</$name", i, ignoreCase = true)
                    if (close < 0) break
                    val closeEnd = html.indexOf('>', close)
                    if (closeEnd < 0) break
                    i = closeEnd + 1
                }
            } else if (c == '&') {
                val semi = html.indexOf(';', i)
                val decoded = if (semi in (i + 2)..(i + 9)) html.substring(i + 1, semi).let { e ->
                    entities[e] ?: if (e.startsWith("#")) (e.drop(1).let { n -> if (n.startsWith("x", ignoreCase = true)) n.drop(1).toIntOrNull(16) else n.toIntOrNull() })?.takeIf { it in 32..0x10FFFF && it !in 0xD800..0xDFFF }?.let { String(Character.toChars(it)) } else null
                } else null
                if (decoded != null) { out.append(decoded); i = semi + 1 } else { out.append('&'); i++ }
            } else { out.append(c); i++ }
        }
        return de.swovo.opendesk.core.settings.PlainText.block(out.toString(), max)
    }

    /** The code of the server's refusal, also through a sign-in retry. */
    fun codeOf(failure: Throwable): String? = (((failure as? StepUp.FailedException)?.error ?: failure) as? ApiError)?.problemCode

    /** The line for a failure: the fixed line of its code when [mapped] has one, otherwise the app's own wording for the failure. */
    fun line(failure: Throwable, mapped: Map<String, String>): String = codeOf(failure)?.let { mapped[it] } ?: failure.userMessage
}
