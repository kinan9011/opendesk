package de.swovo.opendesk.ui.ticket.email

import okhttp3.HttpUrl

/** Which images a message's document may load. [All] is set per message, only after the reader asks for them. */
enum class ImageMode { OwnOnly, All }

/** Colours of the surrounding app, as CSS hex, so a message reads in the app's light or dark theme. */
data class EmailTheme(val fg: String, val link: String, val quote: String, val dark: Boolean)

/**
 * The document a message is shown in. The policy sits first in the head, so whatever the stored
 * HTML adds can only narrow it. No script runs (the WebView has JavaScript off and the policy
 * forbids it), nothing outside the app's own files and `data:` images loads until the reader asks,
 * and forms, frames, fonts, media and base URLs are refused (web/src/lib/sanitize.ts, the same invariant).
 */
object EmailDocument {
    fun origin(url: HttpUrl): String = url.scheme + "://" + url.host + if (url.port == HttpUrl.defaultPort(url.scheme)) "" else ":${url.port}"

    fun csp(images: ImageMode, apiOrigin: HttpUrl): String {
        val img = if (images == ImageMode.All) "data: https:" else "data: ${origin(apiOrigin)}"
        return "default-src 'none'; img-src $img; style-src 'unsafe-inline'; font-src 'none'; media-src 'none'; " +
            "frame-src 'none'; connect-src 'none'; object-src 'none'; script-src 'none'; form-action 'none'; base-uri 'none'"
    }

    /** [extraCss] is the reader's own rules for a document that is not an email (an article, a wiki page); it follows the base rules and cannot widen the policy above it. */
    fun build(bodyHtml: String, theme: EmailTheme, images: ImageMode, apiOrigin: HttpUrl, extraCss: String = ""): String =
        """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<meta http-equiv="Content-Security-Policy" content="${csp(images, apiOrigin)}">
<style>
html,body{margin:0;padding:0;background:transparent;color:${theme.fg};font:15px/1.5 sans-serif;overflow-wrap:anywhere;word-break:break-word}
a{color:${theme.link}}img{max-width:100%;height:auto}table{max-width:100%}pre{white-space:pre-wrap}
blockquote{margin:8px 0;padding-left:12px;border-left:3px solid ${theme.quote};color:${theme.quote}}
[data-type=mention]{background:rgba(59,130,246,.16);color:${theme.link};border-radius:5px;padding:0 .3em}
$extraCss</style></head><body>$bodyHtml</body></html>"""

    private val remote = Regex("""<img\b[^>]*\bsrc\s*=\s*["']?\s*(https?:|//)|url\s*\(|<link\b|@import""", RegexOption.IGNORE_CASE)

    /** A hint for the "Load images" banner only: never what keeps an image from loading (the policy and the request gate do that). */
    fun mayHoldRemoteContent(bodyHtml: String): Boolean = remote.containsMatchIn(bodyHtml)
}
