package de.swovo.opendesk.core.settings.agent

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shape the server checks before it connects to an address a person typed: `netsafe.Guard.ValidateURL` (netsafe.go 140-173, `CheckHost` 113, `IsPublicIP` 67,
 * `blockedPrefixes` 20, `blockedHostnames` 61) and `mcp/handlers.go` validName 52, validHeaderName 66, validSecretValue 74. The app checks the shape and the literal
 * addresses only: the server's DNS check is the decider for a name (D6: a development instance's http loopback is refused here too).
 */
class McpRulesTest {
    @Test fun theUrlMustBeHttpsWithoutCredentials() {
        for (ok in listOf("https://mcp.example.com/sse", "https://mcp.example.com:8443/mcp?x=1", "HTTPS://Example.com", " https://mcp.example.com/a b ")) assertNull(ok, McpRules.urlProblem(ok))
        for (bad in listOf("", "   ", "http://example.com", "ftp://x.com", "example.com", "//example.com", "https:example.com", "https://user:pw@example.com", "https://@example.com",
            "https:///path", "https://exa mple.com", "https://example.com:abc", "https://example.com\u0001/", "mailto:a@b.c")) {
            assertNotNull(bad, McpRules.urlProblem(bad))
        }
    }

    @Test fun theUrlIsBoundedInBytesNotCharacters() {
        val base = "https://example.com/"
        assertNull(McpRules.urlProblem(base + "a".repeat(2000 - base.length)))
        assertNotNull(McpRules.urlProblem(base + "a".repeat(2001 - base.length)))
        // 1,000 two-byte characters are 2,000 bytes on their own: the Go check is len(raw), the schema's maxLength counts characters
        assertNotNull(McpRules.urlProblem(base + "é".repeat(1000)))
    }

    @Test fun loopbackInternalAndMetadataNamesAreRefused() {
        for (host in listOf("localhost", "LOCALHOST", "localhost.", "foo.localhost", "db.internal", "metadata.google.internal", "metadata.goog", "metadata.amazonaws.com",
            "instance-data", "instance-data.ec2.internal", "x.y.internal.")) {
            assertNotNull(host, McpRules.urlProblem("https://$host/x"))
        }
        assertNull(McpRules.urlProblem("https://internal-tools.example.com/"))
        assertNull(McpRules.urlProblem("https://notlocalhost.example.com/"))
    }

    @Test fun everyBlockedIpLiteralIsRefused() {
        val v4 = listOf("0.1.2.3", "10.1.1.1", "100.64.0.1", "100.127.255.255", "127.0.0.1", "169.254.169.254", "172.16.0.1", "172.31.255.255", "192.0.0.1", "192.0.2.1", "192.88.99.1",
            "192.168.0.1", "198.18.0.1", "198.19.255.255", "198.51.100.1", "203.0.113.1", "224.0.0.1", "239.255.255.255", "240.0.0.1", "255.255.255.255")
        for (ip in v4) assertNotNull(ip, McpRules.urlProblem("https://$ip/"))
        val v6 = listOf("::", "::1", "64:ff9b::1", "64:ff9b:1::1", "100::1", "2001::1", "2001:10::1", "2001:20::1", "2001:db8::1", "2002::1", "fc00::1", "fd12::1", "fe80::1",
            "fec0::1", "ff02::1", "fd00:ec2::254", "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::ffff:169.254.169.254")
        for (ip in v6) assertNotNull(ip, McpRules.urlProblem("https://[$ip]/"))
        assertNotNull("a port does not hide it", McpRules.urlProblem("https://127.0.0.1:8443/"))
        assertNotNull("a port on a bracketed literal does not hide it", McpRules.urlProblem("https://[::1]:8443/"))
    }

    @Test fun aPublicIpLiteralPasses() {
        for (ip in listOf("8.8.8.8", "1.1.1.1", "172.32.0.1", "100.63.255.255", "192.0.1.1", "198.20.0.1", "223.255.255.255")) assertNull(ip, McpRules.urlProblem("https://$ip/"))
        for (ip in listOf("2606:4700:4700::1111", "2001:4860:4860::8888")) assertNull(ip, McpRules.urlProblem("https://[$ip]/"))
    }

    @Test fun aHeaderNameIsAnHttpTokenAndNotHopByHopOrContent() {
        for (ok in listOf("X-Api-Key", "Authorization", "x_custom.header~1")) assertNull(ok, McpRules.headerNameProblem(ok))
        for (bad in listOf("", "bad name", "X:Y", "X-é", "Content-Type", "content-length", "Content-Anything", "Host", "Cookie", "Connection", "Keep-Alive", "Proxy-Authorization",
            "TE", "Trailer", "Transfer-Encoding", "Upgrade", "Accept", "User-Agent", "Mcp-Session-Id", "MCP-Protocol-Version", "Last-Event-ID", "x".repeat(101))) {
            assertNotNull(bad, McpRules.headerNameProblem(bad))
        }
        assertNull(McpRules.headerNameProblem("x".repeat(100)))
    }

