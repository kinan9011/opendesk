package de.swovo.opendesk.core.instance

import de.swovo.opendesk.core.model.PushMode
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.route
import de.swovo.opendesk.core.net.testApp
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InstanceResolverTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().also { it.start() } }
    @After fun stop() { runCatching { server.close() } }

    private fun resolver(dev: Boolean = true) = InstanceResolver(apiHttpClient(), testApp(), allowDevHosts = dev)
    private fun address() = "http://localhost:${server.port}"

    private val authConfig = """{"providers":[{"id":"google","name":"Google"}],"password_login":true,"signup_enabled":true,"passkeys":true,"turnstile_site_key":"0x4AAA","native":{"app_attest":false,"push":"off","android_push":"relay","relay_url":"https://api.opendesk.sh"}}"""

    @Test fun readsConfigJsonThenAuthConfig() = runBlocking {
        server.dispatcher = dispatcher {
            when (it.route) {
                "GET /config.json" -> json(body = """{"apiUrl":"${address()}/api","gatewayUrl":"ws://localhost:4000/socket","selfHosted":true}""")
                "GET /api/v1/auth/config" -> json(body = authConfig)
                else -> json(404)
            }
        }
        val (instance, config) = resolver().resolve(address())
        assertEquals("${address()}/api", instance.apiUrl.toString())
        assertEquals("ws://localhost:4000/socket", instance.gatewayUrl)
        assertTrue(instance.selfHosted)
        assertEquals(PushMode.Relay, config.native.androidPush)
        assertEquals(PushMode.Off, config.native.push)
        assertEquals("0x4AAA", config.turnstileSiteKey)
        assertTrue(config.humanCheckRequired)
        assertEquals("google", config.providers.single().id)
    }

    @Test fun fallsBackToTheSingleDomainShape() = runBlocking {
        server.dispatcher = dispatcher { if (it.route == "GET /v1/auth/config") json(body = authConfig) else json(404) }
        val (instance, _) = resolver().resolve(address())
        assertEquals(instance.appOrigin, instance.apiUrl)
        assertNull(instance.gatewayUrl)
    }

    @Test fun apiUrlFromConfigIsRevalidated() = runBlocking {
        server.dispatcher = dispatcher { json(body = """{"apiUrl":"http://api.evil.example"}""") }
        val failure = runCatching { resolver().resolve(address()) }.exceptionOrNull()
        assertTrue("got $failure", failure is InstanceException.Rejected)
    }

    @Test fun aForbiddenGatewayIsDropped() = runBlocking {
        server.dispatcher = dispatcher {
            if (it.route == "GET /config.json") json(body = """{"apiUrl":"${address()}","gatewayUrl":"ws://evil.example/socket"}""") else json(body = authConfig)
        }
        val (instance, _) = resolver().resolve(address())
        assertNull(instance.gatewayUrl)
    }

    @Test fun authConfigSendsTheClientHeader() = runBlocking {
        server.dispatcher = dispatcher { json(body = authConfig) }
        resolver().resolve(address())
        val request = server.takeRequest().let { first -> if (first.route == "GET /config.json") server.takeRequest() else first }
        assertEquals("android/1.2.3", request.headers["OD-Client"])
        assertNull(request.headers["Origin"])
    }

    @Test fun anInstanceWithoutNativeMemberHasNoPush() = runBlocking {
        server.dispatcher = dispatcher { json(body = """{"providers":[],"password_login":true}""") }
        val (_, config) = resolver().resolve(address())
        assertEquals(PushMode.Off, config.native.androidPush)
        assertFalse(config.passkeys)
        assertFalse(config.humanCheckRequired)
    }

    @Test fun notFoundWhenNothingAnswers() = runBlocking {
        server.dispatcher = dispatcher { json(404) }
        assertTrue(runCatching { resolver().resolve(address()) }.exceptionOrNull() is InstanceException.NotFound)
    }

    @Test fun unreachable() = runBlocking {
        val url = address()
        server.close()
        assertTrue(runCatching { resolver().resolve(url) }.exceptionOrNull() is InstanceException.Unreachable)
    }

    @Test fun rejectedAddressesNeverTouchTheNetwork() = runBlocking {
        val failure = runCatching { resolver(dev = false).resolve("http://desk.acme.com") }.exceptionOrNull()
        assertTrue(failure is InstanceException.Rejected)
        assertEquals(0, server.requestCount)
    }

    @Test fun cloudIsAConstant() = runBlocking {
        // Cloud's API host is fixed; only the auth config call would leave the device, so a rejected typo never does.
        assertEquals(Instance.CLOUD.apiUrl.host, "api.opendesk.sh")
    }
}
