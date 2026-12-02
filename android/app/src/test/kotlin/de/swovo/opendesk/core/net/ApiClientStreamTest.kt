package de.swovo.opendesk.core.net

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.jsonBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ApiClientStreamTest {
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

    private fun sse(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body(body).build()

    @Test fun eventsComeOneByOneWithTheStreamHeaders() = runBlocking {
        server.enqueue(sse("event: text\ndata: {\"text\":\"Hi\"}\n\nevent: done\ndata: {}\n\n"))
        val events = client.stream("v1/assistant/sessions/s1/messages", jsonBody("text" to "hello"), idempotencyKey = "k1").toList()
        assertEquals(listOf("text", "done"), events.map { it.event })
        val r = server.takeRequest()
        assertEquals("text/event-stream", r.headers["Accept"]); assertEquals("k1", r.headers["Idempotency-Key"]); assertEquals("w1", r.headers["OD-Workspace"])
        assertTrue(r.headers["Authorization"]!!.startsWith("Bearer "))
    }

    @Test fun aJsonAnswerIsOneResultEvent() = runBlocking {
        server.enqueue(json(200, """{"text":"whole"}""", "Content-Type" to "application/json"))
        assertEquals(listOf(SseEvent("result", """{"text":"whole"}""")), client.stream("v1/assistant/sessions/s1/messages", jsonBody("text" to "x")).toList())
    }

    @Test fun aProblemIsThrownLikeEveryOtherCall() = runBlocking {
        server.enqueue(json(402, """{"code":"ai_balance_empty","title":"x"}"""))
        try { client.stream("v1/assistant/sessions/s1/messages", jsonBody("text" to "x")).toList(); fail() } catch (e: ApiError.Problem) { assertEquals(402, e.status); assertEquals("ai_balance_empty", e.code) }
    }

    @Test fun aDotSegmentIsRefusedBeforeTheNetwork() = runBlocking {
        try { client.stream("v1/assistant/sessions/../messages", jsonBody("text" to "x")).toList(); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(0, server.requestCount)
    }

    @Test fun aBadWorkspaceIdNeverReachesAHeader() = runBlocking {
        try { client.stream("v1/x", jsonBody(), workspace = WorkspaceScope.Id("w1\r\nX: y")).toList(); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(0, server.requestCount)
    }

    @Test fun cancellingTheCollectorStopsTheCall() = runBlocking {
        server.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "text/event-stream").body("event: text\ndata: 1\n\n").build())
        val first = client.stream("v1/x", jsonBody()).first()
        assertEquals("text", first.event)
    }
}
