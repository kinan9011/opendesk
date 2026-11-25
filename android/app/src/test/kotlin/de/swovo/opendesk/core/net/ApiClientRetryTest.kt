package de.swovo.opendesk.core.net

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.EmptyBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Repair round 1 (X4): the transport never sends a request that has no idempotency key again by itself. */
class ApiClientRetryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var server: MockWebServer
    private lateinit var client: ApiClient

    @Before fun start() {
        server = MockWebServer().also { it.start() }
        client = ApiClient(testInstance(server), apiHttpClient(), RecordingSlot(), testApp(), scope, allowDevHosts = true)
        runBlocking { client.adopt(ApiJson.decodeFromString(AuthResult.serializer(), tokens())) }
        client.setWorkspace("w1")
    }

    @After fun stop() { scope.cancel(); server.close() }

    private fun reset() = MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()

    /** The server reads every request and resets the connection before it answers: how often does the transport send it? */
    private fun sentTimes(block: () -> Unit): Int {
        warmUp()
        server.dispatcher = dispatcher { reset() }
        val before = server.requestCount
        try { block() } catch (_: ApiError.Transport) { }
        return server.requestCount - before
    }

    /** A first exchange leaves a connection in the pool: a failure on a reused connection is the one OkHttp resends by itself. */
    private fun warmUp() {
        server.dispatcher = dispatcher { json(body = "{}") }
        runBlocking { client.get<EmptyBody>("v1/warm") }
    }

    @Test fun aResetAfterAnUnkeyedPostIsOneRequestAndATransportError() {
        warmUp()
        val before = server.requestCount
        server.dispatcher = dispatcher { reset() }
        try { runBlocking { client.post<EmptyBody>("v1/ai/rewrite") }; fail() } catch (e: ApiError.Transport) { assertTrue(e is ApiError) }
        assertEquals(1, server.requestCount - before)
    }

    @Test fun aResetAfterAnUnkeyedPutPatchOrDeleteIsOneRequestToo() {
        for (m in listOf("PUT", "PATCH", "DELETE")) assertEquals(m, 1, sentTimes { runBlocking { client.send(ApiRequest(m, "v1/x"), EmptyBody.serializer()) } })
    }

    @Test fun aGetIsStillRetriedByTheTransport() {
        assertTrue(sentTimes { runBlocking { client.get<EmptyBody>("v1/things") } } >= 2)
    }

    @Test fun aKeyedPostIsStillRetriedByTheTransport() {
        assertTrue(sentTimes { runBlocking { client.post<EmptyBody>("v1/tickets/t1/messages", idempotencyKey = "k1") } } >= 2)
    }

    @Test fun theRefreshCallIsNeverSentTwiceAndKeepsTheSession() {
        val slot = RecordingSlot(); slot.current = de.swovo.opendesk.core.support.Secret("r1")
        val c = ApiClient(testInstance(server), apiHttpClient(), slot, testApp(), scope, allowDevHosts = true)
        assertEquals(1, sentTimes { runBlocking { c.refresh() } })
        assertTrue("the refresh token is still there", slot.current != null)
    }
}
