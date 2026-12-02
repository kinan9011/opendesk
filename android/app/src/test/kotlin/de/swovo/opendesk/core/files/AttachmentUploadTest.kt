package de.swovo.opendesk.core.files

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.stores.Desk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class AttachmentUploadTest {
    private val desk = Desk()
    private class Source(val files: Map<String, Triple<String, ByteArray, Long?>>) : AttachmentSource {
        override fun name(uri: String) = files.getValue(uri).first
        override fun size(uri: String) = files.getValue(uri).third
        override fun open(uri: String): InputStream = ByteArrayInputStream(files.getValue(uri).second)
    }

    @After fun tearDown() { desk.close() }

    private fun uploader(vararg f: Pair<String, Triple<String, ByteArray, Long?>>): AttachmentUploader {
        desk.on("POST /v1/attachments") { json(201, """{"id":"a1","filename":"x","content_type":"application/pdf","size_bytes":5,"url":"/v1/attachments/a1"}""") }
        return AttachmentUploader(desk.client, Source(mapOf(*f)), newKey = { "up-key" })
    }

    private fun file(name: String, bytes: ByteArray = "hello".toByteArray(), size: Long? = bytes.size.toLong()) = Triple(name, bytes, size)
    private fun up(u: AttachmentUploader, uri: String = "c1", attached: Int = 0, total: Long = 0) = runBlocking { u.upload(uri, attached, total) }

    @Test fun anOrdinaryFileIsUploadedAsMultipart() {
        val r = up(uploader("c1" to file("report.pdf")))
        assertTrue(r is UploadResult.Done); assertEquals("a1", (r as UploadResult.Done).attachment.id)
        val req = desk.requests("POST /v1/attachments").single()
        assertTrue(req.headers["Content-Type"]!!.startsWith("multipart/form-data"))
        assertTrue("filename=\"report.pdf\"" in req.bodyText)
    }

    @Test fun oversizeRefusedBeforeTheNetwork() {
        val big = ByteArray((AttachmentPolicy.MAX_BYTES + 1).toInt())
        assertEquals(UploadResult.Refused(UploadResult.Reason.TooLarge), up(uploader("c1" to file("big.bin2", big))))
        assertEquals(UploadResult.Refused(UploadResult.Reason.TooLarge), up(uploader("c2" to file("x.pdf", "x".toByteArray(), size = AttachmentPolicy.MAX_BYTES + 1)), "c2"))
        assertEquals(UploadResult.Refused(UploadResult.Reason.TooLarge), up(uploader("c3" to file("y.pdf")), "c3", total = AttachmentPolicy.MAX_TOTAL))
        assertEquals(0, desk.requests("POST /v1/attachments").size)
    }

    @Test fun executableRefusedBeforeTheNetwork() {
        assertEquals(UploadResult.Refused(UploadResult.Reason.Executable), up(uploader("c1" to file("setup.exe"))))
        assertEquals(UploadResult.Refused(UploadResult.Reason.Executable), up(uploader("c2" to file("invoice.pdf", "MZ\u0090\u0000".toByteArray())), "c2"))
        assertEquals(UploadResult.Refused(UploadResult.Reason.Executable), up(uploader("c3" to file("run", "#!/bin/sh\nrm".toByteArray())), "c3"))
        assertEquals(0, desk.requests("POST /v1/attachments").size)
    }

    @Test fun twentyFirstFileRefused() {
        assertEquals(UploadResult.Refused(UploadResult.Reason.TooMany), up(uploader("c1" to file("a.pdf")), attached = AttachmentPolicy.MAX_FILES))
        assertEquals(0, desk.requests("POST /v1/attachments").size)
    }

    @Test fun nameIsCleanedInTheMultipartPart() {
        up(uploader("c1" to file("../../etc/pass\u0000wd.txt")))
        val body = desk.requests("POST /v1/attachments").single().bodyText
        assertTrue(body, "filename=\"passwd.txt\"" in body); assertTrue("..%2F" !in body && "../" !in body.substringAfter("filename="))
    }

    @Test fun idempotencyKeySent() {
        up(uploader("c1" to file("a.pdf")))
        assertEquals("up-key", desk.requests("POST /v1/attachments").single().headers["Idempotency-Key"])
    }

    @Test fun typeIsAlwaysOctetStream() {
        up(uploader("c1" to file("page.html", "<script>x()</script>".toByteArray())))
        val body = desk.requests("POST /v1/attachments").single().bodyText
        assertTrue(body, "Content-Type: application/octet-stream" in body)
        assertTrue("text/html" !in body.substringBefore("<script>"))
    }

    @Test fun anUnreadableFileIsReportedNotSent() {
        val u = AttachmentUploader(desk.client, object : AttachmentSource {
            override fun name(uri: String) = "a.pdf"; override fun size(uri: String): Long? = 5
            override fun open(uri: String): InputStream = throw java.io.IOException("gone")
        })
        assertEquals(UploadResult.Refused(UploadResult.Reason.Unreadable), runBlocking { u.upload("c", 0, 0) })
        assertNotNull(desk)
    }
}
