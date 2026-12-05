package de.swovo.opendesk.core.support

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a reply's formatting can be. Marks cover a range of the text; a list covers whole lines; a link carries its address in [RichSpan.value]
 * and a mention the member's id. The text itself is never HTML: [RichText.toHtml] is the only way formatting leaves the app, and it builds
 * exactly the tags the API's rich-text allowlist keeps (`internal/helpdesk/hd/html.go`, contracts/templates.md).
 */
@Serializable
enum class SpanKind {
    @SerialName("bold") Bold,
    @SerialName("italic") Italic,
    @SerialName("underline") Underline,
    @SerialName("link") Link,
    @SerialName("bullet") Bullet,
    @SerialName("numbered") Numbered,
    @SerialName("mention") Mention;

    /** A mark that grows as the next words are typed. */
    val inline: Boolean get() = this == Bold || this == Italic || this == Underline
    val list: Boolean get() = this == Bullet || this == Numbered
}

/** A formatted range `[start, end)` of the text; [value] is a link's address or a mention's member id. */
@Serializable
data class RichSpan(val start: Int, val end: Int, val kind: SpanKind, val value: String = "")

/** A text and its formatting after a change; [caret] is where it belongs when the change itself moved it (an insertion), else null. */
data class Edited(val text: String, val spans: List<RichSpan>, val caret: Int? = null)

/** One line of the text, and the kind of list it is in. */
data class Line(val start: Int, val end: Int, val list: SpanKind?)

/** The bullet or number drawn before a list line in the field. */
data class Marker(val start: Int, val text: String)

/** Maps offsets between the typed text and the text with its list markers shown. */
class MarkerMapping(private val markers: List<Marker>) {
    fun toTransformed(offset: Int): Int = offset + markers.filter { it.start <= offset }.sumOf { it.text.length }

    /** An offset inside a marker is the start of its line. */
    fun toOriginal(offset: Int): Int {
        var shift = 0
        for (m in markers) {
            val from = m.start + shift
            if (offset < from) break
            if (offset < from + m.text.length) return m.start
            shift += m.text.length
        }
        return (offset - shift).coerceAtLeast(0)
    }
}

object RichText {
    private val UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private val HOST_PORT = Regex("^[A-Za-z0-9.-]+:\\d+(/|\\?|#|$)")
    private val DOMAIN = Regex("^(?:[A-Za-z0-9-]+\\.)+[A-Za-z][A-Za-z0-9-]*(?:[/?#].*)?$")
    private val EMAIL = Regex("^[^@/\\s]+@[^@/\\s]+\\.[^@/\\s]+$")
    private const val MAX_HREF = 2000

    /**
     * The address a link may carry: https, http or mailto, exactly as the API keeps them. A bare domain becomes https and a bare email address
     * mailto; anything else (javascript, data, ftp, tel, file, a protocol-relative address), a space, a control character or a quote is refused.
     */
    fun safeHref(input: String): String? {
        if (input.any { it.isISOControl() }) return null
        val t = input.trim()
        if (t.isEmpty() || t.length > MAX_HREF || t.any { it.isWhitespace() || it == '"' || it == '<' || it == '>' }) return null
        val scheme = SCHEME.find(t)?.takeIf { !HOST_PORT.containsMatchIn(t) }?.groupValues?.get(1)
        if (scheme == null) {
            if (DOMAIN.matches(t)) return "https://$t"
            if (EMAIL.matches(t)) return "mailto:$t"
            return null
        }
        val rest = t.substring(scheme.length + 1)
        return when (scheme.lowercase()) {
            "https", "http" -> if (rest.startsWith("//") && rest.length > 2 && rest[2] != '/' && rest[2] != '?' && rest[2] != '#') scheme.lowercase() + ":" + rest else null
            "mailto" -> if (rest.contains('@') && !rest.startsWith("@")) "mailto:$rest" else null
            else -> null
        }
    }

    // MARK: Lines

    /** The lines of [text]; a non-empty line is in a list when a list span touches it, an empty one when a list span runs on into it (after Enter). */
    fun lines(text: String, spans: List<RichSpan>): List<Line> {
        val lists = spans.filter { it.kind.list }
        val out = ArrayList<Line>()
        var start = 0
        while (true) {
            val nl = text.indexOf('\n', start)
            val end = if (nl < 0) text.length else nl
            out += Line(start, end, lists.firstOrNull { sp -> if (end > start) sp.start < end && sp.end > start else sp.start < start && start <= sp.end }?.kind)
            if (nl < 0) return out
            start = nl + 1
        }
    }

