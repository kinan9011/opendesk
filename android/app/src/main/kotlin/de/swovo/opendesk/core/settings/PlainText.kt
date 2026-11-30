package de.swovo.opendesk.core.settings

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Text from the server shown as text: one line, no control, bidirectional override or zero-width characters, bounded. Linear in its input. */
object PlainText {
    const val DEFAULT_MAX = 300

    fun clean(raw: String?, max: Int = DEFAULT_MAX): String {
        if (raw.isNullOrEmpty()) return ""
        val out = StringBuilder(minOf(raw.length, max + 1))
        var pendingSpace = false
        var i = 0
        val limit = minOf(raw.length, max * 4 + 16) // a bound on what is looked at, not only on what is kept
        while (i < limit && out.length < max) {
            val c = raw[i++]
            val skip = c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' || c in '\u200B'..'\u200F' || c == '\u2060' || c == '\uFEFF' || c == '\u00AD'
            if (skip) continue
            if (c.isWhitespace() || Character.isISOControl(c)) { pendingSpace = out.isNotEmpty(); continue }
            if (pendingSpace) { out.append(' '); pendingSpace = false; if (out.length >= max) break }
            out.append(c)
        }
        val truncated = i < raw.length
        return if (truncated) out.toString().trimEnd() + "…" else out.toString()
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
