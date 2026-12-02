package de.swovo.opendesk.core.net

import okio.BufferedSource
import java.io.IOException

/** One server-sent event: its name (`message` when none was given) and its data, multi-line data joined with a newline. */
data class SseEvent(val event: String, val data: String)

/**
 * Reads `text/event-stream` from a source, one event at a time. A line longer than [maxLine] bytes or a stream longer
 * than [maxTotal] bytes ends the read with an [IOException] (a hostile or broken server never fills memory); comment
 * lines (`:`) and unknown fields are ignored; a blank line dispatches the event.
 */
class SseReader(private val maxLine: Int = 256 * 1024, private val maxTotal: Long = 4L * 1024 * 1024) {
    fun read(source: BufferedSource, emit: (SseEvent) -> Unit) {
        var event = "message"
        val data = StringBuilder()
        var hasData = false
        var total = 0L
        while (true) {
            val line = readLine(source) ?: break
            total += line.length + 1
            if (total > maxTotal) throw IOException("stream too long")
            if (line.isEmpty()) {
                if (hasData) emit(SseEvent(event, data.toString()))
                event = "message"; data.setLength(0); hasData = false
                continue
            }
            if (line.startsWith(":")) continue
            val name = line.substringBefore(':')
            var value = line.substringAfter(':', "")
            if (value.startsWith(" ")) value = value.substring(1)
            when (name) {
                "event" -> event = value.trim().ifEmpty { "message" }
                "data" -> { if (hasData) data.append('\n'); data.append(value); hasData = true }
            }
        }
        // A last event the server did not close with a blank line still counts.
        if (hasData) emit(SseEvent(event, data.toString()))
    }

    private fun readLine(source: BufferedSource): String? {
        val end = source.indexOf('\n'.code.toByte(), 0, (maxLine + 2).toLong())
        if (end < 0L) {
            if (source.exhausted()) return null
            if (source.buffer.size >= maxLine) throw IOException("line too long")
            // Less than a full line is buffered: read what there is (the rest of the last line).
            val rest = source.readUtf8()
            return if (rest.length > maxLine) throw IOException("line too long") else rest.trimEnd('\r')
        }
        val line = source.readUtf8(end)
        source.skip(1)
        if (line.length > maxLine) throw IOException("line too long")
        return line.trimEnd('\r')
    }
}
