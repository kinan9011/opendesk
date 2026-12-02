package de.swovo.opendesk.core.support

/** The result of a formatting action: the new text and where the selection is. */
data class MarkdownEdit(val text: String, val start: Int, val end: Int)

/**
 * The format bar of the body editor, as pure functions on the text and its selection: heading (cycles one to three, then none), bold, italic,
 * bullets, numbers, a quote, code and a link. Everything it writes is the strict markdown of [KbMarkdown]; each action is one pass over the
 * selected lines.
 */
object MarkdownFormat {
    enum class Op { Heading, Bold, Italic, Bullet, Numbered, Quote, Code, Link }

    fun apply(text: String, selStart: Int, selEnd: Int, op: Op): MarkdownEdit {
        val start = minOf(selStart, selEnd).coerceIn(0, text.length); val end = maxOf(selStart, selEnd).coerceIn(0, text.length)
        return when (op) {
            Op.Bold -> wrap(text, start, end, "**")
            Op.Italic -> wrap(text, start, end, "*")
            Op.Code -> if (text.substring(start, end).contains('\n')) fence(text, start, end) else wrap(text, start, end, "`")
            Op.Link -> link(text, start, end)
            Op.Heading -> lines(text, start, end) { line, _ -> heading(line) }
            Op.Bullet -> lines(text, start, end) { line, _ -> toggle(line, "- ") }
            Op.Quote -> lines(text, start, end) { line, _ -> toggle(line, "> ") }
            Op.Numbered -> lines(text, start, end) { line, index -> numbered(line, index + 1) }
        }
    }

    private fun wrap(text: String, start: Int, end: Int, marker: String): MarkdownEdit {
        val m = marker.length
        if (start >= m && end + m <= text.length && text.startsWith(marker, start - m) && text.startsWith(marker, end) && start != end)
            return MarkdownEdit(text.removeRange(end, end + m).removeRange(start - m, start), start - m, end - m)
        val out = text.substring(0, start) + marker + text.substring(start, end) + marker + text.substring(end)
        return MarkdownEdit(out, start + m, end + m)
    }

    private fun fence(text: String, start: Int, end: Int): MarkdownEdit {
        val out = text.substring(0, start) + "```\n" + text.substring(start, end).trim('\n') + "\n```" + text.substring(end)
        return MarkdownEdit(out, start + 4, start + 4 + text.substring(start, end).trim('\n').length)
    }

    private fun link(text: String, start: Int, end: Int): MarkdownEdit {
        val label = text.substring(start, end)
        val out = text.substring(0, start) + "[" + label + "](https://)" + text.substring(end)
        val urlStart = start + label.length + 3
        return MarkdownEdit(out, urlStart + "https://".length, urlStart + "https://".length)
    }

    /** Applies [change] to each line the selection touches; the selection then covers those lines. */
    private fun lines(text: String, start: Int, end: Int, change: (String, Int) -> String): MarkdownEdit {
        val from = text.lastIndexOf('\n', (start - 1).coerceAtLeast(0)).let { if (start == 0 || it < 0) 0 else it + 1 }.let { if (start > 0 && text[start - 1] == '\n') start else it }
        val to = text.indexOf('\n', end).let { if (it < 0) text.length else it }
        val block = text.substring(from, to)
        val changed = block.split('\n').mapIndexed { i, line -> change(line, i) }.joinToString("\n")
        return MarkdownEdit(text.substring(0, from) + changed + text.substring(to), from, from + changed.length)
    }

    private fun heading(line: String): String {
        val hashes = line.takeWhile { it == '#' }.length
        val rest = if (hashes in 1..3 && line.getOrNull(hashes) == ' ') line.substring(hashes + 1) else line
        return when (if (hashes in 1..3 && line.getOrNull(hashes) == ' ') hashes else 0) { 0 -> "# $rest"; 1 -> "## $rest"; 2 -> "### $rest"; else -> rest }
    }

    private fun toggle(line: String, prefix: String) = if (line.startsWith(prefix)) line.removePrefix(prefix) else prefix + line

    private fun numbered(line: String, n: Int): String {
        val existing = KbMarkdown.ordered(line)
        return if (existing != null) existing else "$n. $line"
    }
}
