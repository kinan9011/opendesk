package de.swovo.opendesk.core.net

import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class SseReaderTest {
    private fun read(text: String, reader: SseReader = SseReader()): List<SseEvent> {
        val out = mutableListOf<SseEvent>()
        reader.read(Buffer().writeUtf8(text)) { out += it }
        return out
    }

    @Test fun namedAndDefaultEvents() {
        assertEquals(listOf(SseEvent("text", """{"text":"Hi"}"""), SseEvent("message", "x")), read("event: text\ndata: {\"text\":\"Hi\"}\n\ndata: x\n\n"))
    }

    @Test fun multiLineDataIsJoinedWithANewline() {
        assertEquals(listOf(SseEvent("message", "a\nb")), read("data: a\ndata: b\n\n"))
    }

    @Test fun commentsAndUnknownFieldsAreIgnored() {
        assertEquals(listOf(SseEvent("message", "x")), read(": keep-alive\nid: 7\nretry: 5\ndata: x\n\n"))
    }

    @Test fun crlfLinesAreRead() {
        assertEquals(listOf(SseEvent("done", "{}")), read("event: done\r\ndata: {}\r\n\r\n"))
    }

    @Test fun aLastEventWithoutABlankLineStillCounts() {
        assertEquals(listOf(SseEvent("done", "{}")), read("event: done\ndata: {}"))
    }

    @Test fun eventNameDoesNotLeakIntoTheNextEvent() {
        assertEquals(listOf(SseEvent("a", "1"), SseEvent("message", "2")), read("event: a\ndata: 1\n\ndata: 2\n\n"))
    }

    @Test fun aLineOverTheCapEndsTheRead() {
        try { read("data: " + "x".repeat(300) + "\n\n", SseReader(maxLine = 100)); fail() } catch (_: IOException) {}
    }

    @Test fun aLongLineWithoutANewlineEndsTheRead() {
        try { read("data: " + "x".repeat(10_000), SseReader(maxLine = 100)); fail() } catch (_: IOException) {}
    }

    @Test fun aStreamOverTheCapEndsTheRead() {
        try { read("data: x\n\n".repeat(100), SseReader(maxTotal = 200)); fail() } catch (_: IOException) {}
    }
}
