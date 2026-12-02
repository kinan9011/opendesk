package de.swovo.opendesk.core.instance

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstanceUrlTest {
    private fun ok(raw: String, dev: Boolean = false) = (InstanceUrl.normalize(raw, dev) as InstanceUrlResult.Ok).origin.toString()
    private fun rejected(raw: String, dev: Boolean = false) = (InstanceUrl.normalize(raw, dev) as InstanceUrlResult.Rejected).reason

    @Test fun addsHttpsAndStripsThePath() {
        assertEquals("https://desk.acme.com/", ok("desk.acme.com"))
        assertEquals("https://desk.acme.com/", ok("  https://desk.acme.com/inbox/mine?x=1#f "))
        assertEquals("https://desk.acme.com:8443/", ok("https://desk.acme.com:8443/a"))
        assertEquals("https://desk.acme.com/", ok("DESK.Acme.COM."))
    }

    @Test fun emptyAndMalformed() {
        assertEquals(InstanceUrlError.Empty, rejected("   "))
        assertEquals(InstanceUrlError.Invalid, rejected("ftp://desk.acme.com"))
        assertEquals(InstanceUrlError.Invalid, rejected("javascript://x"))
        assertEquals(InstanceUrlError.Invalid, rejected("nodots"))
        assertEquals(InstanceUrlError.Invalid, rejected("https://"))
    }

    @Test fun rejectsHttp() {
        assertEquals(InstanceUrlError.Insecure, rejected("http://desk.acme.com"))
        assertEquals(InstanceUrlError.Insecure, rejected("HTTP://desk.acme.com"))
        assertEquals(InstanceUrlError.Insecure, rejected("http://localhost:8080"))
        assertEquals(InstanceUrlError.Insecure, rejected("http://desk.acme.com", dev = true))
    }

    @Test fun rejectsUserinfo() {
        assertEquals(InstanceUrlError.Userinfo, rejected("https://user:pw@desk.acme.com"))
        assertEquals(InstanceUrlError.Userinfo, rejected("https://user@desk.acme.com"))
        assertEquals(InstanceUrlError.Userinfo, rejected("user@desk.acme.com"))
        assertEquals(InstanceUrlError.Userinfo, rejected("https://desk.acme.com@evil.example"))
        assertEquals(InstanceUrlError.Userinfo, rejected("https://@desk.acme.com"))
    }

    @Test fun rejectsPrivateAndLoopback() {
        for (host in listOf(
            "localhost", "app.localhost", "printer.local", "127.0.0.1", "127.255.255.254", "10.0.0.1", "10.255.255.255", "172.16.0.1", "172.31.255.255",
            "192.168.1.5", "169.254.169.254", "0.0.0.0", "100.64.0.1", "[::1]", "[::]", "[fe80::1]", "[fd00::1]", "[fc00::1]", "[::ffff:10.0.0.1]", "[::ffff:127.0.0.1]",
            "224.0.0.1",
        )) {
            assertEquals("$host must be refused", InstanceUrlError.PrivateHost, rejected("https://$host"))
        }
    }

    @Test fun publicAddressesNextToPrivateRangesAreAllowed() {
        for (host in listOf("172.15.0.1", "172.32.0.1", "192.169.0.1", "11.0.0.1", "100.63.0.1", "100.128.0.1", "8.8.8.8", "[2606:4700::1111]")) {
            assertTrue("$host is public", InstanceUrl.normalize("https://$host") is InstanceUrlResult.Ok)
        }
    }

    @Test fun rejectsNumericHostTricks() {
        for (host in listOf("2130706433.1", "0x7f.0.0.1", "0177.0.0.1", "127.1", "0x7f000001.1", "127.0.0.1.", "012.0.0.1", "0xa.0.0.1")) {
            val result = InstanceUrl.normalize("https://$host")
            assertTrue("$host must not be accepted: $result", result is InstanceUrlResult.Rejected)
        }
        assertEquals(InstanceUrlError.PrivateHost, rejected("https://2130706433."))
        assertEquals(InstanceUrlError.Invalid, rejected("https://999.1.1.1"))
    }

    @Test fun cloudOnlyByExactHost() {
        for (alias in listOf("opendesk.sh", "www.opendesk.sh", "app.opendesk.sh", "https://app.opendesk.sh/inbox")) assertEquals(Instance.CLOUD_APP_ORIGIN.toString(), ok(alias))
        assertEquals("https://app.opendesk.sh.evil.example/", ok("app.opendesk.sh.evil.example"))
        assertFalse(Instance(ok("app.opendesk.sh.evil.example").toHttpUrl(), "https://api.evil.example".toHttpUrl()).isCloud)
        assertFalse(Instance.CLOUD.copy(selfHosted = true).isCloud)
        assertTrue(Instance.CLOUD.isCloud)
    }

    @Test fun debugFlagAllowsLocalhostOnly() {
        assertEquals("http://localhost:8080/", ok("http://localhost:8080", dev = true))
        assertEquals("http://10.0.2.2:5173/", ok("http://10.0.2.2:5173", dev = true))
        assertEquals(InstanceUrlError.PrivateHost, rejected("https://192.168.1.5", dev = true))
        assertEquals(InstanceUrlError.Insecure, rejected("http://192.168.1.5", dev = true))
        assertEquals(InstanceUrlError.Insecure, rejected("http://127.0.0.1:8080", dev = true))
    }

    @Test fun apiAddressFromConfigIsRevalidated() {
        val origin = "https://desk.acme.com/".toHttpUrl()
        assertEquals("https://api.acme.com/", InstanceUrl.validatedApi("https://api.acme.com", origin, false).toString())
        assertEquals("https://desk.acme.com/api", InstanceUrl.validatedApi("/api", origin, false).toString())
        assertNull(InstanceUrl.validatedApi("http://api.acme.com", origin, false))
        assertNull(InstanceUrl.validatedApi("https://u:p@api.acme.com", origin, false))
        assertNull(InstanceUrl.validatedApi("https://10.0.0.5", origin, false))
        assertNull(InstanceUrl.validatedApi("ftp://api.acme.com", origin, false))
    }

    @Test fun gatewayMustBeSecureWebSocket() {
        val origin = "https://desk.acme.com/".toHttpUrl()
        assertEquals("wss://gw.acme.com/socket", InstanceUrl.validatedGateway("wss://gw.acme.com/socket", origin, false))
        assertEquals("wss://desk.acme.com/socket", InstanceUrl.validatedGateway("/socket", origin, false))
        assertNull(InstanceUrl.validatedGateway("ws://gw.acme.com/socket", origin, false))
        assertNull(InstanceUrl.validatedGateway("https://gw.acme.com/socket", origin, false))
        assertNull(InstanceUrl.validatedGateway("wss://10.0.0.5/socket", origin, false))
        assertNull(InstanceUrl.validatedGateway("wss://u:p@gw.acme.com/socket", origin, false))
        assertEquals("ws://localhost:4000/socket", InstanceUrl.validatedGateway("ws://localhost:4000/socket", "http://localhost:5173/".toHttpUrl(), true))
    }

    @Test fun storageKeyAndDisplay() {
        val instance = Instance("https://desk.acme.com:8443/".toHttpUrl(), "https://API.acme.com/".toHttpUrl())
        assertEquals("https://api.acme.com", instance.storageKey)
        assertEquals("desk.acme.com:8443", instance.displayHost)
        assertEquals("wss://desk.acme.com:8443/socket", instance.resolvedGatewayUrl)
        assertEquals("opendesk.sh", Instance.CLOUD.displayHost)
    }
}
