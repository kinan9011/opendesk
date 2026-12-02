package de.swovo.opendesk.core.settings.channels

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shape of a custom domain (`internal/helpdesk/helpdomains/hostname.go` 29-61, without the public-suffix and own-host rules) and the words for its state. */
class HelpDomainRulesTest {
    private fun brand(domain: String) = Json.parseToJsonElement("""{"id":"b1","name":"A","help_center":{"enabled":true,"domain":$domain}}""").jsonObject

    @Test fun aHostIsLowercasedAndAUrlIsReducedToItsHost() {
        assertEquals("help.example.com", HelpDomainRules.clean("Help.Example.COM"))
        assertEquals("help.example.com", HelpDomainRules.clean("  https://Help.Example.com/path?x=1#y "))
        assertEquals("help.example.com", HelpDomainRules.clean("help.example.com."))
        assertEquals("help.example.com", HelpDomainRules.clean("help.example.com/a/b"))
        assertEquals("a name with non-ASCII letters is sent as typed: the server maps it", "bücher.example.com", HelpDomainRules.clean("bücher.example.com"))
    }

    @Test fun ipsPortsSpacesAndNonsenseAreRefused() {
        for (bad in listOf("", "   ", "192.168.1.1", "help.example.com:8080", "https://help.example.com:8443", "help example.com", "http://", "-a.example.com", "help..example.com", "help.example.c_m", "localhost", "a.b.1", "[::1]", "x".repeat(300) + ".com"))
            assertNull(bad, HelpDomainRules.clean(bad))
        assertEquals("Enter the hostname without a port.", HelpDomainRules.problem("help.example.com:8080"))
        assertEquals("Enter a hostname such as help.example.com.", HelpDomainRules.problem("192.168.1.1"))
        assertNull(HelpDomainRules.problem("help.example.com"))
    }

    @Test fun theTypedTextIsBounded() {
        assertNotNull(HelpDomainRules.problem("a.".repeat(200) + "example.com"))
        assertNull(HelpDomainRules.clean("a".repeat(HelpDomainRules.MAX_TYPED + 1)))
    }

    @Test fun aBrandWithNoAddressHasNoView() {
        assertNull(HelpDomainRules.view(brand("null")))
        assertNull(HelpDomainRules.view(Json.parseToJsonElement("""{"id":"b1"}""").jsonObject))
    }

    @Test fun activeIsSaidOnlyForStatusActive() {
        val pending = HelpDomainRules.view(brand("""{"hostname":"help.example.com","status":"pending","problem":"txt_missing","records":[{"type":"TXT","name":"_opendesk-verify.help.example.com","value":"opendesk-verify=t","ok":true},{"type":"CNAME","name":"help.example.com","value":"c.example","ok":true}],"verified_at":"2026-01-01T00:00:00Z"}"""))!!
        assertFalse("every record found and a verified_at, but the server says pending", HelpDomainRules.active(pending)); assertEquals("Waiting for the DNS records", HelpDomainRules.statusTitle(pending))
        val active = HelpDomainRules.view(brand("""{"hostname":"help.example.com","status":"active","problem":"","records":[]}"""))!!
        assertTrue(HelpDomainRules.active(active)); assertEquals("Active", HelpDomainRules.statusTitle(active)); assertTrue(HelpDomainRules.statusLine(active).contains("help.example.com"))
        val failed = HelpDomainRules.view(brand("""{"hostname":"help.example.com","status":"failed","problem":"certificate_failed","records":[]}"""))!!
        assertFalse(HelpDomainRules.active(failed)); assertEquals("Not working", HelpDomainRules.statusTitle(failed))
    }

    @Test fun everyProblemHasLocalWordsAndAnUnknownOneHasNone() {
        for (code in listOf("txt_missing", "cname_missing", "domain_taken", "certificate_pending", "certificate_failed", "provider_error")) assertTrue(code, HelpDomainRules.problemLine(code)!!.isNotBlank() && !HelpDomainRules.problemLine(code)!!.contains("—"))
        assertNull(HelpDomainRules.problemLine("brand_new_code")); assertNull(HelpDomainRules.problemLine(""))
    }

    @Test fun theRecordsAreBoundedPlainText() {
        val v = HelpDomainRules.view(brand("""{"hostname":"help.example.com","status":"pending","problem":"","records":[${(1..20).joinToString(",") { """{"type":"TXT","name":"n$it","value":"${"v".repeat(500)}","ok":false}""" }}]}"""))!!
        assertEquals(10, v.records.size); assertTrue(v.records.all { it.value.length <= 301 })
    }

    @Test fun aNonAsciiHostIsNeverMappedToAnotherHost() {
        // java.net.IDN is IDNA2003 (a sharp s becomes "ss"); Go's idna.Lookup keeps it. The app checks the shape and the server decides, so the host stays as typed.
        assertEquals("hilfe.straße.de", HelpDomainRules.clean("Hilfe.Straße.DE"))
        assertNull(HelpDomainRules.problem("hilfe.straße.de"))
        assertNull(HelpDomainRules.clean("hilfe.stra ße.de")); assertNull("a single label", HelpDomainRules.clean("straße")); assertNull(HelpDomainRules.clean("-hilfe.straße.de"))
    }

    @Test fun userinfoIsStrippedBeforeThePortIsLookedFor() {
        assertNull(HelpDomainRules.problem("https://user:pw@help.example.com/x"))
        assertEquals("Enter the hostname without a port.", HelpDomainRules.problem("https://user@help.example.com:8443"))
    }

    @Test fun theStatusLineIsBoundedPlainText() {
        val d = HelpDomainView("a".repeat(60) + "." + "b".repeat(60) + ".example.com", "active", "", emptyList())
        assertTrue(HelpDomainRules.statusLine(d).length <= 80 + "Your help center is served at .".length + 1)
    }
}
