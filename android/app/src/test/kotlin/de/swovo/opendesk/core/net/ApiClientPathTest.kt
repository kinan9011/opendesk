package de.swovo.opendesk.core.net

import de.swovo.opendesk.core.model.EmptyBody
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** A path built from an id can never climb out of its route (defence in depth beside the deep-link id check). */
class ApiClientPathTest {
    private lateinit var server: MockWebServer
    @Before fun start() { server = MockWebServer().also { it.start(); it.dispatcher = dispatcher { json(200, "{}") } } }
    @After fun stop() { runCatching { server.close() } }

    private fun client() = testClient(server).also { runBlocking { it.adopt(ApiJson.decodeFromString(de.swovo.opendesk.core.model.AuthResult.serializer(), tokens())) } }

    @Test fun aDotSegmentIsRefusedBeforeAnyRequest() {
        val c = client()
        for (path in listOf("v1/tickets/../me", "v1/tickets/./x", "v1/tickets/..", "../v1/me", "v1//..//me", "v1/tickets/a/../../me")) {
            try { runBlocking { c.get<EmptyBody>(path) }; fail(path) } catch (_: IllegalArgumentException) { }
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun anOrdinaryPathStillGoesOut() {
        runBlocking { client().get<EmptyBody>("v1/tickets/t-1.2/messages") }
        assertEquals(1, server.requestCount)
    }

    @Test fun anEncodedDotSegmentStaysLiteral() {
        runBlocking { client().get<EmptyBody>("v1/tickets/%2e%2e") }
        assertEquals("/v1/tickets/%252e%252e", server.takeRequest().url.encodedPath)
    }
}
