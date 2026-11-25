package de.swovo.opendesk.core.net

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class PublicOnlyDnsTest {
    private fun answer(vararg ips: String) = Dns { ips.map { InetAddress.getByName(it) } }
    private fun refused(vararg ips: String, host: String = "cdn.example.com") = try { PublicOnlyDns(answer(*ips)).lookup(host); false } catch (_: UnknownHostException) { true }

    @Test fun aPublicAnswerPasses() { assertEquals(listOf(InetAddress.getByName("93.184.216.34")), PublicOnlyDns(answer("93.184.216.34")).lookup("cdn.example.com")) }

    @Test fun anyNonPublicAddressRefusesTheLookup() {
        for (ip in listOf("10.0.0.5", "127.0.0.1", "::1", "fd00::1", "169.254.169.254", "192.168.1.1", "172.16.5.5", "0.0.0.0", "100.64.0.1", "224.0.0.1", "ff02::1", "fe80::1", "::ffff:10.0.0.5", "::ffff:127.0.0.1"))
            assertTrue(ip, refused(ip))
    }

    @Test fun aMixedAnswerIsRefusedWhole() { assertTrue(refused("93.184.216.34", "10.0.0.5")); assertTrue(refused("2606:2800:220:1::1", "fd00::1")) }

    @Test fun anExemptHostMayBePrivate() {
        val dns = PublicOnlyDns(answer("10.0.0.5"), exempt = { setOf("api.corp.example") })
        assertEquals(1, dns.lookup("api.corp.example").size)
        try { dns.lookup("other.example"); fail() } catch (_: UnknownHostException) { }
    }

    @Test fun anEmptyAnswerIsNotAPass() { assertTrue(refused()) }
}
