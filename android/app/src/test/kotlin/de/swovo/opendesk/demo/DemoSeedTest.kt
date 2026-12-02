package de.swovo.opendesk.demo

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo's world is invented and plain: no real address, company or name, nothing that looks like a secret, and every id stable and unique. */
class DemoSeedTest {
    private val rig = DemoRig(DemoBackend.create(strict = true))
    private val routes = listOf(
        "me", "members", "teams", "tags", "views", "saved-replies", "mailboxes", "tickets?limit=100&status=open,pending,on_hold,solved,closed", "tickets?spam=true", "notifications", "contacts?limit=100", "companies",
        "kb/collections", "kb/articles?limit=100", "changelog/entries?limit=100", "changelog/categories", "wiki/pages?area=wiki", "wiki/pages?area=pages", "wiki/trash?area=wiki", "workspace", "sla-policies",
        "business-hours", "me/notification-preferences", "brands", "reports/overview?from=2026-06-01&to=2026-06-30", "reports/agents?from=2026-06-01&to=2026-06-30",
    )
    private val everything: String by lazy {
        routes.joinToString("\n") { rig.raw("GET", it).use { r -> check(r.code == 200) { "$it answered ${r.code}" }; r.body.string() } } +
            listOf("tkt-1", "tkt-2", "tkt-5", "tkt-9").joinToString("\n") { rig.raw("GET", "tickets/$it/messages").use { r -> r.body.string() } } +
            listOf("wp-1", "wp-2", "wp-6", "pg-1").joinToString("\n") { rig.raw("GET", "wiki/pages/$it").use { r -> r.body.string() } }
    }

    @Test fun everyAddressIsOnAReservedExampleDomain() {
        val emails = Regex("""[A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+\.[A-Za-z]{2,})""").findAll(everything).map { it.groupValues[1].lowercase() }.toSet()
        assertTrue(emails.size >= 5)
        for (d in emails) assertTrue("$d is not an example domain", d.endsWith(".example") || d == "example.com" || d.endsWith(".example.com"))
    }

    @Test fun everyAddressOfAWebSiteIsOnAnExampleHostOrOurOwn() {
        val hosts = Regex("""https?://([A-Za-z0-9.-]+)""").findAll(everything).map { it.groupValues[1].lowercase() }.toSet()
        for (h in hosts) assertTrue("$h is not an example host", h.endsWith(".example") || h == "example.com" || h.endsWith("opendesk.sh") || h.endsWith(".invalid"))
    }

    @Test fun nothingLooksLikeASecret() {
        for (bad in listOf("Bearer ", "sk_", "sk-", "pk_", "AKIA", "BEGIN PRIVATE", "xoxb-", "ghp_", "password", "secret", "api_key", "whsec_")) assertFalse("the seed holds '$bad'", everything.contains(bad, ignoreCase = true))
        // No long token-like run of letters and digits mixed (a hash, a key, a base64 blob), apart from ids and the dates' own digits.
        val runs = Regex("""[A-Za-z0-9+/_=-]{32,}""").findAll(everything).map { it.value }.filter { it.any(Char::isDigit) && it.any(Char::isLetter) }.toList()
        assertEquals(emptyList<String>(), runs.filterNot { it.startsWith("2026") })
    }

    @Test fun noRouteReturnsASecretOrACredential() {
        for (route in routes) rig.raw("GET", route).use { r -> val body = r.body.string(); for (k in listOf("\"token\"", "\"secret\"", "\"password\"", "\"api_key\"", "\"refresh_token\"", "\"access_token\"")) assertFalse("$route has $k", body.contains(k)) }
    }

    @Test fun idsAreUniqueAndStableAcrossTwoWorlds() {
        val a = DemoRig(DemoBackend.create(strict = true)); val b = DemoRig(DemoBackend.create(strict = true))
        fun ids(r: DemoRig) = r.raw("GET", "tickets?limit=100&status=open,pending,on_hold,solved,closed").use { kotlinx.serialization.json.Json.parseToJsonElement(it.body.string()).jsonObject["data"]!!.let { d -> (d as kotlinx.serialization.json.JsonArray).map { t -> t.jsonObject["id"]!!.jsonPrimitive.content } } }
        assertEquals(ids(a), ids(b))
        assertEquals(ids(a).size, ids(a).toSet().size)
    }

    @Test fun thePeopleAreInventedNotTheNamesOfKnownPeopleOrBrands() {
        for (name in listOf("Microsoft", "Google", "Apple", "Amazon", "Stripe", "Zendesk", "Intercom", "Slack", "Tesla", "Facebook", "Netflix")) assertFalse("the seed names $name", everything.contains(name))
    }
}
