package de.swovo.opendesk.core.support

/**
 * Plain text to the HTML a reply carries, and stored HTML back to text for a field or a preview.
 * Everything typed is escaped, so what a person writes is only ever text; the API's own sanitizer
 * and templating handle the rest (contracts/templates.md: the client never fills `{{ }}`).
 */
object HtmlText {
    fun escape(text: String): String = buildString(text.length + 16) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(c)
        }
    }

    /** Paragraphs split on blank lines, single newlines become `<br>`. Empty text is an empty string. */
    fun fromPlain(text: String): String {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim('\n')
        if (normalized.isBlank()) return ""
        return normalized.split(Regex("\n{2,}")).joinToString("") { paragraph ->
            "<p>" + paragraph.split('\n').joinToString("<br>") { escape(it) } + "</p>"
        }
    }

    /** Text of stored HTML: tags dropped, block ends and `<br>` as line breaks, the common entities decoded. */
    fun toPlain(html: String): String {
        var out = html
            .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), "")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|li|tr|h[1-6]|blockquote)>"), "\n")
            .replace(Regex("(?s)<[^>]*>"), "")
        out = out.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        return out.replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
