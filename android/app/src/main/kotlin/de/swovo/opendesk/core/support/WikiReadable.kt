package de.swovo.opendesk.core.support

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A stored wiki body (contracts/wiki.md "Blocks") made readable by the sandboxed host, which runs no script and loads no frame: the blocks the
 * web app draws itself (files, media, bookmarks, embeds, equations, subpages, databases, ticket lists, synced blocks, buttons) become a plain
 * link or a line of text. Everything else is kept as stored (the server sanitizes it before storage and the host's CSP and request gate still
 * apply). One pass over the string, never recursive: the input is capped at [MAX_INPUT], the output at [MAX_OUTPUT], a tag at [MAX_TAG]
 * characters. Every value taken from an attribute is escaped, and a link is built only from an https address without user information or from an
 * attachment path of the instance (`/v1/attachments/<id>`); anything else becomes text.
 */
object WikiReadable {
    const val MAX_INPUT = 600_000
    const val MAX_OUTPUT = 1_200_000
    const val MAX_TAG = 8_192

    private val leaves = setOf("file", "video", "audio", "bookmark", "embed", "subpage", "database", "tickets", "transclusion", "button", "toc", "block-math")

    /** [titles] names pages by id for the subpage, database and synced blocks. */
    fun readable(html: String, apiOrigin: HttpUrl, titles: Map<String, String> = emptyMap()): String {
        if (html.length > MAX_INPUT) return "<p>This page is too large to show here. Open it on the web.</p>"
        val out = StringBuilder(html.length + 64)
        var skipName: String? = null
        var skipDepth = 0
        var pos = 0
        // The next `>` is looked up once per stretch, never once per `<`, so the scan stays linear however many `<` have no end.
        var gt = -2
        while (pos < html.length) {
            if (out.length > MAX_OUTPUT) { out.append("<p>The rest of this page is not shown.</p>"); break }
            val open = html.indexOf('<', pos)
            if (open < 0) { if (skipName == null) out.append(html, pos, html.length); break }
            if (skipName == null && open > pos) out.append(html, pos, open)
            if (html.startsWith("<!--", open)) {
                val end = html.indexOf("-->", open + 4)
                pos = if (end < 0) html.length else end + 3
                continue
            }
            if (gt != -1 && gt < open) gt = html.indexOf('>', open + 1)
            if (gt == -2) gt = html.indexOf('>', open + 1)
            val close = if (gt >= 0 && gt - open <= MAX_TAG) gt else -1
            if (close < 0) { if (skipName == null) out.append("&lt;"); pos = open + 1; continue }
            val tag = html.substring(open + 1, close)
            pos = close + 1
            val closing = tag.startsWith("/")
            val body = if (closing) tag.substring(1).trimStart() else tag
            val nameEnd = body.indexOfFirst { it.isWhitespace() || it == '/' }.let { if (it < 0) body.length else it }
            val name = body.substring(0, nameEnd).lowercase()
            val selfClosing = !closing && tag.endsWith("/")
            if (skipName != null) {
                if (name == skipName) {
                    if (closing) { skipDepth--; if (skipDepth == 0) skipName = null } else if (!selfClosing) skipDepth++
                }
                continue
            }
            if (closing) { out.append('<').append(tag).append('>'); continue }
            // A start tag whose attributes cannot be read is dropped, never passed on half understood.
            val attributes = HtmlAttributes.parse(body.substring(nameEnd).removeSuffix("/")) ?: continue
            val type = attributes["data-type"]
            val replacement = when {
                name == "div" && type in leaves -> leaf(type!!, attributes, apiOrigin, titles)
                name == "span" && type == "inline-math" -> "<code>" + HtmlText.escape(decode(attributes["data-latex"])) + "</code>"
                else -> null
            }
            if (replacement == null) { out.append('<').append(tag).append('>'); continue }
            out.append(replacement)
            if (!selfClosing) { skipName = name; skipDepth = 1 }
        }
        return out.toString()
    }

    private fun decode(value: String?): String = value?.let(KbMarkdown::decodeEntities).orEmpty()

