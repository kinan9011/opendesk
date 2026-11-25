package de.swovo.opendesk.core.files

import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.model.attachmentFor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AttachmentFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val seen = mutableListOf<RecordedRequest>()
    private var answer: (RecordedRequest) -> MockResponse = { ok("hello".toByteArray()) }

    private fun ok(bytes: ByteArray, type: String = "application/pdf") = MockResponse.Builder().code(200).addHeader("Content-Type", type).body(Buffer().write(bytes)).build()

    @Before fun start() {
        server = MockWebServer().also { it.start() }
        server.dispatcher = dispatcher { seen += it; answer(it) }
    }

    @After fun stop() { runCatching { server.close() } }

    private val base by lazy { tmp.newFolder("attachments") }
    private fun files() = AttachmentFiles(base, apiHttpClient()) { server.url("/") }
    private fun att(id: String = "a1", name: String = "report.pdf", url: String = "/v1/attachments/a1?exp=1&sig=s", type: String = "application/pdf") =
        Attachment(id = id, filename = name, contentType = type, sizeBytes = 5, url = url)

    private fun refused(block: suspend () -> Unit): AttachmentRefused.Reason = try { runBlocking { block() }; fail("expected a refusal"); error("unreachable") } catch (e: AttachmentRefused) { e.reason }

    @Test fun aFileIsSavedUnderItsIdWithACleanName() {
        val saved = runBlocking { files().download(att(name = "../../x/report.pdf")) }
        assertEquals("report.pdf", saved.displayName); assertEquals("a1", saved.file.parentFile.name)
        assertEquals("hello", saved.file.readText()); assertFalse(java.io.File(saved.file.parentFile, ".part").exists())
    }

    @Test fun pathStaysUnderTheAttachmentsFolder() {
        val f = files()
        val saved = runBlocking { f.download(att(name = "..\\..\\..\\evil.txt")) }
        assertTrue(saved.file.canonicalPath.startsWith(base.canonicalPath + java.io.File.separator))
        assertEquals("evil.txt", saved.file.name)
    }

    @Test fun badIdRefused() {
        for (id in listOf("../x", "a/b", "", "a b", "x".repeat(65))) assertEquals(id, AttachmentRefused.Reason.Unavailable, refused { files().download(att(id = id)) })
        assertEquals(0, seen.size)
    }

    @Test fun onlyTheInstanceOriginIsFetched() {
        for (url in listOf("https://evil.example/v1/attachments/a1", "/v1/me", "/other", "http://169.254.169.254/v1/attachments/a1", "https://user@evil.example/v1/attachments/a1", "javascript:alert(1)"))
            assertEquals(url, AttachmentRefused.Reason.Unavailable, refused { files().download(att(url = url)) })
        assertEquals(0, seen.size)
    }

    @Test fun noAuthorizationOnADownload() {
        runBlocking { files().download(att()) }
        assertNull(seen.single().headers["Authorization"]); assertNull(seen.single().headers["Cookie"]); assertNull(seen.single().headers["Origin"])
    }

    @Test fun redirectLimit() {
        answer = { MockResponse.Builder().code(302).addHeader("Location", server.url("/v1/attachments/a1").toString()).build() }
        assertEquals(AttachmentRefused.Reason.Unavailable, refused { files().download(att()) })
        assertEquals(AttachmentFiles.MAX_REDIRECTS + 1, seen.size)
    }

    @Test fun aRedirectToAPrivateHostIsRefused() {
        answer = { MockResponse.Builder().code(302).addHeader("Location", "https://10.0.0.1/x").build() }
        assertEquals(AttachmentRefused.Reason.Unavailable, refused { files().download(att()) })
        assertEquals(1, seen.size)
    }

    @Test fun sizeCapStopsTheStream() {
        answer = { ok(ByteArray((AttachmentPolicy.MAX_BYTES + 1).toInt())) }
        assertEquals(AttachmentRefused.Reason.TooLarge, refused { files().download(att()) })
    }

    @Test fun aProgramIsDeletedAndNeverKept() {
        answer = { ok("MZ\u0090\u0000rest".toByteArray()) }
        assertEquals(AttachmentRefused.Reason.Executable, refused { files().download(att(name = "invoice.pdf")) })
        answer = { ok("hi".toByteArray()) }
        assertEquals(AttachmentRefused.Reason.Executable, refused { files().download(att(id = "a2", name = "setup.exe", url = "/v1/attachments/a2")) })
        val leftovers = tmp.root.walkTopDown().filter { it.isFile }.toList()
        assertEquals(emptyList<java.io.File>(), leftovers)
    }

    @Test fun aServerErrorIsUnavailable() {
        answer = { MockResponse.Builder().code(404).build() }
        assertEquals(AttachmentRefused.Reason.Unavailable, refused { files().download(att()) })
    }

    @Test fun wipeRemovesEverything() {
        val f = files()
        runBlocking { f.download(att()) }
        f.wipe()
        assertEquals(emptyList<java.io.File>(), tmp.root.walkTopDown().filter { it.isFile }.toList())
    }

    @Test fun theSafeTypeComesFromTheBytes() {
        answer = { ok("<html><script>x()</script></html>".toByteArray(), "text/html") }
        val saved = runBlocking { files().download(att(name = "page.html", type = "text/html")) }
        assertEquals(AttachmentPolicy.Safe.Text, saved.safe)
    }

    @Test fun collabAttachmentLinkIsAcceptedOnlyOnTheInstanceOrigin() {
        val origin = server.url("/")
        assertEquals(origin.resolve("/v1/collab/attachments/m1/0?exp=1&sig=s"), AttachmentFiles.resolve("/v1/collab/attachments/m1/0?exp=1&sig=s", origin))
        assertEquals(null, AttachmentFiles.resolve("https://evil.example/v1/collab/attachments/m1/0", origin))
        assertEquals(null, AttachmentFiles.resolve("http://user:pw@" + origin.host + ":" + origin.port + "/v1/collab/attachments/m1/0", origin))
    }

    @Test fun otherPathsStillRefused() {
        val origin = server.url("/")
        assertEquals(null, AttachmentFiles.resolve("/v1/collab/threads/t1", origin))
        assertEquals(null, AttachmentFiles.resolve("/v1/collab/attachmentsx/m1/0", origin))
        assertEquals(null, AttachmentFiles.resolve("/v1/me", origin))
    }

    @Test fun twoMessagesWithTheSameIndexAndNameAreSavedSeparately() {
        val a = de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.MailMessage.serializer(), """{"id":"mA","attachments":[{"id":"0","filename":"report.pdf","url":"/v1/collab/attachments/mA/0?exp=1&sig=s"}]}""")
        val b = de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.MailMessage.serializer(), """{"id":"mB","attachments":[{"id":"0","filename":"report.pdf","url":"/v1/collab/attachments/mB/0?exp=1&sig=s"}]}""")
        answer = { r -> ok(if (r.url.encodedPath.contains("/mA/")) "from A".toByteArray() else "from B".toByteArray()) }
        val sa = runBlocking { files().download(a.attachmentFor(a.attachments[0])!!) }; val sb = runBlocking { files().download(b.attachmentFor(b.attachments[0])!!) }
        assertEquals("from A", sa.file.readText()); assertEquals("from B", sb.file.readText()); assertTrue(sa.file.parentFile != sb.file.parentFile)
        assertEquals("mA-0", a.attachmentFor(a.attachments[0])!!.id)
    }

    @Test fun anAttachmentOfAMessageWithABadIdHasNoFile() {
        val m = de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.MailMessage.serializer(), """{"id":"../x","attachments":[{"id":"0","filename":"a"}]}""")
        assertEquals(null, m.attachmentFor(m.attachments[0]))
    }

    @Test fun twoParallelDownloadsOfOneFileBothGetTheWholeFile() {
        val big = ByteArray(300_000) { 7 }
        answer = { ok(big) }
        val f = files()
        val results = runBlocking { kotlinx.coroutines.coroutineScope { listOf(async { f.download(att()) }, async { f.download(att()) }, async { f.download(att()) }).awaitAll() } }
        for (r in results) assertEquals(big.size.toLong(), r.file.length())
        assertEquals(emptyList<String>(), base.resolve("a1").listFiles()!!.map { it.name }.filter { it.startsWith(".part") })
    }
}
