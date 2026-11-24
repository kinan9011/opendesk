package de.swovo.opendesk.core.net

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.support.AppInfo
import de.swovo.opendesk.core.support.Clock
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

class FakeClock(var now: Long = 1_000_000) : Clock {
    override fun nowMs(): Long = now
}

/** Remembers every value stored, so a test can see what reached storage. */
class RecordingSlot : RefreshTokenSlot {
    val stored = mutableListOf<String>()
    @Volatile var current: Secret? = null
    override suspend fun get(): Secret? = current
    override suspend fun set(token: Secret) { stored += token.reveal(); current = token }
    override suspend fun clear() { current = null }
}

fun json(code: Int = 200, body: String = "{}", vararg headers: Pair<String, String>): MockResponse =
    MockResponse.Builder().code(code).body(body).apply { headers.forEach { (k, v) -> addHeader(k, v) } }.build()

fun dispatcher(handler: (RecordedRequest) -> MockResponse): Dispatcher = object : Dispatcher() {
    override fun dispatch(request: RecordedRequest): MockResponse = handler(request)
}

val RecordedRequest.route: String get() = "${method} ${url.encodedPath}"
val RecordedRequest.bodyText: String get() = body?.utf8() ?: ""

fun testInstance(server: MockWebServer) = Instance(server.url("/"), server.url("/"), null, true)

fun testApp() = AppInfo("1.2.3", "Pixel")

fun testScope() = CoroutineScope(SupervisorJob() + Dispatchers.IO)

fun testClient(
    server: MockWebServer,
    slot: RefreshTokenSlot = RecordingSlot(),
    clock: Clock = FakeClock(),
    scope: CoroutineScope = testScope(),
    onSignedOut: suspend (ApiClient) -> Unit = {},
) = ApiClient(testInstance(server), apiHttpClient(), slot, testApp(), scope, clock, allowDevHosts = true, onSignedOut = onSignedOut)

fun tokens(access: String = "access-1", refresh: String = "refresh-1", expires: Int = 900) =
    """{"access_token":"$access","expires_in":$expires,"refresh_token":"$refresh"}"""
