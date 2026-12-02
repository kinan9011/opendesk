package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Me
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

/** Nothing the demo does ever reaches a host: the transport cuts the chain, and its DNS and sockets fail the moment anything asks them. */
class DemoNoNetworkTest {
    @Test fun noCallEverReachesTheNetwork() = runBlocking {
        val rig = DemoRig(DemoBackend.create(strict = false))
        repeat(5) { rig.api.get<Me>("v1/me") }
        rig.raw("GET", "anything").close()
        rig.raw("POST", "anything", "{}").close()
        assertEquals("the demo's DNS was never asked", 0, rig.guard.dnsLookups)
        assertEquals("no socket was ever created", 0, rig.guard.sockets)
    }

    @Test fun theDemoClientHasNoCacheNoRedirectsAndItsDnsAndSocketsFail() {
        val rig = DemoRig()
        assertNull(rig.http.cache)
        assertFalse(rig.http.followRedirects)
        assertFalse(rig.http.followSslRedirects)
        val dns: Dns = rig.http.dns
        try {
            dns.lookup("example.org")
            fail("the demo's DNS must refuse")
        } catch (expected: UnknownHostException) { }
        assertEquals(1, rig.guard.dnsLookups)
        try {
            rig.http.socketFactory.createSocket()
            fail("the demo's socket factory must refuse")
        } catch (expected: IOException) { }
        try {
            rig.http.socketFactory.createSocket("example.org", 443)
            fail()
        } catch (expected: IOException) { }
        try {
            rig.http.socketFactory.createSocket(InetAddress.getLoopbackAddress(), 443)
            fail()
        } catch (expected: IOException) { }
        assertEquals(3, rig.guard.sockets)
    }

    @Test fun theInterceptorAnswersWithoutProceeding() {
        // If the chain were continued the request would go to the demo's DNS first; a host that never resolves proves it did not.
        val rig = DemoRig(DemoBackend.create(strict = false))
        rig.raw("GET", "me").use { assertEquals(200, it.code) }
        assertEquals(0, rig.guard.dnsLookups)
        assertTrue(rig.backend.hits.contains("GET me"))
    }

    @Test fun theWebSocketUpgradeNeverOpens() {
        val rig = DemoRig(DemoBackend.create(strict = false))
        val request = okhttp3.Request.Builder().url("https://api.demo.opendesk.invalid/socket/websocket").build()
        val failed = java.util.concurrent.CountDownLatch(1)
        rig.http.newWebSocket(request, object : okhttp3.WebSocketListener() {
            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) { failed.countDown() }
            override fun onOpen(webSocket: okhttp3.WebSocket, response: okhttp3.Response) { throw AssertionError("a demo web socket opened") }
        })
        assertTrue(failed.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, rig.guard.sockets)
    }
}
