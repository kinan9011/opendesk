package de.swovo.opendesk.ui.ticket.email

import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Headers
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EmailImageFetcherTest {
    private lateinit var server: MockWebServer
    private val seen = mutableListOf<mockwebserver3.RecordedRequest>()
    private var answer: (mockwebserver3.RecordedRequest) -> MockResponse = { png() }

    private fun png(type: String = "image/png", bytes: ByteArray = byteArrayOf(1, 2, 3)) =
        MockResponse.Builder().code(200).addHeader("Content-Type", type).body(Buffer().write(bytes)).build()

    @Before fun start() {
        server = MockWebServer().also { it.start() }
        server.dispatcher = dispatcher { seen += it; answer(it) }
    }

    @After fun stop() { runCatching { server.close() } }

    private fun fetcher(mode: ImageMode = ImageMode.OwnOnly) = EmailImageFetcher(apiHttpClient(), EmailRequestPolicy(server.url("/"), mode))
    private fun own(path: String = "/v1/attachments/a1?exp=1&sig=s") = server.url(path).toString()

    @Test fun anOwnAttachmentIsFetchedAsAnImage() {
        val r = fetcher().fetch("GET", own())
        assertEquals(200, r.statusCode); assertEquals("image/png", r.mimeType)
        assertEquals(3, r.data.readBytes().size)
    }

    @Test fun noCookiesNoRefererNoAuthorization() {
        fetcher().fetch("GET", own())
        val headers: Headers = seen.single().headers
        assertNull(headers["Cookie"]); assertNull(headers["Referer"]); assertNull(headers["Authorization"]); assertNull(headers["Origin"])
    }

    @Test fun aBlockedRequestNeverReachesTheNetwork() {
        val r = fetcher().fetch("GET", server.url("/tracker.gif").toString())
        assertEquals(403, r.statusCode); assertEquals(0, seen.size)
        assertEquals(403, fetcher().fetch("POST", own()).statusCode); assertEquals(0, seen.size)
    }

    @Test fun svgAndHtmlResponsesAreRefused() {
        answer = { png("image/svg+xml") }
        assertEquals(403, fetcher().fetch("GET", own()).statusCode)
        answer = { png("text/html") }
        assertEquals(403, fetcher().fetch("GET", own()).statusCode)
        answer = { png("application/octet-stream") }
        assertEquals(403, fetcher().fetch("GET", own()).statusCode)
    }

    @Test fun oversizeImageIsRefused() {
        answer = { png(bytes = ByteArray(EmailImageFetcher.MAX_BYTES.toInt() + 1)) }
        assertEquals(403, fetcher().fetch("GET", own()).statusCode)
    }

    @Test fun anErrorStatusIsRefused() {
        answer = { MockResponse.Builder().code(404).build() }
        assertEquals(403, fetcher().fetch("GET", own()).statusCode)
    }

    @Test fun redirectToAPrivateHostIsRefused() {
        answer = { MockResponse.Builder().code(302).addHeader("Location", "https://10.0.0.1/x.png").build() }
        assertEquals(403, fetcher(ImageMode.All).fetch("GET", own()).statusCode)
        assertEquals(1, seen.size)
    }

    @Test fun aRedirectToARemoteHostIsRefusedWhileImagesAreHeld() {
        answer = { MockResponse.Builder().code(302).addHeader("Location", "https://cdn.example/x.png").build() }
        assertEquals(403, fetcher(ImageMode.OwnOnly).fetch("GET", own()).statusCode)
    }

    @Test fun redirectsAreCapped() {
        answer = { MockResponse.Builder().code(302).addHeader("Location", server.url("/v1/attachments/again").toString()).build() }
        assertEquals(403, fetcher().fetch("GET", own()).statusCode)
        assertEquals(EmailImageFetcher.MAX_REDIRECTS + 1, seen.size)
    }

    @Test fun anOwnRedirectToAnOwnAttachmentFollows() {
        var n = 0
        answer = { if (n++ == 0) MockResponse.Builder().code(302).addHeader("Location", server.url("/v1/attachments/b2").toString()).build() else png() }
        assertEquals(200, fetcher().fetch("GET", own()).statusCode)
    }
}
