package de.swovo.opendesk.core.settings

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Text from the server shown as text: one line, no control, bidirectional override or zero-width characters, bounded. Linear in its input. */
object PlainText {
    const val DEFAULT_MAX = 300

    /**
     * Characters that are never drawn: every Unicode format character (category Cf: the bidirectional controls, the Arabic letter mark, zero-width marks, the word joiner, the invisible operators, the
     * interlinear annotation marks, the byte-order mark, the soft hyphen, the tag characters), looked at by code point. The one exception is the zero-width joiner U+200D, exactly as Go's `plainText`
     * (`bots.go`: `unicode.In(r, unicode.Cf) && r != '\u200d'`) allows it, so an emoji sequence is whole; the zero-width non-joiner is a format character and goes.
     */
    private fun hidden(cp: Int) = cp != 0x200D && Character.getType(cp) == Character.FORMAT.toInt()

    /** A cut never leaves half of a surrogate pair behind. */
    private fun StringBuilder.noHalfPair() { if (isNotEmpty() && last().isHighSurrogate()) setLength(length - 1) }

    fun clean(raw: String?, max: Int = DEFAULT_MAX): String {
        if (raw.isNullOrEmpty()) return ""
        val out = StringBuilder(minOf(raw.length, max + 1))
        var pendingSpace = false
        var i = 0
        val limit = minOf(raw.length, max * 4 + 16) // a bound on what is looked at, not only on what is kept
        while (i < limit && out.length < max) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            if (hidden(cp)) continue
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp)) { pendingSpace = out.isNotEmpty(); continue }
            if (pendingSpace) { out.append(' '); pendingSpace = false; if (out.length >= max) break }
            out.appendCodePoint(cp)
        }
        if (out.length > max) out.setLength(max)
        out.noHalfPair()
        val truncated = i < raw.length
        return if (truncated) out.toString().trimEnd() + "…" else out.toString()
    }

    const val BLOCK_MAX = 8000

    /**
     * Text with lines (an instruction, an answer, a check's reason) shown as text: [clean]'s stripping, but a newline stays (CR and CRLF are one), a run of blank lines is one blank line,
     * a tab and any other control is a space, every line is trimmed. Linear in its input and looked at only up to a bound; cut at [max] characters with an ellipsis.
     */
    fun block(raw: String?, max: Int = BLOCK_MAX): String {
        if (raw.isNullOrEmpty()) return ""
        val out = StringBuilder(minOf(raw.length, max + 1))
        var pendingSpace = false
        var breaks = 0
        var i = 0
        val limit = minOf(raw.length, max * 4 + 16)
        while (i < limit && out.length < max) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            if (hidden(cp)) continue
            if (cp == '\n'.code || cp == '\r'.code) {
                if (cp == '\r'.code && i < raw.length && raw[i] == '\n') i++
                breaks++
                pendingSpace = false
                continue
            }
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp) || Character.isISOControl(cp)) { pendingSpace = true; continue }
            if (out.isNotEmpty()) {
                if (breaks > 0) out.append("\n".repeat(minOf(breaks, 2))) else if (pendingSpace) out.append(' ')
            }
            breaks = 0
            pendingSpace = false
            out.appendCodePoint(cp)
        }
        if (out.length > max) out.setLength(max)
        out.noHalfPair()
        return if (i < raw.length && out.isNotEmpty()) out.toString().trimEnd() + "…" else out.toString()
    }

    /** `key: value` lines from a metadata map of a log row: values cleaned and bounded, at most [maxLines] lines. */
    fun lines(values: Map<String, String?>, maxLines: Int = 12): List<String> =
        values.entries.take(maxLines).map { (k, v) -> clean(k, 40) + ": " + clean(v, 200) }
}

/** An address a person typed that the server will call (a webhook): the shape only. The server decides what it may reach. */
object OutboundUrl {
    const val MAX = 2048
    const val REFUSED = "That address was refused. Use a public https address."

    fun check(raw: String): HttpUrl? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > MAX || text.any { it.isISOControl() || it.isWhitespace() }) return null
        if (!text.startsWith("https://", ignoreCase = true)) return null
        val url = text.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.host.isEmpty()) return null
        return url
    }
}
