package de.swovo.opendesk.core.push

import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.route
import de.swovo.opendesk.core.net.testApp
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.support.AppLog
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

class FakeTokens(@Volatile var value: String?) : PushTokenSource {
    var asked = 0
    override suspend fun token(): String? { asked++; return value }
}

class PushManagerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var relay: MockWebServer
    private val relayRequests = CopyOnWriteArrayList<okhttp3.Headers>()
    private val relayBodies = CopyOnWriteArrayList<String>()
    private val logged = CopyOnWriteArrayList<AppLog.Event>()
    private val tokens = FakeTokens("fcm-token-1")
    @Volatile private var permitted = true
    private lateinit var push: PushManager

    @Before fun start() = runBlocking {
        f = SessionFixture.start(tmp.root)
        relay = MockWebServer().also { it.start() }
        relay.dispatcher = dispatcher { r ->
            relayRequests += r.headers; relayBodies += r.bodyText
            if (r.route == "POST /v1/push/relay/register") json(body = """{"relay_token":"sealed-relay-token"}""") else json(404)
        }
        AppLog.sink = { logged += it }
        push = build(configured = true)
        f.api.user("ada")
        f.store.bootstrap()
    }

    private fun build(configured: Boolean, source: PushTokenSource = tokens) = PushManager(f.store, source, apiHttpClient(), testApp(), configured, { permitted }, allowDevHosts = true)

    @After fun stop() { AppLog.sink = { }; runCatching { f.server.close() }; runCatching { relay.close() } }

    private fun devicePosts() = f.api.bodies["POST /v1/me/devices"].orEmpty()
    private suspend fun signedInReady() { f.signIn("ada"); f.until { it.authConfig != null }; }

    @Test fun directModeRegistersTheTokenForTheOpenAccount() = runBlocking {
        f.api.androidPush = "direct"
        signedInReady()
        push.sessionReady()
        val body = devicePosts().single()
        assertEquals("android", body["platform"]!!.jsonPrimitive.content)
        assertEquals("fcm-token-1", body["token"]!!.jsonPrimitive.content)
        assertEquals("production", body["environment"]!!.jsonPrimitive.content)
        assertEquals("1.2.3", body["app_version"]!!.jsonPrimitive.content)
        assertEquals("Pixel", body["name"]!!.jsonPrimitive.content)
        assertNull(body["relay_token"])
        val account = f.store.state.value.activeAccount!!
        assertEquals(PushManager.digest("fcm-token-1"), account.pushDigest)
        assertNotNull(account.deviceId)
        assertEquals(PushManager.Status.Enabled, push.status.value)
    }

    @Test fun relayModeExchangesTheTokenAtTheRelayThenRegistersTheSealedOne() = runBlocking {
        f.api.androidPush = "relay"
        f.api.relayUrl = "http://localhost:${relay.port}"
        signedInReady()
        push.sessionReady()
        val sent = Json.parseToJsonElement(relayBodies.single()).jsonObject
        assertEquals("android", sent["platform"]!!.jsonPrimitive.content)
        assertEquals("fcm-token-1", sent["token"]!!.jsonPrimitive.content)
        assertEquals("production", sent["environment"]!!.jsonPrimitive.content)
        assertEquals("the instance's API origin", "http://localhost:${f.server.port}", sent["instance"]!!.jsonPrimitive.content)
        assertEquals("android/1.2.3", relayRequests.single()["OD-Client"])
        assertNull(relayRequests.single()["Origin"])
        val body = devicePosts().single()
        assertEquals("sealed-relay-token", body["relay_token"]!!.jsonPrimitive.content)
        assertNull("the raw token never goes to the instance in relay mode", body["token"])
    }

    @Test fun anInsecureOrPrivateRelayAddressIsNotUsed() = runBlocking {
        f.api.androidPush = "relay"
        f.api.relayUrl = "http://relay.example.com"
        signedInReady()
        push.sessionReady()
        assertTrue(devicePosts().isEmpty())
        assertTrue(relayBodies.isEmpty())
    }

    @Test fun offModeRegistersNothingAndSaysSo() = runBlocking {
        f.api.androidPush = "off"
        signedInReady()
        push.sessionReady()
        assertTrue(devicePosts().isEmpty())
        assertEquals(0, tokens.asked)
        assertEquals(PushManager.Status.Off, push.status.value)
    }

    @Test fun aBuildWithoutFirebaseDoesNothing() = runBlocking {
        f.api.androidPush = "direct"
        val bare = build(configured = false)
        signedInReady()
        bare.sessionReady()
        bare.onNewToken("t")
        assertTrue(devicePosts().isEmpty())
        assertEquals(PushManager.Status.Unconfigured, bare.status.value)
    }

    @Test fun withoutPermissionItAsksFirstThenRegisters() = runBlocking {
        f.api.androidPush = "direct"
        permitted = false
        signedInReady()
        push.sessionReady()
        assertTrue(devicePosts().isEmpty())
        assertEquals(PushManager.Status.NeedsPermission, push.status.value)
        permitted = true
        push.permissionChanged()
        assertEquals(1, devicePosts().size)
        assertEquals(PushManager.Status.Enabled, push.status.value)
    }

    @Test fun aTokenIsSentAgainOnlyWhenItChanges() = runBlocking {
        f.api.androidPush = "direct"
        signedInReady()
        push.sessionReady()
        push.sessionReady()
        assertEquals("unchanged: once", 1, devicePosts().size)
        push.onNewToken("fcm-token-2")
        assertEquals(2, devicePosts().size)
        assertEquals("fcm-token-2", devicePosts().last()["token"]!!.jsonPrimitive.content)
        push.onNewToken("fcm-token-2")
        assertEquals(2, devicePosts().size)
        assertEquals(PushManager.digest("fcm-token-2"), f.store.state.value.activeAccount!!.pushDigest)
    }

    @Test fun theTokenIsNeverInAUrlOrALogLine() = runBlocking {
        f.api.androidPush = "direct"
        signedInReady()
        push.sessionReady()
        for (request in f.api.requests) {
            assertFalse(request.url.toString().contains("fcm-token"))
            for ((_, value) in request.headers) assertFalse(value.contains("fcm-token"))
        }
        assertTrue("logged only fixed events: $logged", logged.none { it.name.contains("fcm") })
    }

    @Test fun aMissingOrOversizedTokenRegistersNothing() = runBlocking {
        f.api.androidPush = "direct"
        signedInReady()
        val none = build(true, FakeTokens(null))
        none.sessionReady()
        assertTrue(devicePosts().isEmpty())
        assertTrue(logged.contains(AppLog.Event.PushTokenFailed))
        val huge = build(true, FakeTokens("x".repeat(1025)))
        huge.sessionReady()
        assertTrue(devicePosts().isEmpty())
    }

    @Test fun aRefusedRegistrationKeepsTheAppWorking() = runBlocking {
        f.api.androidPush = "direct"
        signedInReady()
        // Both token and relay_token absent is refused by the model; a token source that returns an empty string never posts.
        build(true, FakeTokens("")).sessionReady()
        assertTrue(devicePosts().isEmpty())
        assertEquals(Phase.Ready, f.store.state.value.phase)
    }

    @Test fun theSecondAccountOnAServerTakesTheDeviceFromTheFirst() = runBlocking {
        f.api.androidPush = "direct"
        f.signIn("ada"); f.until { it.authConfig != null }
        push.sessionReady()
        val first = f.store.state.value.activeAccount!!
        assertNotNull(first.deviceId)
        f.api.user("bob")
        f.signIn("bob")
        push.sessionReady()
        val accounts = f.store.state.value.accounts
        assertNotNull(accounts.first { it.userId == "bob" }.deviceId)
        assertNull("one device per token per server", accounts.first { it.userId == "ada" }.deviceId)
    }

    @Test fun signingOutRemovesThePhonesDeviceBeforeTheSessionEnds() = runBlocking {
        f.api.androidPush = "direct"
        f.store.onBeforeRevoke = push::beforeRevoke
        signedInReady()
        push.sessionReady()
        val id = f.store.state.value.activeAccount!!.deviceId!!
        f.store.signOut()
        val order = f.api.requests.map { it.route }
        val delete = order.indexOfFirst { it == "DELETE /v1/me/devices/$id" }
        val logout = order.indexOfFirst { it == "POST /v1/auth/logout" }
        assertTrue("device removed ($order)", delete >= 0)
        assertTrue("before the logout call", delete < logout)
        assertTrue(f.api.devices.isEmpty())
    }

    @Test fun aSessionThatEndedElsewhereDeletesNothingFromThePhone() = runBlocking {
        f.api.androidPush = "direct"
        f.store.onBeforeRevoke = push::beforeRevoke
        signedInReady()
        push.sessionReady()
        f.api.revoke(f.api.sessions.last())
        runCatching { f.store.api.get<de.swovo.opendesk.core.model.Me>("v1/me", workspace = de.swovo.opendesk.core.net.WorkspaceScope.None) }
        f.until { it.phase == Phase.SignedOut }
        assertTrue("no explicit delete: the server removed it with the session", f.api.requests.none { it.method == "DELETE" && it.url.encodedPath.startsWith("/v1/me/devices") })
    }
}