    private fun leaf(type: String, a: Map<String, String>, apiOrigin: HttpUrl, titles: Map<String, String>): String {
        fun title(id: String?, fallback: String) = HtmlText.escape(id?.takeIf(Ids::ok)?.let { titles[it] }?.takeIf { it.isNotBlank() } ?: fallback)
        fun page(id: String?, label: String): String =
            if (Ids.ok(id)) "<p><a href=\"/wiki/$id\">$label</a></p>" else "<p>$label</p>"
        return when (type) {
            "file", "video", "audio" -> {
                val label = HtmlText.escape(decode(a["data-name"]).ifBlank { type.replaceFirstChar { it.uppercase() } })
                val url = safeUrl(decode(a["data-src"]), apiOrigin)
                if (url != null) "<p><a href=\"${HtmlText.escape(url)}\">$label</a></p>" else "<p>$label</p>"
            }
            "bookmark" -> {
                val url = safeUrl(decode(a["data-url"]), apiOrigin)?.takeIf { it.startsWith("https://") }
                val label = HtmlText.escape(decode(a["data-title"]).ifBlank { url.orEmpty() }.ifBlank { "Link" })
                val description = decode(a["data-description"]).let { if (it.isBlank()) "" else "<br>" + HtmlText.escape(it.take(300)) }
                if (url != null) "<p><a href=\"${HtmlText.escape(url)}\">$label</a>$description</p>" else "<p>$label$description</p>"
            }
            "embed" -> {
                val url = safeUrl(decode(a["data-url"]), apiOrigin)?.takeIf { it.startsWith("https://") }
                if (url != null) "<p><a href=\"${HtmlText.escape(url)}\">${HtmlText.escape(url)}</a></p>" else "<p>Embedded content</p>"
            }
            "subpage" -> page(a["data-id"], "Subpage: " + title(a["data-id"], "page"))
            "database" -> page(a["data-id"], "Database: " + title(a["data-id"], "database"))
            "transclusion" -> page(a["data-id"], "Synced from " + title(a["data-id"], "another page"))
            "tickets" -> "<p>A list of tickets. Open this page on the web to see it.</p>"
            "button" -> "<p>" + HtmlText.escape(decode(a["data-label"]).ifBlank { "Button" }.take(100)) + "</p>"
            "block-math" -> "<pre>" + HtmlText.escape(decode(a["data-latex"])) + "</pre>"
            "toc" -> ""
            else -> ""
        }
    }

    /** An https address without user information, or an attachment path of the instance made whole; anything else is null. */
    fun safeUrl(raw: String, apiOrigin: HttpUrl): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.any { it.isISOControl() }) return null
        if (value.startsWith("/")) {
            val url = apiOrigin.resolve(value) ?: return null
            return if (url.host == apiOrigin.host && url.port == apiOrigin.port && url.scheme == apiOrigin.scheme && url.encodedPath.startsWith("/v1/attachments/") && url.encodedPath.length > "/v1/attachments/".length) url.toString() else null
        }
        val url = value.toHttpUrlOrNull() ?: return null
        return if (url.isHttps && url.username.isEmpty() && url.password.isEmpty()) url.toString() else null
    }

    private val database = Regex("""<div\b[^>]{0,2000}\bdata-type\s*=\s*["']database["'][^>]{0,2000}>""", RegexOption.IGNORE_CASE)
    private val dataId = Regex("""\bdata-id\s*=\s*["']([A-Za-z0-9_-]{1,64})["']""")

    /** The databases the body shows, in order. */
    fun databaseIds(html: String): List<String> {
        if (html.length > MAX_INPUT) return emptyList()
        return database.findAll(html).mapNotNull { dataId.find(it.value)?.groupValues?.get(1) }.distinct().take(20).toList()
    }

    /** Nothing to read: no text, and no image, divider or block. */
    fun isBlank(html: String): Boolean {
        if (html.length > MAX_INPUT) return false
        if (Regex("<(img|hr|table|pre|iframe)\\b|data-type\\s*=", RegexOption.IGNORE_CASE).containsMatchIn(html)) return false
        return HtmlText.toPlain(html).isBlank()
    }
}
