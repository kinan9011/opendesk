package de.swovo.opendesk.core.net

import de.swovo.opendesk.core.model.AuthResult
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ApiClientTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().also { it.start() } }
    @After fun stop() { runCatching { server.close() } }

    private val me = """{"user":{"id":"u1","email":"a@b.co","name":"Ada"},"memberships":[]}"""

    private suspend fun signedIn(client: ApiClient, access: String = "access-1", refresh: String = "refresh-1") {
        client.adopt(ApiJson.decodeFromString(AuthResult.serializer(), tokens(access, refresh)))
    }

    @Test fun nativeHeadersAndNoOrigin() = runBlocking {
        server.enqueue(json(body = me))
        val client = testClient(server)
        signedIn(client)
        client.get<Me>("v1/me", workspace = WorkspaceScope.None)
        val request = server.takeRequest()
        assertEquals("android/1.2.3", request.headers["OD-Client"])
        assertNull("a native request never carries an Origin", request.headers["Origin"])
        assertNull(request.headers["Cookie"])
        assertEquals("Bearer access-1", request.headers["Authorization"])
        assertEquals("application/json", request.headers["Accept"])
    }

    @Test fun unauthorizedRequestsCarryNoBearer() = runBlocking {
        server.enqueue(json(body = tokens()))
        val client = testClient(server)
        client.post<AuthResult>("v1/auth/login", jsonBody("email" to "a@b.co", "password" to "pw"), WorkspaceScope.None, authorized = false)
        val request = server.takeRequest()
        assertNull(request.headers["Authorization"])
        assertNull(request.headers["OD-Workspace"])
        assertEquals("android/1.2.3", request.headers["OD-Client"])
    }

    @Test fun workspaceScopeHeaders() = runBlocking {
        repeat(3) { server.enqueue(json(body = me)) }
        val client = testClient(server)
        signedIn(client)
        client.setWorkspace("w-open")
        client.get<Me>("v1/me")
        client.get<Me>("v1/me", workspace = WorkspaceScope.Id("w-other"))
        client.get<Me>("v1/me", workspace = WorkspaceScope.None)
        assertEquals("w-open", server.takeRequest().headers["OD-Workspace"])
        assertEquals("w-other", server.takeRequest().headers["OD-Workspace"])
        assertNull(server.takeRequest().headers["OD-Workspace"])
    }

    @Test fun idempotencyKeyHeader() = runBlocking {
        server.enqueue(json(body = "{}"))
        val client = testClient(server)
        signedIn(client)
        client.post<de.swovo.opendesk.core.model.EmptyBody>("v1/x", idempotencyKey = "key-1")
        assertEquals("key-1", server.takeRequest().headers["Idempotency-Key"])
    }

    @Test fun refreshTokenOnlyInBody() = runBlocking {
        server.enqueue(json(body = tokens("access-2", "refresh-2")))
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        val client = testClient(server, slot)
        client.refresh()
        val request = server.takeRequest()
        assertEquals("POST /v1/auth/refresh", request.route)
        assertFalse("never in a URL", request.url.toString().contains("refresh-1"))
        assertTrue(request.bodyText.contains("\"refresh_token\":\"refresh-1\""))
        for ((name, value) in request.headers) assertFalse("not in header $name", value.contains("refresh-1"))
        assertNull(request.headers["Authorization"])
    }

    @Test fun rotatedRefreshTokenIsStored() = runBlocking {
        server.enqueue(json(body = tokens("access-2", "refresh-2")))
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        testClient(server, slot).refresh()
        assertEquals("refresh-2", slot.current?.reveal())
    }

    @Test fun accessTokenIsNeverStored() = runBlocking {
        val slot = RecordingSlot()
        val client = testClient(server, slot)
        signedIn(client, access = "access-secret", refresh = "refresh-1")
        assertEquals(listOf("refresh-1"), slot.stored)
    }

    @Test fun refreshIsSingleFlight() = runBlocking {
        val refreshes = AtomicInteger()
        server.dispatcher = dispatcher { request ->
            when {
                request.route == "POST /v1/auth/refresh" -> { refreshes.incrementAndGet(); Thread.sleep(150); json(body = tokens("access-new", "refresh-new")) }
                request.headers["Authorization"] == "Bearer access-new" -> json(body = me)
                else -> json(401, """{"code":"unauthenticated"}""")
            }
        }
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        val client = testClient(server, slot)
        signedIn(client, access = "access-old", refresh = "refresh-1")
        val answers = withTimeout(20_000) { (1..10).map { async { client.get<Me>("v1/me", workspace = WorkspaceScope.None) } }.awaitAll() }
        assertEquals(10, answers.size)
        assertEquals("ten expired callers share one refresh", 1, refreshes.get())
    }

    @Test fun oneRetryThenSignedOut() = runBlocking {
        val refreshes = AtomicInteger()
        val ended = AtomicInteger()
        server.dispatcher = dispatcher { request ->
            if (request.route == "POST /v1/auth/refresh") { refreshes.incrementAndGet(); json(body = tokens("access-new", "refresh-new")) }
            else json(401, """{"code":"unauthenticated"}""")
        }
        val slot = RecordingSlot()
        val client = testClient(server, slot) { ended.incrementAndGet() }
        signedIn(client)
        val error = runCatching { client.get<Me>("v1/me", workspace = WorkspaceScope.None) }.exceptionOrNull()
        assertTrue(error is ApiError.SignedOut)
        assertEquals("refreshed once, not in a loop", 1, refreshes.get())
        assertEquals("requests: the call, one refresh, one retry", 3, server.requestCount)
        assertNull("tokens wiped", slot.current)
        awaitCount(ended, 1)
    }

    @Test fun refresh401SignsOut() = runBlocking {
        val ended = AtomicInteger()
        server.dispatcher = dispatcher { json(401, """{"code":"unauthenticated"}""") }
        val slot = RecordingSlot()
        val client = testClient(server, slot) { ended.incrementAndGet() }
        signedIn(client)
        val error = runCatching { client.get<Me>("v1/me", workspace = WorkspaceScope.None) }.exceptionOrNull()
        assertTrue(error is ApiError.SignedOut)
        assertNull(slot.current)
        awaitCount(ended, 1)
    }

    @Test fun refresh403SignsOut() = runBlocking {
        val ended = AtomicInteger()
        server.dispatcher = dispatcher { json(403, """{"code":"forbidden"}""") }
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        val client = testClient(server, slot) { ended.incrementAndGet() }
        assertTrue(runCatching { client.refresh() }.exceptionOrNull() is ApiError.SignedOut)
        awaitCount(ended, 1)
    }

    @Test fun transportFailureKeepsSession() = runBlocking {
        val ended = AtomicInteger()
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        val client = testClient(server, slot) { ended.incrementAndGet() }
        server.close()
        val error = runCatching { client.get<Me>("v1/me", workspace = WorkspaceScope.None) }.exceptionOrNull()
        assertTrue("got $error", error is ApiError.Transport)
        assertEquals("refresh-1", slot.current?.reveal())
        assertEquals(0, ended.get())
    }

    @Test fun serverErrorOnRefreshKeepsSession() = runBlocking {
        server.enqueue(json(500, """{"detail":"boom"}"""))
        val ended = AtomicInteger()
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        val client = testClient(server, slot) { ended.incrementAndGet() }
        assertTrue(runCatching { client.refresh() }.exceptionOrNull() is ApiError.Problem)
        assertEquals("refresh-1", slot.current?.reveal())
        assertEquals(0, ended.get())
    }

    @Test fun redirectIsNotFollowed() = runBlocking {
        server.enqueue(json(302, "", "Location" to server.url("/elsewhere").toString()))
        val client = testClient(server)
        signedIn(client)
        val error = runCatching { client.get<Me>("v1/me", workspace = WorkspaceScope.None) }.exceptionOrNull()
        assertTrue(error is ApiError.Problem && error.status == 302)
        assertEquals(1, server.requestCount)
    }

    @Test fun rateLimitHeadersAndRequestIdAreKept() = runBlocking {
        server.enqueue(json(429, """{"code":"rate_limited"}""", "RateLimit-Limit" to "60", "RateLimit-Remaining" to "0", "RateLimit-Reset" to "30", "Retry-After" to "120", "X-Request-Id" to "req-9"))
        val client = testClient(server)
        signedIn(client)
        val error = runCatching { client.post<AuthResult>("v1/x") }.exceptionOrNull() as ApiError.Problem
        assertEquals(120, error.retryAfterSeconds)
        assertEquals(0, error.rateLimit?.remaining)
        assertEquals(60, error.rateLimit?.limit)
        assertEquals("req-9", error.requestId)
        assertEquals("Too many tries. Wait a moment and try again.", error.message)
    }

    @Test fun getWithShortRetryAfterIsRetriedOnce() = runBlocking {
        server.enqueue(json(429, "{}", "Retry-After" to "0"))
        server.enqueue(json(body = me))
        val client = testClient(server)
        signedIn(client)
        client.get<Me>("v1/me", workspace = WorkspaceScope.None)
        assertEquals(2, server.requestCount)
    }

    @Test fun getIsRetriedOnlyOnce() = runBlocking {
        repeat(3) { server.enqueue(json(429, "{}", "Retry-After" to "0")) }
        val client = testClient(server)
        signedIn(client)
        assertTrue(runCatching { client.get<Me>("v1/me", workspace = WorkspaceScope.None) }.exceptionOrNull() is ApiError.Problem)
        assertEquals(2, server.requestCount)
    }

    @Test fun writesAreNeverAutoRetried() = runBlocking {
        repeat(2) { server.enqueue(json(429, "{}", "Retry-After" to "0")) }
        val client = testClient(server)
        signedIn(client)
        assertTrue(runCatching { client.post<AuthResult>("v1/x") }.exceptionOrNull() is ApiError.Problem)
        assertEquals(1, server.requestCount)
    }

    @Test fun problemJsonBecomesAPersonFacingMessage() = runBlocking {
        server.enqueue(json(401, """{"code":"invalid_credentials","title":"Unauthorized","detail":"bad"}"""))
        val client = testClient(server)
        val error = runCatching { client.post<AuthResult>("v1/auth/login", authorized = false) }.exceptionOrNull() as ApiError.Problem
        assertEquals("invalid_credentials", error.code)
        assertEquals("That email and password don't match.", error.message)
    }

    @Test fun undecodableAnswerIsADecodingError() = runBlocking {
        server.enqueue(json(body = "<html>"))
        val client = testClient(server)
        signedIn(client)
        assertTrue(runCatching { client.get<Me>("v1/me", workspace = WorkspaceScope.None) }.exceptionOrNull() is ApiError.Decoding)
    }

    @Test fun signOutPostsTheRefreshTokenThenWipes() = runBlocking {
        server.enqueue(json(204, ""))
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        val client = testClient(server, slot)
        client.signOut()
        val request = server.takeRequest()
        assertEquals("POST /v1/auth/logout", request.route)
        assertTrue(request.bodyText.contains("refresh-1"))
        assertNull(slot.current)
    }

    @Test fun signOutWipesWhenTheNetworkFails() = runBlocking {
        val slot = RecordingSlot().also { it.set(Secret("refresh-1")) }
        val client = testClient(server, slot)
        server.close()
        client.signOut()
        assertNull(slot.current)
        assertFalse(client.hasRefreshToken())
    }

    @Test fun cleartextToAPublicHostIsRefused() {
        val http = okhttp3.HttpUrl.Builder().scheme("http").host("api.example.com").build()
        val instance = de.swovo.opendesk.core.instance.Instance(http, http)
        val failure = runCatching { ApiClient(instance, apiHttpClient(), RecordingSlot(), testApp(), testScope(), allowDevHosts = true) }.exceptionOrNull()
        assertNotNull(failure)
    }

    private suspend fun awaitCount(counter: AtomicInteger, expected: Int) = withTimeout(5_000) {
        while (counter.get() < expected) kotlinx.coroutines.delay(10)
    }
}
