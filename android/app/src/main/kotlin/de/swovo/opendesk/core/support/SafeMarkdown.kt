package de.swovo.opendesk.core.support

/** A span of inline text. Nothing here is HTML: markup the model writes stays literal text. */
sealed interface MdSpan {
    data class Text(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false) : MdSpan
    /** A link: its label and the target exactly as written. It is judged by the link policy when it is tapped; until then it is only text. */
    data class Link(val label: String, val target: String) : MdSpan
}

sealed interface MdBlock {
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
    data class Heading(val spans: List<MdSpan>) : MdBlock
    data class Bullets(val items: List<List<MdSpan>>) : MdBlock
    data class Numbered(val items: List<List<MdSpan>>) : MdBlock
    data class Quote(val spans: List<MdSpan>) : MdBlock
    data class Code(val text: String) : MdBlock
    /** A table: its header cells and its rows, every cell inline spans (a row may be shorter or longer than the header). */
    data class Table(val header: List<List<MdSpan>>, val rows: List<List<List<MdSpan>>>) : MdBlock
}

/**
 * The few markdown forms Ollie writes (paragraphs, headings, lists, quotes, code, tables, bold, italic, inline code, links) as blocks and
 * spans. Text from a model is untrusted: this is a line scanner that never builds HTML, never fetches an image (an image becomes its
 * alt text), keeps every other character literally, and is linear in its input (the input is cut at [MAX_CHARS], and one block's
 * inline scan at [MAX_INLINE] characters).
 */
object SafeMarkdown {
    const val MAX_CHARS = 64_000
    const val MAX_INLINE = 4_000
    const val MAX_TABLE_ROWS = 200
    const val MAX_TABLE_COLUMNS = 12

    fun parse(input: String): List<MdBlock> {
        val lines = input.take(MAX_CHARS).replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = mutableListOf<MdBlock>()
        var i = 0
        val para = StringBuilder()
        fun flush() { if (para.isNotEmpty()) { out += MdBlock.Paragraph(inline(para.toString().trimEnd())); para.setLength(0) } }
        while (i < lines.size) {
            val line = lines[i]
            val t = line.trim()
            when {
                t.startsWith("```") -> {
                    flush(); val code = StringBuilder(); i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) { if (code.isNotEmpty()) code.append('\n'); code.append(lines[i]); i++ }
                    out += MdBlock.Code(code.toString())
                }
                t.isEmpty() -> flush()
                // A table: a line of cells, then a separator line (`| --- | :-: |`), then the rows that start with a bar.
                t.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim()) -> {
                    flush(); val header = cells(t); i += 2
                    val rows = mutableListOf<List<List<MdSpan>>>()
                    while (i < lines.size && lines[i].trim().startsWith("|") && rows.size < MAX_TABLE_ROWS) { rows += cells(lines[i].trim()); i++ }
                    i--; out += MdBlock.Table(header, rows)
                }
                t.startsWith("#") && t.dropWhile { it == '#' }.startsWith(" ") && t.takeWhile { it == '#' }.length <= 6 -> { flush(); out += MdBlock.Heading(inline(t.dropWhile { it == '#' }.trim())) }
                isBullet(t) -> {
                    flush(); val items = mutableListOf<List<MdSpan>>()
                    while (i < lines.size && isBullet(lines[i].trim())) { items += inline(lines[i].trim().substring(2).trim()); i++ }
                    i--; out += MdBlock.Bullets(items)
                }
                numberedPrefix(t) > 0 -> {
                    flush(); val items = mutableListOf<List<MdSpan>>()
                    while (i < lines.size && numberedPrefix(lines[i].trim()) > 0) { val l = lines[i].trim(); items += inline(l.substring(numberedPrefix(l)).trim()); i++ }
                    i--; out += MdBlock.Numbered(items)
                }
                t.startsWith(">") -> { flush(); out += MdBlock.Quote(inline(t.removePrefix(">").trim())) }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line) }
            }
            i++
        }
        flush()
        return out
    }

    private fun isTableSeparator(t: String) = t.startsWith("|") && t.contains('-') && t.all { it == '|' || it == '-' || it == ':' || it == ' ' }
    private fun cells(line: String): List<List<MdSpan>> = line.removePrefix("|").removeSuffix("|").split('|').take(MAX_TABLE_COLUMNS).map { inline(it.trim()) }

    private fun isBullet(t: String) = t.length > 1 && (t[0] == '-' || t[0] == '*' || t[0] == '+') && t[1] == ' '
    /** The length of `12. ` at the start of a line, or 0. */
    private fun numberedPrefix(t: String): Int {
        var n = 0
        while (n < t.length && n < 4 && t[n].isDigit()) n++
        return if (n > 0 && t.length > n + 1 && t[n] == '.' && t[n + 1] == ' ') n + 2 else 0
    }

    fun inline(raw: String): List<MdSpan> {
        val text = raw.take(MAX_INLINE)
        val tail = raw.drop(MAX_INLINE)
        val spans = mutableListOf<MdSpan>()
        val buf = StringBuilder()
        var bold = false; var italic = false
        fun emit() { if (buf.isNotEmpty()) { spans += MdSpan.Text(buf.toString(), bold, italic); buf.setLength(0) } }
        // Each kind of closer is looked for once: when none is left ahead, nothing later can match it, so a paragraph is scanned in one pass.
        var closeAt = -2; var noParen = false; var noTick = false
        val lastStar = text.lastIndexOf('*'); val lastUnder = text.lastIndexOf('_')
        fun findClose(from: Int): Int { if (closeAt == -1) return -1; if (closeAt < from) closeAt = text.indexOf("](", from); return closeAt }
        fun linkEnd(close: Int): Int { if (close < 0 || noParen) return -1; val e = text.indexOf(')', close + 2); if (e < 0) noParen = true; return e }
        fun word(ch: Char?) = ch != null && ch.isLetterOrDigit()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '`' -> {
                    val end = if (noTick) -1 else text.indexOf('`', i + 1).also { if (it < 0) noTick = true }
                    if (end > i) { emit(); spans += MdSpan.Text(text.substring(i + 1, end), code = true); i = end + 1 } else { buf.append(c); i++ }
                }
                c == '*' && text.startsWith("**", i) -> { emit(); bold = !bold; i += 2 }
                c == '*' || c == '_' -> {
                    val prev = text.getOrNull(i - 1); val next = text.getOrNull(i + 1)
                    val last = if (c == '*') lastStar else lastUnder
                    // Emphasis follows the word rules: a delimiter between two word characters is plain text (snake_case, 2*3*4); one opens only
                    // before a word and with a closer ahead, and closes only after one, so a lone star does not italicise the rest.
                    val toggle = when {
                        word(prev) && word(next) -> false
                        italic -> prev != null && !prev.isWhitespace()
                        else -> next != null && !next.isWhitespace() && next != c && last > i
                    }
                    if (toggle) { emit(); italic = !italic } else buf.append(c)
                    i++
                }
                c == '!' && text.startsWith("![", i) -> {
                    val close = findClose(i + 2); val end = linkEnd(close)
                    if (close > 0 && end > close) { buf.append(text, i + 2, close); i = end + 1 } else { buf.append(c); i++ }
                }
                c == '[' -> {
                    val close = findClose(i + 1); val end = linkEnd(close)
                    if (close > 0 && end > close) {
                        emit(); spans += MdSpan.Link(text.substring(i + 1, close), text.substring(close + 2, end).trim().substringBefore(' ')); i = end + 1
                    } else { buf.append(c); i++ }
                }
                else -> { buf.append(c); i++ }
            }
        }
        buf.append(tail)
        emit()
        return spans
    }
}
