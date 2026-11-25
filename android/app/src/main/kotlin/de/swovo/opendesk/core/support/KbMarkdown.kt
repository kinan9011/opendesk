package de.swovo.opendesk.core.support

/**
 * The text form of a stored body: a small, strict markdown (headings 1 to 3, paragraphs with line breaks, bold, italic, inline code, links,
 * bullet and numbered lists, quotes, code blocks and rules) that maps one to one onto the HTML the knowledge base stores.
 *
 * [toMarkdown] answers null whenever the stored HTML has anything the markdown cannot carry (images, tables, nested lists, attributes, unknown
 * tags, blocks of the wiki) and also when converting back would not give the same document. The body is then shown read-only and edited on
 * the web, so nothing is ever lost. Every scan is a single pass or bounded: input over [MAX_HTML] has no markdown form, and a paragraph over
 * [MAX_INLINE] characters is taken as plain text (so markup in it fails the round trip and the body stays read-only).
 */
object KbMarkdown {
    const val MAX_HTML = 200_000
    const val MAX_INLINE = 4_000

    // Markdown to HTML

    /** Scan steps one document may spend on inline markup: past it the rest of the document is plain text, deterministically. */
    private class Budget(var left: Long = 2_000_000L)

    fun toHtml(markdown: String): String {
        val budget = Budget()
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n")
        val out = StringBuilder()
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.isEmpty()) { i++; continue }
            if (trimmed.startsWith("```")) {
                val language = trimmed.drop(3).trim()
                val code = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) { code += lines[i]; i++ }
                i++
                val attribute = if (language.isEmpty()) "" else " class=\"language-${HtmlText.escape(language)}\""
                out.append("<pre><code$attribute>").append(HtmlText.escape(code.joinToString("\n"))).append("</code></pre>")
                continue
            }
            if (trimmed == "---" || trimmed == "***") { out.append("<hr>"); i++; continue }
            val head = heading(trimmed)
            if (head != null) {
                out.append("<h${head.first}>").append(inline(head.second, budget)).append("</h${head.first}>")
                i++
                continue
            }
            if (bullet(trimmed) != null) {
                val items = mutableListOf<String>()
                while (i < lines.size) { items += bullet(lines[i].trim()) ?: break; i++ }
                out.append("<ul>").append(items.joinToString("") { "<li>" + inline(it, budget) + "</li>" }).append("</ul>")
                continue
            }
            if (ordered(trimmed) != null) {
                val items = mutableListOf<String>()
                while (i < lines.size) { items += ordered(lines[i].trim()) ?: break; i++ }
                out.append("<ol>").append(items.joinToString("") { "<li>" + inline(it, budget) + "</li>" }).append("</ol>")
                continue
            }
            if (trimmed.startsWith(">")) {
                val paragraphs = mutableListOf(mutableListOf<String>())
                while (i < lines.size) {
                    val current = lines[i].trim()
                    if (!current.startsWith(">")) break
                    var rest = current.drop(1)
                    if (rest.startsWith(" ")) rest = rest.drop(1)
                    val text = rest.trim()
                    if (text.isEmpty()) { if (paragraphs.last().isNotEmpty()) paragraphs += mutableListOf<String>() } else paragraphs.last() += text
                    i++
                }
                out.append("<blockquote>")
                paragraphs.filter { it.isNotEmpty() }.forEach { out.append("<p>").append(it.joinToString("<br>") { l -> inline(l, budget) }).append("</p>") }
                out.append("</blockquote>")
                continue
            }
            val paragraph = mutableListOf<String>()
            while (i < lines.size) {
                val current = lines[i].trim()
                if (current.isEmpty() || (paragraph.isNotEmpty() && startsBlock(current))) break
                paragraph += current
                i++
            }
            out.append("<p>").append(paragraph.joinToString("<br>") { inline(it, budget) }).append("</p>")
        }
        return out.toString()
    }

    /** The only addresses a link may have: https, mailto, tel, or a path of the app (one slash, not `//`). Anything else keeps its text and loses the link. */
    fun safeHref(url: String): Boolean {
        if (url.isEmpty() || url.length > 2000 || url.any { it.isISOControl() || it == ' ' }) return false
        val lower = url.lowercase()
        return lower.startsWith("https://") || lower.startsWith("mailto:") || lower.startsWith("tel:") || (url.startsWith("/") && !url.startsWith("//"))
    }

    private fun startsBlock(line: String) =
        line.startsWith("```") || line == "---" || line == "***" || heading(line) != null || bullet(line) != null || ordered(line) != null || line.startsWith(">")

    private fun heading(line: String): Pair<Int, String>? {
        for (level in 3 downTo 1) {
            val marker = "#".repeat(level) + " "
            if (line.startsWith(marker)) {
                val text = line.drop(marker.length).trim()
                return if (text.isEmpty()) null else level to text
            }
        }
        return null
    }

    private fun bullet(line: String): String? = if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")) line.drop(2).trim() else null

    internal fun ordered(line: String): String? {
        var digits = 0
        while (digits < line.length && line[digits] in '0'..'9') digits++
        if (digits == 0 || digits >= 4 || digits >= line.length || (line[digits] != '.' && line[digits] != ')')) return null
        if (digits + 1 >= line.length || line[digits + 1] != ' ') return null
        return line.substring(digits + 2).trim()
    }

    /** Characters a backslash makes literal. */
    private val escapable = setOf('\\', '`', '*', '[', ']', '#', '>', '-', '+', '.', ')')

    /** Inline markdown to HTML: `**bold**`, `*italic*`, `` `code` ``, `[text](url)` and backslash escapes. */
    private fun inline(text: String, budget: Budget): String {
        if (text.length > MAX_INLINE) return HtmlText.escape(text)
        val chars = text.toCharArray()
        val out = StringBuilder()
        var i = 0
        while (i < chars.size) {
            val c = chars[i]
            if (c == '\\' && i + 1 < chars.size && chars[i + 1] in escapable) { out.append(HtmlText.escape(chars[i + 1].toString())); i += 2; continue }
            if (c == '`') {
                val close = find("`", chars, i + 1, budget, plain = true)
                if (close != null && close > i + 1) { out.append("<code>").append(HtmlText.escape(String(chars, i + 1, close - i - 1))).append("</code>"); i = close + 1; continue }
            }
            if (c == '*' && i + 1 < chars.size && chars[i + 1] == '*') {
                val close = find("**", chars, i + 2, budget)
                if (close != null && close > i + 2) { out.append("<strong>").append(inline(String(chars, i + 2, close - i - 2), budget)).append("</strong>"); i = close + 2; continue }
            }
            if (c == '*') {
                val close = find("*", chars, i + 1, budget)
                if (close != null && close > i + 1) { out.append("<em>").append(inline(String(chars, i + 1, close - i - 1), budget)).append("</em>"); i = close + 1; continue }
            }
            if (c == '[') {
                val link = link(chars, i, budget)
                if (link != null) {
                    val label = inline(link.text, budget)
                    if (safeHref(link.url)) out.append("<a href=\"").append(HtmlText.escape(link.url)).append("\">").append(label).append("</a>") else out.append(label)
                    i = link.end; continue
                }
            }
            out.append(HtmlText.escape(c.toString()))
            i++
        }
        return out.toString()
    }

    /** The index of [marker] from [start], skipping escapes and code spans (and, for a single `*`, any `**`). */
    private fun find(marker: String, chars: CharArray, start: Int, budget: Budget, plain: Boolean = false): Int? {
        var j = start
        while (j < chars.size) {
            if (--budget.left < 0) return null
            if (!plain) {
                if (chars[j] == '\\') { j += 2; continue }
                if (chars[j] == '`') { val close = find("`", chars, j + 1, budget, plain = true); if (close != null) { j = close + 1; continue } }
                if (marker == "*" && chars[j] == '*' && j + 1 < chars.size && chars[j + 1] == '*') {
                    val close = find("**", chars, j + 2, budget)
                    j = if (close != null) close + 2 else j + 2
                    continue
                }
            }
            if (j + marker.length <= chars.size && marker.indices.all { chars[j + it] == marker[it] }) return j
            j++
        }
        return null
    }

    private class Link(val text: String, val url: String, val end: Int)

    private fun link(chars: CharArray, start: Int, budget: Budget): Link? {
        val close = find("]", chars, start + 1, budget) ?: return null
        if (close + 1 >= chars.size || chars[close + 1] != '(') return null
        var j = close + 2
        while (j < chars.size && chars[j] != ')') { if (chars[j] == ' ' || --budget.left < 0) return null; j++ }
        if (j >= chars.size || j <= close + 2) return null
        return Link(String(chars, start + 1, close - start - 1), String(chars, close + 2, j - close - 2), j + 1)
    }

    // HTML to markdown

    /** The markdown for stored HTML, or null when the markdown cannot carry it exactly. */
    fun toMarkdown(html: String): String? {
        val md = convert(html) ?: return null
        // The markdown must also be a fixed point: converting what it stores gives the same text again (no drift on a second open).
        return if (convert(toHtml(md)) == md) md else null
    }

    private fun convert(html: String): String? {
        if (html.length > MAX_HTML) return null
        val trimmed = html.trim()
        if (trimmed.isEmpty()) return ""
        val nodes = Node.parse(trimmed) ?: return null
        val converted = try { blocks(nodes) } catch (_: Unsupported) { return null }
        val markdown = converted.joinToString("\n\n") { it.markdown }
        val canonical = converted.joinToString("") { it.html }
        // Only a lossless round trip is edited as markdown.
        return if (toHtml(markdown) == canonical) markdown else null
    }

    private class Unsupported : Exception(null, null, false, false)
    private class Converted(val markdown: String, val html: String)

    private val blockTags = setOf("p", "h1", "h2", "h3", "ul", "ol", "blockquote", "pre", "hr")

    private fun blocks(nodes: List<Node>): List<Converted> {
        val result = mutableListOf<Converted>()
        var run = mutableListOf<Node>()
        fun flush() {
            val pending = run
            run = mutableListOf()
            if (pending.none { !it.isBlankText }) return
            paragraph(pending)?.let { result += it }
        }
        for (node in nodes) {
            if (node !is Node.El || node.name !in blockTags) { run += node; continue }
            flush()
            val name = node.name
            val children = node.children
            when (name) {
                "p" -> paragraph(children)?.let { result += it }
                "h1", "h2", "h3" -> {
                    val level = name.last() - '0'
                    val text = inline(trim(children))
                    if (text.markdown.isEmpty() || '\n' in text.markdown) throw Unsupported()
                    result += Converted("#".repeat(level) + " " + text.markdown, "<$name>" + text.html + "</$name>")
                }
                "ul", "ol" -> {
                    val md = mutableListOf<String>()
                    val html = StringBuilder()
                    var number = 0
                    for (child in children) {
                        if (child.isBlankText) continue
                        if (child !is Node.El || child.name != "li") throw Unsupported()
                        var inner = child.children.filter { !it.isBlankText }
                        val only = inner.singleOrNull()
                        if (only is Node.El && only.name == "p") inner = only.children
                        if (!inner.all { it.isInline }) throw Unsupported()
                        val text = inline(trim(inner))
                        if (text.markdown.isEmpty() || '\n' in text.markdown) throw Unsupported()
                        number++
                        md += (if (name == "ul") "- " else "$number. ") + text.markdown
                        html.append("<li>").append(text.html).append("</li>")
                    }
                    if (number > 0) result += Converted(md.joinToString("\n"), "<$name>$html</$name>")
                }
                "blockquote" -> {
                    val paragraphs = mutableListOf<Converted>()
                    var loose = mutableListOf<Node>()
                    for (child in children) {
                        if (child is Node.El && child.name == "p") {
                            if (loose.any { !it.isBlankText }) paragraph(loose)?.let { paragraphs += it }
                            loose = mutableListOf()
                            paragraph(child.children)?.let { paragraphs += it }
                        } else if (!child.isInline) throw Unsupported() else loose += child
                    }
                    if (loose.any { !it.isBlankText }) paragraph(loose)?.let { paragraphs += it }
                    if (paragraphs.isNotEmpty()) {
                        val md = paragraphs.joinToString("\n>\n") { p -> p.markdown.split("\n").joinToString("\n") { "> $it" } }
                        result += Converted(md, "<blockquote>" + paragraphs.joinToString("") { it.html } + "</blockquote>")
                    }
                }
                "pre" -> {
                    var language = ""
                    val inner = children.filter { !it.isBlankText }
                    val only = inner.singleOrNull()
                    val code: String
                    if (only is Node.El && only.name == "code") {
                        only.attributes["class"]?.let(::decodeEntities)?.let { value ->
                            if (!value.startsWith("language-") || ' ' in value) throw Unsupported()
                            language = value.removePrefix("language-")
                        }
                        code = rawText(only.children)
                    } else code = rawText(children)
                    if (node.attributes.isNotEmpty() || "```" in code) throw Unsupported()
                    val attribute = if (language.isEmpty()) "" else " class=\"language-${HtmlText.escape(language)}\""
                    result += Converted("```$language\n$code\n```", "<pre><code$attribute>" + HtmlText.escape(code) + "</code></pre>")
                }
                "hr" -> result += Converted("---", "<hr>")
                else -> throw Unsupported()
            }
        }
        flush()
        return result
    }

    private fun paragraph(nodes: List<Node>): Converted? {
        if (!nodes.all { it.isInline }) throw Unsupported()
        val text = inline(trim(nodes))
        if (text.markdown.isEmpty()) return null
        return Converted(text.markdown.split("\n").joinToString("\n") { escapeLineStart(it) }, "<p>" + text.html + "</p>")
    }

    /** A line that would read as a block marker gets a backslash. */
    private fun escapeLineStart(line: String): String {
        if (line.startsWith("#") || line.startsWith(">") || line.startsWith("- ") || line.startsWith("+ ") || line == "---") return "\\" + line
        if (ordered(line) != null) {
            val mark = line.indexOfFirst { it == '.' || it == ')' }
            return line.substring(0, mark) + "\\" + line.substring(mark)
        }
        return line
    }

    private val spaces = Regex("\\s+")

    /** Collapses whitespace and trims it at the run's ends and around line breaks. */
    private fun trim(nodes: List<Node>): List<Node> {
        val out = nodes.map { if (it is Node.Text) Node.Text(it.value.replace(spaces, " ")) else it }.toMutableList()
        for (index in out.indices) {
            val node = out[index] as? Node.Text ?: continue
            var text = node.value
            val afterBreak = index == 0 || out[index - 1].isBreak
            val beforeBreak = index == out.size - 1 || out[index + 1].isBreak
            if (afterBreak) text = text.dropWhile { it == ' ' }
            if (beforeBreak) text = text.trimEnd(' ')
            out[index] = Node.Text(text)
        }
        return out.filter { it !is Node.Text || it.value.isNotEmpty() }
    }

    private fun inline(nodes: List<Node>): Converted {
        val md = StringBuilder()
        val html = StringBuilder()
        for (node in nodes) {
            when (node) {
                is Node.Text -> {
                    val decoded = decodeEntities(node.value).replace(spaces, " ")
                    decoded.forEach { md.append(if (it == '\\' || it == '`' || it == '*' || it == '[') "\\$it" else it.toString()) }
                    html.append(HtmlText.escape(decoded))
                }
                is Node.El -> when (node.name) {
                    "br" -> { md.append('\n'); html.append("<br>") }
                    "strong", "b" -> {
                        val inner = inline(node.children)
                        if (inner.markdown.isEmpty() || '\n' in inner.markdown) throw Unsupported()
                        md.append("**").append(inner.markdown).append("**"); html.append("<strong>").append(inner.html).append("</strong>")
                    }
                    "em", "i" -> {
                        val inner = inline(node.children)
                        if (inner.markdown.isEmpty() || '\n' in inner.markdown) throw Unsupported()
                        md.append("*").append(inner.markdown).append("*"); html.append("<em>").append(inner.html).append("</em>")
                    }
                    "code" -> {
                        val text = rawText(node.children)
                        if (text.isEmpty() || '`' in text || '\n' in text) throw Unsupported()
                        md.append("`").append(text).append("`"); html.append("<code>").append(HtmlText.escape(text)).append("</code>")
                    }
                    "a" -> {
                        val href = node.attributes["href"]?.let(::decodeEntities)
                        if (href.isNullOrEmpty() || ' ' in href || ')' in href || !safeHref(href)) throw Unsupported()
                        val inner = inline(node.children)
                        if (inner.markdown.isEmpty() || '\n' in inner.markdown) throw Unsupported()
                        md.append("[").append(inner.markdown).append("](").append(href).append(")")
                        html.append("<a href=\"").append(HtmlText.escape(href)).append("\">").append(inner.html).append("</a>")
                    }
                    else -> throw Unsupported()
                }
            }
        }
        return Converted(md.toString(), html.toString())
    }

    private fun rawText(nodes: List<Node>): String = nodes.joinToString("") { if (it is Node.Text) decodeEntities(it.value) else throw Unsupported() }

    private val entity = Regex("&(#x[0-9A-Fa-f]{1,6}|#[0-9]{1,7}|amp|lt|gt|quot|apos|nbsp);")

    internal fun decodeEntities(text: String): String {
        if ('&' !in text) return text
        return entity.replace(text) { m ->
            when (val body = m.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
                else -> {
                    val cp = if (body[1] == 'x') body.drop(2).toIntOrNull(16) else body.drop(1).toIntOrNull()
                    if (cp != null && Character.isValidCodePoint(cp) && cp != 0) String(Character.toChars(cp)) else m.value
                }
            }
        }
    }

    /** A tiny HTML tree for the tags the editor knows; anything else fails the parse. */
    internal sealed interface Node {
        data class Text(val value: String) : Node
        data class El(val name: String, val attributes: Map<String, String>, val children: List<Node>) : Node

        val isBlankText: Boolean get() = this is Text && value.isBlank()
        val isBreak: Boolean get() = this is El && name == "br"
        val isInline: Boolean get() = this is Text || (this is El && name in setOf("br", "strong", "b", "em", "i", "code", "a"))

        companion object {
            private val allowed = mapOf(
                "p" to emptySet(), "br" to emptySet(), "h1" to emptySet(), "h2" to emptySet(), "h3" to emptySet(), "strong" to emptySet(), "b" to emptySet(),
                "em" to emptySet(), "i" to emptySet(), "code" to setOf("class"), "pre" to emptySet(), "ul" to emptySet(), "ol" to emptySet(), "li" to emptySet(),
                "blockquote" to emptySet(), "hr" to emptySet(), "a" to setOf("href", "rel", "target"),
            )
            private val void = setOf("br", "hr")
            private const val MAX_DEPTH = 64

            private class Frame(val name: String, val attributes: Map<String, String>, val children: MutableList<Node> = mutableListOf())

            fun parse(html: String): List<Node>? {
                val stack = ArrayList<Frame>().apply { add(Frame("", emptyMap())) }
                var index = 0
                while (index < html.length) {
                    val open = html.indexOf('<', index)
                    if (open < 0) { stack.last().children += Text(html.substring(index)); break }
                    if (open > index) stack.last().children += Text(html.substring(index, open))
                    val close = html.indexOf('>', open)
                    if (close < 0) return null
                    var tag = html.substring(open + 1, close).trim()
                    index = close + 1
                    if (tag.startsWith("/")) {
                        val name = tag.drop(1).trim().lowercase()
                        if (stack.size <= 1 || stack.last().name != name) return null
                        val done = stack.removeAt(stack.size - 1)
                        stack.last().children += El(done.name, done.attributes, done.children)
                        continue
                    }
                    var selfClosing = false
                    if (tag.endsWith("/")) { selfClosing = true; tag = tag.dropLast(1) }
                    val nameEnd = tag.indexOfFirst { it.isWhitespace() }.let { if (it < 0) tag.length else it }
                    val name = tag.substring(0, nameEnd).lowercase()
                    val permitted = allowed[name] ?: return null
                    val attributes = attributes(tag.substring(nameEnd)) ?: return null
                    if (!permitted.containsAll(attributes.keys)) return null
                    val kept = attributes - "rel" - "target"
                    if (name in void || selfClosing) stack.last().children += El(name, kept, emptyList())
                    else { if (stack.size > MAX_DEPTH) return null; stack += Frame(name, kept) }
                }
                return if (stack.size == 1) stack[0].children else null
            }

            private fun attributes(raw: String): Map<String, String>? = HtmlAttributes.parse(raw)
        }
    }
}