    @Test fun aSecretValueHasNoSurroundingSpaceOrControl() {
        assertNull(McpRules.secretProblem("The token", "abc.DEF-123_xyz"))
        assertNull(McpRules.secretProblem("The token", "inner space\tand tab"))
        assertNull("bytes above 0x7f are allowed in a header value", McpRules.secretProblem("The token", "café"))
        for (bad in listOf(" lead", "trail ", "\tlead", "trail\t", "a\u0001b", "a\u007Fb", "a\nb", "a\rb", " nbsp")) assertNotNull(bad, McpRules.secretProblem("The token", bad))
    }

    @Test fun aTokenOf4096CharactersPassesAndOf4097Fails() {
        assertNull(McpRules.secretProblem("The token", "t".repeat(4096)))
        assertNotNull(McpRules.secretProblem("The token", "t".repeat(4097)))
    }

    @Test fun aSiteAddressWithoutASchemeGetsHttpsAndTheSameChecks() {
        assertNull(McpRules.siteUrlProblem("help.example.com/docs"))
        assertNull(McpRules.siteUrlProblem(" https://help.example.com "))
        for (bad in listOf("", "localhost/docs", "10.0.0.1", "http://example.com", "user:pw@example.com", "[::1]", "db.internal")) assertNotNull(bad, McpRules.siteUrlProblem(bad))
    }

    @Test fun aServerNameIsAWorkspaceNameOfSixtyCharacters() {
        assertNull(McpRules.nameProblem("Linear"))
        assertNotNull(McpRules.nameProblem("   "))
        assertNull(McpRules.nameProblem("a".repeat(60)))
        assertNotNull(McpRules.nameProblem("a".repeat(61)))
        assertNotNull("a link in a name is refused like every name", McpRules.nameProblem("see www.evil.com"))
    }

    @Test fun aLiteralAddressIsReadFromItsTextAloneLikeTheJvmReadsIt() {
        val valid = listOf("::", "::1", "1::", "2001:db8::1", "fe80::1", "fd00:ec2::254", "2606:4700:4700::1111", "1:2:3:4:5:6:7:8", "1:2:3:4:5:6:7::", "::2:3:4:5:6:7:8", "::ffff:127.0.0.1", "::ffff:8.8.8.8", "64:ff9b::1.2.3.4", "::127.0.0.1", "0:0:0:0:0:ffff:10.0.0.1", "ABCD:EF01::1")
        for (ok in valid) assertTrue(ok, java.util.Arrays.equals(java.net.InetAddress.getByName(ok).address, McpRules.literalAddress(ok)))
        for (bad in listOf("", "a:b.c", "1:2:3", ":::", "1::2::3", "12345::", "::1.2.3", "::1.2.3.4.5", "1:2:3:4:5:6:7:8:9", "g::1", ":1::", "1::2:", "::ffff:1.2.3.256", "::ffff:01.2.3.4", "1.2.3", "fe80::1%eth0", "::1 ")) assertNull(bad, McpRules.literalAddress(bad))
        assertTrue(java.util.Arrays.equals(byteArrayOf(8, 8, 8, 8), McpRules.literalAddress("8.8.8.8")))
        assertNull(McpRules.literalAddress("example.com"))
    }

    @Test fun aHostThatLooksLikeAnAddressButIsNotOneIsRefusedWithoutALookUp() {
        for (bad in listOf("https://[a:b.c]/", "https://[1:2:3]/", "https://[:::]/", "https://[fe80::1%25eth0]/", "https://[fe80::1%eth0]/")) assertNotNull(bad, McpRules.urlProblem(bad))
    }

    @Test fun aHostThatIsNumericInEveryLabelIsAnAddressSpellingAndRefused() {
        // what `inet_aton` reads: one to four labels, each decimal, octal (leading 0) or hex (0x)
        for (bad in listOf("0x7f.0.0.1", "0x7f.1", "0X7F.0.0.1", "0x7f000001", "127.0.0x0.1", "0177.0.0.1", "127.1", "2130706433", "0x7f.0x0.0x0.0x1", "0x.0x.0x.0x", "0x", "0x7f.0x1")) {
            assertNotNull("tool server: $bad", McpRules.urlProblem("https://$bad/"))
            assertNotNull("knowledge site: $bad", McpRules.siteUrlProblem(bad))
        }
    }

    @Test fun aHostWithAnyNameLabelIsANameEvenWhenALabelLooksLikeHex() {
        // a name is checked by the address it resolves to, not by its spelling: these resolve like any other public name
        for (ok in listOf("mcp.0x.org", "0x0.st", "example.0x1f.com", "0xample.com", "x0x1.example.com", "a.ox.example.com", "0x7f.example.com", "127.example.com", "1.2.3.4.example.com", "0xzz.1", "0x7f.0.0.0.1")) {
            assertNull("tool server: $ok", McpRules.urlProblem("https://$ok/"))
            assertNull("knowledge site: $ok", McpRules.siteUrlProblem(ok))
        }
    }

    @Test fun aPercentInAHostIsRefused() {
        for (bad in listOf("https://%31%32%37.0.0.1/", "https://exa%6dple.com/")) assertNotNull(bad, McpRules.urlProblem(bad))
    }

    @Test fun aHeaderNameIsTrimmedFirstLikeTheServerDoes() {
        assertNull(McpRules.headerNameProblem(" X-Key "))
        assertNull(McpRules.headerNameProblem("\u00A0X-Key"))
        assertNotNull(McpRules.headerNameProblem("   "))
        assertNotNull(McpRules.headerNameProblem(" Content-Type "))
    }
}