    private fun lineAt(lines: List<Line>, offset: Int): Int = lines.indexOfLast { it.start <= offset }.coerceAtLeast(0)

    // MARK: HTML

    private data class Tag(val kind: SpanKind, val value: String)

    /**
     * The HTML a reply or note carries: paragraphs on blank lines, `<br>` on single newlines, lists as `<ul>` and `<ol>`, marks as `strong`, `em` and `u`,
     * links as `<a href>` (https, http, mailto only) and mentions as the span the API reads. Every run of text and every attribute is escaped,
     * and tags are opened in a fixed order and closed as a stack, so overlapping marks always nest. Without formatting it is [HtmlText.fromPlain].
     */
    fun toHtml(text: String, spans: List<RichSpan>): String {
        val t = text.replace("\r\n", "\n").replace('\r', '\n')
        if (t.isBlank()) return ""
        val clean = if (t.length == text.length) normalize(t, spans) else emptyList()
        val lines = lines(t, clean)
        val out = StringBuilder()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.end == line.start) { i++; continue }
            val list = line.list
            if (list != null) {
                out.append(if (list == SpanKind.Bullet) "<ul>" else "<ol>")
                while (i < lines.size && lines[i].list == list) {
                    if (lines[i].end > lines[i].start) out.append("<li>").append(inline(t, lines[i], clean)).append("</li>")
                    i++
                }
                out.append(if (list == SpanKind.Bullet) "</ul>" else "</ol>")
            } else {
                out.append("<p>")
                var first = true
                while (i < lines.size && lines[i].list == null && lines[i].end > lines[i].start) {
                    if (!first) out.append("<br>")
                    out.append(inline(t, lines[i], clean)); first = false; i++
                }
                out.append("</p>")
            }
        }
        return out.toString()
    }

    private fun inline(text: String, line: Line, spans: List<RichSpan>): String {
        val marks = spans.filter { !it.kind.list && it.start < line.end && it.end > line.start }
        val cuts = sortedSetOf(line.start, line.end)
        for (m in marks) { cuts += m.start.coerceIn(line.start, line.end); cuts += m.end.coerceIn(line.start, line.end) }
        val bounds = cuts.toList()
        val stack = ArrayList<Tag>()
        val out = StringBuilder()
        for (k in 0 until bounds.size - 1) {
            val from = bounds[k]; val to = bounds[k + 1]
            val here = marks.filter { it.start <= from && it.end >= to }
            val want = ArrayList<Tag>()
            here.firstOrNull { it.kind == SpanKind.Link }?.let { l -> safeHref(l.value)?.let { want += Tag(SpanKind.Link, it) } }
            here.firstOrNull { it.kind == SpanKind.Mention }?.let { m -> if (UUID.matches(m.value)) want += Tag(SpanKind.Mention, m.value) }
            for (kind in listOf(SpanKind.Bold, SpanKind.Italic, SpanKind.Underline)) if (here.any { it.kind == kind }) want += Tag(kind, "")
            var keep = 0
            while (keep < stack.size && keep < want.size && stack[keep] == want[keep]) keep++
            while (stack.size > keep) out.append(close(stack.removeAt(stack.size - 1)))
            for (j in keep until want.size) { out.append(open(want[j])); stack += want[j] }
            out.append(HtmlText.escape(text.substring(from, to)))
        }
        while (stack.isNotEmpty()) out.append(close(stack.removeAt(stack.size - 1)))
        return out.toString()
    }

    private fun open(tag: Tag) = when (tag.kind) {
        SpanKind.Bold -> "<strong>"
        SpanKind.Italic -> "<em>"
        SpanKind.Underline -> "<u>"
        SpanKind.Link -> "<a href=\"" + HtmlText.escape(tag.value) + "\">"
        else -> "<span data-type=\"mention\" data-id=\"" + HtmlText.escape(tag.value) + "\" class=\"mention\">"
    }

    private fun close(tag: Tag) = when (tag.kind) {
        SpanKind.Bold -> "</strong>"
        SpanKind.Italic -> "</em>"
        SpanKind.Underline -> "</u>"
        SpanKind.Link -> "</a>"
        else -> "</span>"
    }

    // MARK: Plain text

    /**
     * The plain-text rendering of the same content, the `text` of a message: the typed text itself, except that list lines start with `- ` or
     * `1. ` and a link whose words are not its address reads `words (address)`.
     */
    fun plain(text: String, spans: List<RichSpan>): String {
        val clean = normalize(text, spans)
        if (clean.none { it.kind.list || it.kind == SpanKind.Link }) return text
        val lines = lines(text, clean)
        val numbers = numbers(lines)
        return lines.mapIndexed { i, line ->
            val prefix = when {
                line.end == line.start -> ""
                line.list == SpanKind.Bullet -> "- "
                line.list == SpanKind.Numbered -> "${numbers[i]}. "
                else -> ""
            }
            prefix + withAddresses(text, line, clean)
        }.joinToString("\n")
    }

    private fun withAddresses(text: String, line: Line, spans: List<RichSpan>): String {
        val links = spans.filter { it.kind == SpanKind.Link && it.start < line.end && it.end > line.start }.sortedBy { it.start }
        val out = StringBuilder()
        var at = line.start
        for (l in links) {
            val from = maxOf(l.start, at); val to = minOf(l.end, line.end)
            if (to <= from) continue
            out.append(text, at, to)
            val label = text.substring(from, to)
            if (label != l.value && label != l.value.removePrefix("mailto:")) out.append(" (").append(l.value).append(")")
            at = to
        }
        out.append(text, at, line.end)
        return out.toString()
    }

    /** The number each numbered line has: lines in a row count up (an empty one in the run does not take a number), a gap starts again at 1. */
    private fun numbers(lines: List<Line>): IntArray {
        val out = IntArray(lines.size)
        var n = 0
        for ((i, line) in lines.withIndex()) {
            if (line.list != SpanKind.Numbered) { n = 0; continue }
            if (line.end > line.start) n++
            out[i] = if (line.end > line.start) n else n + 1
        }
        return out
    }

    // MARK: Markers in the field

    /** The bullet or number to draw before each list line. An empty line the list runs on into shows one too, so a list can be seen to go on. */
    fun prefixes(text: String, spans: List<RichSpan>): List<Marker> {
        val lines = lines(text, normalize(text, spans))
        val numbers = numbers(lines)
        return lines.mapIndexedNotNull { i, line ->
            when (line.list) {
                SpanKind.Bullet -> Marker(line.start, "• ")
                SpanKind.Numbered -> Marker(line.start, "${numbers[i]}. ")
                else -> null
            }
        }
    }

    fun markerMapping(markers: List<Marker>) = MarkerMapping(markers)

    // MARK: Editing

    /**
     * The state after the text changed to [new] (typed, pasted, deleted): the spans follow it. Typing at the end of a mark or a list carries it on,
     * typing at the start does not; [pending] marks turned on or off with no selection apply to what was typed. An Enter on an empty list item
     * ends the list instead of adding a line.
     */
    fun edit(old: String, spans: List<RichSpan>, new: String, pending: Map<SpanKind, Boolean>): Edited {
        if (old == new) return Edited(new, spans)
        val (p, removed, ins) = diff(old, new)
        if (removed == 0 && ins == 1 && new[p] == '\n') {
            val lines = lines(old, spans)
            val line = lines[lineAt(lines, p)]
            if (line.list != null && line.start == p && line.end == p) return Edited(old, remove(spans, line.list, (p - 1).coerceAtLeast(0), p), p)
        }
        return Edited(new, splice(new, spans, p, removed, ins, pending))
    }

    fun adjust(old: String, spans: List<RichSpan>, new: String, pending: Map<SpanKind, Boolean>): List<RichSpan> {
        if (old == new) return spans
        val (p, removed, ins) = diff(old, new)
        return splice(new, spans, p, removed, ins, pending)
    }

    /** Puts [replacement] where `[start, end)` was, as one edit (a chosen variable or mention). */
    fun replace(text: String, spans: List<RichSpan>, start: Int, end: Int, replacement: String): Edited {
        val s = start.coerceIn(0, text.length); val e = end.coerceIn(s, text.length)
        val new = text.substring(0, s) + replacement + text.substring(e)
        return Edited(new, splice(new, spans, s, e - s, replacement.length, emptyMap()), s + replacement.length)
    }

    private fun diff(old: String, new: String): Triple<Int, Int, Int> {
        val most = minOf(old.length, new.length)
        var p = 0
        while (p < most && old[p] == new[p]) p++
        var s = 0
        while (s < most - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        return Triple(p, old.length - p - s, new.length - p - s)
    }

    private fun splice(new: String, spans: List<RichSpan>, p: Int, removed: Int, ins: Int, pending: Map<SpanKind, Boolean>): List<RichSpan> {
        val delta = ins - removed
        val cut = p + removed
        val out = ArrayList<RichSpan>(spans.size + 2)
        for (sp in spans) {
            if (sp.kind == SpanKind.Mention) {
                // A mention is the name as it was chosen: touched anywhere, it is just text.
                val touched = if (removed > 0) sp.start < cut && sp.end > p else sp.start < p && p < sp.end
                if (touched) continue
            }
            val start = if (removed == 0) (if (sp.start < p) sp.start else sp.start + ins) else when { sp.start <= p -> sp.start; sp.start >= cut -> sp.start + delta; else -> p + ins }
            val grows = removed == 0 && ins > 0 && sp.end == p && (sp.kind.inline || sp.kind.list)
            val end = when {
                sp.end < p -> sp.end
                removed == 0 -> if (sp.end == p) (if (grows) p + ins else p) else sp.end + ins
                sp.end <= p -> sp.end
                sp.end >= cut -> sp.end + delta
                else -> p
            }
            if (end > start) out += sp.copy(start = start, end = end)
        }
        var result: List<RichSpan> = out
        if (ins > 0) for ((kind, on) in pending) {
            if (kind.inline) {
                result = remove(result, kind, p, p + ins)
                if (on) result = result + RichSpan(p, p + ins, kind)
            } else if (kind.list) {
                val lines = lines(new, result)
                val first = lines[lineAt(lines, p)]; val last = lines[lineAt(lines, p + ins - 1)]
                if (last.end > first.start) {
                    result = remove(result, kind, first.start, last.end)
                    if (on) result = remove(result, if (kind == SpanKind.Bullet) SpanKind.Numbered else SpanKind.Bullet, first.start, last.end) + RichSpan(first.start, last.end, kind)
                }
            }
        }
        return tidy(result)
    }

    // MARK: Toggling

    /** Whether a mark or list tapped with no selection waits for the next typing: always for a mark, and for a list only on an empty line it is not in yet. */
    fun needsPending(text: String, spans: List<RichSpan>, kind: SpanKind, start: Int, end: Int): Boolean {
        if (kind.inline) return start == end
        if (!kind.list || start != end) return false
        val lines = lines(text, spans)
        val line = lines[lineAt(lines, start.coerceIn(0, text.length))]
        return line.end == line.start && line.list != kind
    }

    /** Turns [kind] on or off over the selection: all of it on when any is not, else all of it off; a list over the whole lines the selection touches. */
    fun toggle(text: String, spans: List<RichSpan>, kind: SpanKind, start: Int, end: Int): List<RichSpan> {
        val s = minOf(start, end).coerceIn(0, text.length); val e = maxOf(start, end).coerceIn(0, text.length)
        if (kind.list) return toggleList(text, spans, kind, s, e)
        if (!kind.inline || s == e) return spans
        return tidy(if (spans.any { it.kind == kind && it.start <= s && it.end >= e }) remove(spans, kind, s, e) else spans + RichSpan(s, e, kind))
    }

    private fun toggleList(text: String, spans: List<RichSpan>, kind: SpanKind, s: Int, e: Int): List<RichSpan> {
        val lines = lines(text, spans)
        val picked = lines.subList(lineAt(lines, s), lineAt(lines, if (e > s) e - 1 else s) + 1)
        if (picked.all { it.list == kind }) {
            var out = spans
            for (l in picked) out = if (l.end > l.start) remove(out, kind, l.start, l.end) else remove(out, kind, (l.start - 1).coerceAtLeast(0), l.start)
            return tidy(out)
        }
        val from = picked.first().start; val to = picked.last().end
        if (to <= from) return spans
        val other = if (kind == SpanKind.Bullet) SpanKind.Numbered else SpanKind.Bullet
        return tidy(remove(remove(spans, other, from, to), kind, from, to) + RichSpan(from, to, kind))
    }

    /** A selection with these marks, for the toolbar: a caret counts the mark it would carry on, [pending] marks override. */
    fun active(spans: List<RichSpan>, start: Int, end: Int, pending: Map<SpanKind, Boolean>): Set<SpanKind> {
        val s = minOf(start, end); val e = maxOf(start, end)
        val out = LinkedHashSet<SpanKind>()
        for (sp in spans) {
            if (sp.kind == SpanKind.Mention) continue
            val on = when {
                sp.kind.list -> sp.start <= s && e <= sp.end
                s == e -> sp.start < s && s <= sp.end
                else -> sp.start <= s && e <= sp.end
            }
            if (on) out += sp.kind
        }
        for ((kind, on) in pending) if (on) out += kind else out -= kind
        return out
    }

    // MARK: Links

    /**
     * Links the selection to [href] (see [safeHref]; null when it is refused, nothing changes). With no selection the address itself is written
     * as the link's words. A link already there is replaced where they overlap.
     */
    fun link(text: String, spans: List<RichSpan>, start: Int, end: Int, href: String): Edited? {
        val h = safeHref(href) ?: return null
        val s = minOf(start, end).coerceIn(0, text.length); val e = maxOf(start, end).coerceIn(0, text.length)
        if (s == e) {
            val label = h.removePrefix("mailto:")
            val inserted = replace(text, spans, s, s, label)
            val to = s + label.length
            return Edited(inserted.text, tidy(remove(inserted.spans, SpanKind.Link, s, to) + RichSpan(s, to, SpanKind.Link, h)), to)
        }
        return Edited(text, tidy(remove(spans, SpanKind.Link, s, e) + RichSpan(s, e, SpanKind.Link, h)))
    }

    /** Takes off every link the selection (or the caret) touches; the words stay. */
    fun unlink(spans: List<RichSpan>, start: Int, end: Int): List<RichSpan> {
        val s = minOf(start, end); val e = maxOf(start, end)
        return spans.filterNot { it.kind == SpanKind.Link && if (s == e) it.start <= s && s <= it.end else it.start < e && s < it.end }
    }

    // MARK: Keeping spans valid

    /** Spans inside the text, sorted and merged; a link with an address that is not allowed, a mention with no id and every empty range are dropped. */
    fun normalize(text: String, spans: List<RichSpan>): List<RichSpan> {
        if (text.isBlank()) return emptyList()
        val kept = spans.mapNotNull { sp ->
            val start = sp.start.coerceIn(0, text.length); val end = sp.end.coerceIn(0, text.length)
            if (end <= start) return@mapNotNull null
            when (sp.kind) {
                SpanKind.Link -> safeHref(sp.value)?.let { RichSpan(start, end, SpanKind.Link, it) }
                SpanKind.Mention -> if (sp.value.isBlank()) null else RichSpan(start, end, SpanKind.Mention, sp.value)
                else -> RichSpan(start, end, sp.kind)
            }
        }
        return tidy(kept)
    }

    /** [a], then a blank line, then [b], each with its formatting; the end of [a] is trimmed first and nothing before it means just [b]. */
    fun concat(aText: String, aSpans: List<RichSpan>, bText: String, bSpans: List<RichSpan>): Edited {
        val a = aText.trimEnd()
        if (a.isBlank()) return Edited(bText, normalize(bText, bSpans))
        val shift = a.length + 2
        return Edited(a + "\n\n" + bText, tidy(normalize(a, aSpans) + normalize(bText, bSpans).map { it.copy(start = it.start + shift, end = it.end + shift) }))
    }

    /** Splits [kind] spans around `[from, to)`. */
    private fun remove(spans: List<RichSpan>, kind: SpanKind, from: Int, to: Int): List<RichSpan> = spans.flatMap { sp ->
        if (sp.kind != kind || sp.end <= from || sp.start >= to) listOf(sp)
        else listOfNotNull(sp.takeIf { it.start < from }?.copy(end = from), sp.takeIf { it.end > to }?.copy(start = to))
    }

    /** Sorted, empty ranges gone, touching or overlapping spans of the same kind (and address) merged; mentions stay apart. */
    private fun tidy(spans: List<RichSpan>): List<RichSpan> {
        val merged = ArrayList<RichSpan>()
        for (group in spans.filter { it.end > it.start && it.kind != SpanKind.Mention }.groupBy { it.kind to it.value }.values) {
            var cur: RichSpan? = null
            for (sp in group.sortedBy { it.start }) {
                val c = cur
                if (c != null && sp.start <= c.end) cur = c.copy(end = maxOf(c.end, sp.end))
                else { if (c != null) merged += c; cur = sp }
            }
            cur?.let { merged += it }
        }
        merged += spans.filter { it.kind == SpanKind.Mention && it.end > it.start }
        return merged.sortedWith(compareBy({ it.start }, { it.kind.ordinal }, { it.end }))
    }
}
