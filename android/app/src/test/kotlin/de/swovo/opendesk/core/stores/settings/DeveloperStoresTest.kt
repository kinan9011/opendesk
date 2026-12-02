package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.ApiKey
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.Webhook
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.FlattenJson
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.OutboundUrl
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AccountStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

abstract class DeveloperTestBase : StoreTestBase() {
    @get:Rule val tmp = TemporaryFolder()
    lateinit var f: SessionFixture
    lateinit var accounts: AccountStore
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val presenter = SecretPresenter(scope, FakeClipboard())
    val gate = Gate { Role.Admin }
    fun stepUp(): StepUp {
        f = runBlocking { SessionFixture.start(tmp.newFolder()) }
        f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        return StepUp(accounts)
    }
    @After fun stopFixture() { runCatching { f.server.close() } }
    fun asked() = runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }
}

class ApiKeysStoreTest : DeveloperTestBase() {
    private fun store(g: Gate = gate, secrets: SecretPresenter = presenter) = ApiKeysStore(desk.client, bound, g, stepUp(), secrets) { 1_800_000_000_000L }
    private val created = """{"id":"k1","name":"CI","prefix":"od_live_ab12cd34","scopes":["tickets:read"],"created_at":"2026-01-01T00:00:00Z","secret":"od_live_ab12cd34SECRETSECRET"}"""

    @Test fun aCreatedKeyReachesThePresenterAndNoStateHoldsIt() = runBlocking {
        desk.on("POST /v1/api-keys") { json(201, created) }
        val s = store()
        assertNull(s.create("CI", setOf("tickets:read"), 90, false))
        val shown = presenter.shown.value!!
        assertEquals(SecretPresenter.Kind.ApiKey, shown.kind)
        assertEquals("od_live_ab12cd34SECRETSECRET", shown.items.single().value.reveal())
        assertFalse(s.state.value.toString().contains("SECRETSECRET"))
        assertEquals(listOf("k1"), s.state.value.keys.map { it.id })
        val body = bodyOf("POST /v1/api-keys")
        assertEquals("CI", body["name"]!!.jsonPrimitive.content)
        assertTrue(body["expires_at"]!!.jsonPrimitive.content.startsWith("2027-0") || body["expires_at"]!!.jsonPrimitive.content.startsWith("2027"))
        presenter.dismiss()
    }

    @Test fun aSecretAlreadyOnScreenDoesNotLoseTheNewOneSilently() = runBlocking {
        desk.on("POST /v1/api-keys") { json(201, created) }
        presenter.show("other", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("x", de.swovo.opendesk.core.support.Secret("other"))))
        val s = store()
        assertEquals("Close the secret on screen first, then create the key again.", s.create("CI", setOf("tickets:read"), null, false))
        assertTrue("no key was made whose secret could not be shown", desk.requests("POST /v1/api-keys").isEmpty())
        presenter.dismiss()
    }

    @Test fun anInvalidFormNeverReachesTheNetwork() = runBlocking {
        val s = store()
        assertNotNull(s.create(" ", setOf("tickets:read"), null, false))
        assertEquals("Pick at least one permission.", s.create("CI", setOf("nope:scope"), null, false))
        assertTrue(desk.requests("POST /v1/api-keys").isEmpty())
    }

    @Test fun oneKeyPerAttemptAndAChangedBodyGetsANewOne() = runBlocking {
        var n = 0
        desk.on("POST /v1/api-keys") { if (n++ < 2) json(500, """{"detail":"down"}""") else json(201, created) }
        val s = store()
        s.create("CI", setOf("tickets:read"), null, false); s.create("CI", setOf("tickets:read"), null, false)
        s.create("CI2", setOf("tickets:read"), null, false)
        val keys = desk.requests("POST /v1/api-keys").map { it.headers["Idempotency-Key"] }
        assertEquals(keys[0], keys[1]); assertNotEquals(keys[1], keys[2])
        presenter.dismiss()
    }

    @Test fun twoTapsCreateOnce() = runBlocking {
        desk.on("POST /v1/api-keys") { json(403, """{"code":"reauth_required"}""") }
        val s = store()
        val first = CoroutineScope(Dispatchers.IO).async { s.create("CI", setOf("tickets:read"), null, false) }
        asked()
        assertEquals(SettingsText.BUSY, s.create("CI", setOf("tickets:read"), null, false))
        accounts.dismissReauth(); first.await()
        Unit
    }

    @Test fun aDeniedStepUpCreatesNothingAndShowsNothing() = runBlocking {
        desk.on("POST /v1/api-keys") { json(403, """{"code":"mfa_required"}""") }
        val s = store()
        // mfa_required asks for a code only of an account that has two-factor on (without it the person is told to turn it on: StepUpTest).
        f.api.users.first().totp = "123456"; f.store.loadMe()
        val job = CoroutineScope(Dispatchers.IO).async { s.create("CI", setOf("tickets:read"), null, false) }
        asked(); accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertNull(presenter.shown.value)
        assertTrue(s.state.value.keys.isEmpty())
    }

    @Test fun aRevokeOfAGoneKeyIsSuccessAndAnUpdateSendsOnlyTheDiff() = runBlocking {
        desk.on("GET /v1/api-keys") { json(body = """{"data":[{"id":"k1","name":"CI","prefix":"od_live_x","scopes":["tickets:read"]},{"id":"../x","name":"bad"}],"next_cursor":null}""") }
        desk.on("PATCH /v1/api-keys/k1") { json(body = """{"id":"k1","name":"CI 2","prefix":"od_live_x","scopes":["tickets:read"]}""") }
        desk.on("DELETE /v1/api-keys/k1") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertEquals(listOf("k1"), s.state.value.keys.map { it.id })
        val k = s.state.value.keys.single()
        assertNull(s.update(k, "CI 2", setOf("tickets:read"), null, keepExpiry = true, recordRequests = false))
        assertEquals(setOf("name"), bodyOf("PATCH /v1/api-keys/k1").keys)
        assertNull(s.update(k.copy(name = "CI 2"), "CI 2", setOf("tickets:read"), null, true, false))
        assertEquals(1, desk.requests("PATCH /v1/api-keys/k1").size)
        assertNull(s.revoke(k))
        assertTrue(s.state.value.keys.isEmpty())
    }

    @Test fun clearingTheExpiryIsAnExplicitNull() = runBlocking {
        desk.on("PATCH /v1/api-keys/k1") { json(body = """{"id":"k1","name":"CI","prefix":"p","scopes":["tickets:read"]}""") }
        val s = store()
        assertNull(s.update(ApiKey("k1", "CI", "p", listOf("tickets:read"), expiresAt = "2027-01-01T00:00:00Z"), "CI", setOf("tickets:read"), null, keepExpiry = false, recordRequests = false))
        assertEquals(JsonNull, bodyOf("PATCH /v1/api-keys/k1")["expires_at"])
    }

    @Test fun aNonAdminIsNeverOfferedAndANeverSendsAndAForbiddenRemovesTheControl() = runBlocking {
        val viewer = store(Gate { Role.Agent })
        assertEquals(RefusalText.Write, viewer.create("CI", setOf("tickets:read"), null, false))
        val g = Gate { Role.Admin }
        desk.on("POST /v1/api-keys") { json(403, """{"code":"forbidden"}""") }
        val s = store(g); s.create("CI", setOf("tickets:read"), null, false)
        assertFalse(g.offers(s.write))
    }

    @Test fun theRequestLogAppendsWithoutDoublingAndReleasesItsFlagOnAFailure() = runBlocking {
        desk.on("GET /v1/api-keys/k1/requests") { r -> if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"id":"r1","method":"GET","path":"/v1/tickets","status":200}],"next_cursor":"c2"}""") else json(body = """{"data":[{"id":"r1","method":"GET","path":"/v1/tickets","status":200},{"id":"r2","method":"POST","path":"/v1/tickets","status":422}],"next_cursor":null}""") }
        val s = store()
        s.loadRequests("k1", false); s.loadRequests("k1", false, more = true)
        assertEquals(listOf("r1", "r2"), s.requests.value.rows.map { it.id })
        assertNull(s.requests.value.next); assertFalse(s.requests.value.loading)
        desk.on("GET /v1/api-keys/k1/requests") { json(500, """{"detail":"down"}""") }
        s.loadRequests("k1", true)
        assertFalse("the flag is released after a failure", s.requests.value.loading)
        assertNotNull(s.requests.value.error)
    }

    // The server stores every answer below 500 under the Idempotency-Key and replays it (Desk models that): the refusal that asked for the sign-in must not come back.
    @Test fun aStepUpThenRetryCreatesTheKey() = runBlocking {
        var n = 0
        desk.on("POST /v1/api-keys") { if (n++ == 0) json(403, """{"code":"reauth_required"}""") else json(201, created) }
        val s = store()
        val job = CoroutineScope(Dispatchers.IO).async { s.create("CI", setOf("tickets:read"), null, false) }
        asked()
        accounts.reauthenticate("pw", null)
        accounts.retryAfterReauth()
        assertNull(job.await())
        val keys = desk.requests("POST /v1/api-keys").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size)
        assertNotEquals("the retry after a sign-in is a new request, not the stored refusal", keys[0], keys[1])
        assertEquals("the server never had to replay", 0, desk.replayed.get())
        assertEquals("od_live_ab12cd34SECRETSECRET", presenter.shown.value!!.items.single().value.reveal())
        presenter.dismiss()
    }

    @Test fun aFailedAttemptRetriedByThePersonReusesItsKeyAndTheServerReplaysTheAnswerItStored() = runBlocking {
        var n = 0
        desk.on("POST /v1/api-keys") { if (n++ == 0) json(503, """{"detail":"down"}""") else json(201, created) }
        val s = store()
        assertNotNull(s.create("CI", setOf("tickets:read"), null, false))
        assertNull(s.create("CI", setOf("tickets:read"), null, false))
        val keys = desk.requests("POST /v1/api-keys").map { it.headers["Idempotency-Key"] }
        assertTrue(keys.size >= 2)
        assertEquals("a genuine failure keeps its key", 1, keys.toSet().size)
        presenter.dismiss()
    }

    @Test fun requestsOfAnotherKeyNeverShow() = runBlocking {
        desk.on("GET /v1/api-keys/k1/requests") { json(body = """{"data":[{"id":"r1","method":"GET","path":"/a","status":200}],"next_cursor":"c2"}""") }
        desk.on("GET /v1/api-keys/k2/requests") { Thread.sleep(300); json(body = """{"data":[{"id":"r2","method":"GET","path":"/b","status":200}],"next_cursor":null}""") }
        val s = store()
        s.loadRequests("k1", false)
        assertEquals("k1", s.requests.value.keyId)
        val second = CoroutineScope(Dispatchers.IO).launch { s.loadRequests("k2", false) }
        desk.await { s.requests.value.keyId == "k2" }
        assertTrue("opening another key clears the rows of the first at once", s.requests.value.rows.isEmpty())
        // A later page of the first key cannot be added to the second key's list.
        s.loadRequests("k1", false, more = true)
        assertTrue(s.requests.value.rows.none { it.id == "r1" })
        second.join()
        assertEquals(listOf("r2"), s.requests.value.rows.map { it.id })
        assertEquals("k2", s.requests.value.keyId)
    }

    @Test fun everyKeyIsReadThroughItsCursor() = runBlocking {
        desk.on("GET /v1/api-keys") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"id":"k1","name":"A","prefix":"p","scopes":["tickets:read"]}],"next_cursor":"c2"}""")
            else json(body = """{"data":[{"id":"k2","name":"B","prefix":"p","scopes":["tickets:read"]}],"next_cursor":null}""")
        }
        val s = store(); s.load()
        assertEquals(listOf("k1", "k2"), s.state.value.keys.map { it.id })
    }

    // M1: the answer of a request that was out while the person signed out or switched is never shown to whoever is open now.
    private fun guarded(open: () -> SecretPresenter.Owner?) = SecretPresenter(scope, FakeClipboard(), open = open)

    @Test fun aKeyAnsweredAfterTheAccountEndedShowsNothing() = runBlocking {
        val latch = java.util.concurrent.CountDownLatch(1)
        desk.on("POST /v1/api-keys") { latch.await(); json(201, created) }
        val p = guarded { if (active != null) SecretPresenter.Owner(owner.id, workspace) else null }
        val s = store(secrets = p)
        val job = CoroutineScope(Dispatchers.IO).async { s.create("CI", setOf("tickets:read"), null, false) }
        desk.await { desk.requests("POST /v1/api-keys").isNotEmpty() }
        active = null // signed out while the request is out
        latch.countDown()
        assertEquals(SettingsText.KEY_LOST, job.await())
        assertNull("nothing is shown", p.shown.value)
    }

    @Test fun aKeyAnsweredAfterAWorkspaceSwitchShowsNothingToTheNewWorkspace() = runBlocking {
        val latch = java.util.concurrent.CountDownLatch(1)
        desk.on("POST /v1/api-keys") { latch.await(); json(201, created) }
        val p = guarded { SecretPresenter.Owner(owner.id, workspace) }
        val s = store(secrets = p)
        val job = CoroutineScope(Dispatchers.IO).async { s.create("CI", setOf("tickets:read"), null, false) }
        desk.await { desk.requests("POST /v1/api-keys").isNotEmpty() }
        workspace = "w2"
        latch.countDown()
        assertEquals(SettingsText.KEY_LOST, job.await())
        assertNull(p.shown.value)
        assertTrue("and the list of the workspace left was not changed", s.state.value.keys.isEmpty())
    }

    @Test fun aKeyAnsweredWhileTheAccountIsStillOpenIsShownWithItsOwner() = runBlocking {
        desk.on("POST /v1/api-keys") { json(201, created) }
        val p = guarded { SecretPresenter.Owner(owner.id, workspace) }
        assertNull(store(secrets = p).create("CI", setOf("tickets:read"), null, false))
        assertEquals(SecretPresenter.Owner(owner.id, "w1"), p.shown.value!!.owner)
        p.dismiss()
    }
}

class WebhooksStoreTest : DeveloperTestBase() {
    private fun store(g: Gate = gate, secrets: SecretPresenter = presenter) = WebhooksStore(desk.client, bound, g, stepUp(), secrets)
    private fun input(url: String = "https://hooks.example.com/in", all: Boolean = true, events: String = "") = WebhookInput(url, "note", all, events, true, emptyList())
    private val created = """{"id":"h1","url":"https://hooks.example.com/in","description":"note","events":["*"],"header_names":[],"enabled":true,"verified":false,"secret":"whsec_SIGNINGSECRET"}"""

    @Test fun theSecretOfACreatedWebhookIsNeverInState() = runBlocking {
        desk.on("POST /v1/webhooks") { json(201, created) }
        val s = store()
        assertNull(s.create(input()))
        assertEquals("whsec_SIGNINGSECRET", presenter.shown.value!!.items.single().value.reveal())
        assertFalse(s.state.value.toString().contains("SIGNINGSECRET"))
        assertFalse("it is shown as waiting for verification", s.state.value.hooks.single().verified)
        presenter.dismiss()
    }

    @Test fun addressesThatAreNotHttpsNeverReachTheNetwork() = runBlocking {
        val s = store()
        for (bad in listOf("http://hooks.example.com", "https://user:pw@hooks.example.com", "ftp://x.example.com", "javascript:alert(1)", "https://")) assertEquals(OutboundUrl.REFUSED, s.create(input(bad)))
        assertTrue(desk.requests("POST /v1/webhooks").isEmpty())
    }

    @Test fun aRefusedUrlShowsTheFixedTextNotTheServers() = runBlocking {
        desk.on("POST /v1/webhooks") { json(422, """{"code":"validation_failed","detail":"url resolves to a private address 10.0.0.5","errors":[{"message":"private","location":"body.url"}]}""") }
        val s = store()
        assertEquals(OutboundUrl.REFUSED, s.create(input()))
    }

    @Test fun eventsAndHeadersAreValidatedAndHeaderValuesGoOnlyInTheBody() = runBlocking {
        desk.on("POST /v1/webhooks") { json(201, created) }
        val s = store()
        assertNotNull(s.create(input(all = false, events = "Not An Event")))
        assertNotNull(s.create(input().copy(headers = (1..11).map { "X-$it" to "v" })))
        assertNotNull(s.create(input().copy(headers = listOf("bad name" to "v"))))
        assertTrue(desk.requests("POST /v1/webhooks").isEmpty())
        assertNull(s.create(input(all = false, events = "ticket.created, ticket.*").copy(headers = listOf("X-Token" to "TOPSECRETVALUE"))))
        val body = bodyOf("POST /v1/webhooks")
        assertEquals(listOf("ticket.created", "ticket.*"), body["events"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("TOPSECRETVALUE", body["headers"]!!.jsonObject["X-Token"]!!.jsonPrimitive.content)
        assertFalse(s.state.value.toString().contains("TOPSECRETVALUE"))
        presenter.dismiss()
    }

    @Test fun aDeniedStepUpLeavesNoWebhook() = runBlocking {
        desk.on("POST /v1/webhooks") { json(403, """{"code":"reauth_required"}""") }
        val s = store()
        val job = CoroutineScope(Dispatchers.IO).async { s.create(input()) }
        asked(); accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertTrue(s.state.value.hooks.isEmpty()); assertNull(presenter.shown.value)
    }

    @Test fun anUpdateSendsOnlyTheDiffAndTestingAnUnverifiedHookIsSaidPlainly() = runBlocking {
        desk.on("GET /v1/webhooks") { json(body = """{"data":[{"id":"h1","url":"https://hooks.example.com/in","description":"note","events":["*"],"enabled":true,"verified":false}],"next_cursor":null}""") }
        desk.on("PATCH /v1/webhooks/h1") { json(body = """{"id":"h1","url":"https://hooks.example.com/in","description":"changed","events":["*"],"enabled":true,"verified":false}""") }
        desk.on("POST /v1/webhooks/h1/test") { json(409, """{"code":"webhook_unverified"}""") }
        val s = store(); s.load(); val h = s.state.value.hooks.single()
        assertNull(s.update(h, input().copy(description = "changed")))
        assertEquals(setOf("description"), bodyOf("PATCH /v1/webhooks/h1").keys)
        assertEquals("Verify the address first: it receives nothing until it has answered.", s.test(h))
    }

    @Test fun verifyWithACodeAndDeleteOf404() = runBlocking {
        desk.on("POST /v1/webhooks/h1/verify") { json(body = """{"id":"h1","url":"https://hooks.example.com/in","events":["*"],"verified":true}""") }
        desk.on("DELETE /v1/webhooks/h1") { json(404, """{"code":"not_found"}""") }
        val s = store()
        val h = Webhook("h1", "https://hooks.example.com/in", verified = false)
        assertNull(s.verify(h, " abc123 "))
        assertEquals("abc123", bodyOf("POST /v1/webhooks/h1/verify")["code"]!!.jsonPrimitive.content)
        assertNull(s.delete(h))
    }

    @Test fun aViewerOrAForbiddenWriteIsNeverSent() = runBlocking {
        assertEquals(RefusalText.Write, store(Gate { Role.Agent }).create(input()))
        val g = Gate { Role.Admin }
        desk.on("POST /v1/webhooks/h1/verify") { json(403, """{"code":"forbidden"}""") }
        val s = store(g); s.verify(Webhook("h1", "https://a.example.com"), null)
        assertFalse(g.offers(s.write))
    }

    @Test fun theDeliveriesAreReadOnlyRowsWithBadIdsDropped() = runBlocking {
        desk.on("GET /v1/webhooks/h1/deliveries") { json(body = """{"data":[{"id":"d1","event_type":"ticket.created","status":"failed","attempts":3,"response_code":500,"created_at":"2026-01-01T00:00:00Z"},{"id":"../x"}],"next_cursor":null}""") }
        val s = store(); s.loadDeliveries("h1")
        assertEquals(listOf("d1"), s.deliveries.value.rows.map { it.id })
    }

    @Test fun aStepUpThenRetryCreatesTheHook() = runBlocking {
        var n = 0
        desk.on("POST /v1/webhooks") { if (n++ == 0) json(403, """{"code":"reauth_required"}""") else json(201, created) }
        val s = store()
        val job = CoroutineScope(Dispatchers.IO).async { s.create(input()) }
        asked()
        accounts.reauthenticate("pw", null)
        accounts.retryAfterReauth()
        assertNull(job.await())
        val keys = desk.requests("POST /v1/webhooks").map { it.headers["Idempotency-Key"] }
        assertNotEquals(keys[0], keys[1])
        assertEquals(0, desk.replayed.get())
        assertEquals(1, s.state.value.hooks.size)
        presenter.dismiss()
    }

    @Test fun editingTheNoteOrSwitchNeverSendsTheUrl() = runBlocking {
        // The stored address is not the canonical form OkHttp builds (no trailing slash on the host): the same text is not a change.
        val stored = "https://Hooks.Example.com"
        desk.on("PATCH /v1/webhooks/h1") { json(body = """{"id":"h1","url":"$stored","description":"x","events":["*"],"enabled":false,"verified":true}""") }
        val s = store()
        val h = Webhook("h1", stored, "note", listOf("*"), emptyList(), true, true)
        assertNull(s.update(h, input(stored).copy(description = "x")))
        assertEquals(setOf("description"), bodyOf("PATCH /v1/webhooks/h1").keys)
        assertNull(s.update(h, input(stored).copy(enabled = false)))
        assertEquals(setOf("enabled"), bodyOf("PATCH /v1/webhooks/h1").keys)
        assertNull(s.update(h, input("https://hooks.example.com/other")))
        assertTrue("a really changed address is sent", bodyOf("PATCH /v1/webhooks/h1").containsKey("url"))
    }

    @Test fun oneNewHeaderNeverDropsTheOthers() = runBlocking {
        desk.on("PATCH /v1/webhooks/h1") { json(body = """{"id":"h1","url":"https://hooks.example.com/in","events":["*"],"header_names":["X-A","X-B","X-C"],"enabled":true,"verified":true}""") }
        val s = store()
        val h = Webhook("h1", "https://hooks.example.com/in", "note", listOf("*"), listOf("X-A", "X-B"), true, true)
        // The server replaces the whole set, so naming only X-C would delete X-A and X-B.
        assertEquals(WebhooksStore.HEADERS_AS_A_SET, s.update(h, input().copy(headers = listOf("X-C" to "v"))))
        assertTrue(desk.requests("PATCH /v1/webhooks/h1").isEmpty())
        assertNull(s.update(h, input().copy(headers = listOf("x-a" to "1", "X-B" to "2", "X-C" to "3"))))
        assertEquals(setOf("x-a", "x-b", "x-c"), bodyOf("PATCH /v1/webhooks/h1")["headers"]!!.jsonObject.keys.map { it.lowercase() }.toSet())
        assertNull("no header typed: the set is left alone", s.update(h, input().copy(description = "changed")))
        assertFalse(bodyOf("PATCH /v1/webhooks/h1").containsKey("headers"))
    }

    @Test fun deliveriesOfAnotherHookNeverShow() = runBlocking {
        desk.on("GET /v1/webhooks/h1/deliveries") { json(body = """{"data":[{"id":"d1","event_type":"ticket.created","status":"failed","attempts":1,"created_at":"2026-01-01T00:00:00Z"}],"next_cursor":null}""") }
        desk.on("GET /v1/webhooks/h2/deliveries") { Thread.sleep(300); json(body = """{"data":[{"id":"d2","event_type":"x","status":"ok","attempts":1,"created_at":"2026-01-01T00:00:00Z"}],"next_cursor":null}""") }
        val s = store()
        s.loadDeliveries("h1")
        assertEquals("h1", s.deliveries.value.hookId)
        val second = CoroutineScope(Dispatchers.IO).launch { s.loadDeliveries("h2") }
        desk.await { s.deliveries.value.hookId == "h2" }
        assertTrue("another hook starts from nothing", s.deliveries.value.rows.isEmpty())
        // A slower answer of the first hook, if there were one, is dropped by its generation.
        second.join()
        assertEquals(listOf("d2"), s.deliveries.value.rows.map { it.id })
    }

    @Test fun everyHookIsReadThroughItsCursor() = runBlocking {
        desk.on("GET /v1/webhooks") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"id":"h1","url":"https://a.example.com","events":["*"]}],"next_cursor":"c2"}""")
            else json(body = """{"data":[{"id":"h2","url":"https://b.example.com","events":["*"]}],"next_cursor":null}""")
        }
        val s = store(); s.load()
        assertEquals(listOf("h1", "h2"), s.state.value.hooks.map { it.id })
    }

    private fun guarded(open: () -> SecretPresenter.Owner?) = SecretPresenter(scope, FakeClipboard(), open = open)

    @Test fun aWebhookAnsweredAfterTheAccountEndedShowsNoSecret() = runBlocking {
        val latch = java.util.concurrent.CountDownLatch(1)
        desk.on("POST /v1/webhooks") { latch.await(); json(201, created) }
        val p = guarded { if (active != null) SecretPresenter.Owner(owner.id, workspace) else null }
        val s = store(secrets = p)
        val job = CoroutineScope(Dispatchers.IO).async { s.create(input()) }
        desk.await { desk.requests("POST /v1/webhooks").isNotEmpty() }
        active = null
        latch.countDown()
        assertEquals(SettingsText.HOOK_LOST, job.await())
        assertNull(p.shown.value)
    }

    @Test fun aWebhookAnsweredAfterAWorkspaceSwitchShowsNoSecret() = runBlocking {
        val latch = java.util.concurrent.CountDownLatch(1)
        desk.on("POST /v1/webhooks") { latch.await(); json(201, created) }
        val p = guarded { SecretPresenter.Owner(owner.id, workspace) }
        val s = store(secrets = p)
        val job = CoroutineScope(Dispatchers.IO).async { s.create(input()) }
        desk.await { desk.requests("POST /v1/webhooks").isNotEmpty() }
        workspace = "w2"
        latch.countDown()
        assertEquals(SettingsText.HOOK_LOST, job.await())
        assertNull(p.shown.value)
    }

    @Test fun aStepUpRetryThatEndsInASecretAfterASwitchShowsNothing() = runBlocking {
        // The sign-in retry is the longest wait of all: the account is switched while the prompt is up and the retry answers afterwards.
        var n = 0
        desk.on("POST /v1/webhooks") { if (n++ == 0) json(403, """{"code":"reauth_required"}""") else json(201, created) }
        val p = guarded { SecretPresenter.Owner(owner.id, workspace) }
        val s = store(secrets = p)
        val job = CoroutineScope(Dispatchers.IO).async { s.create(input()) }
        asked()
        accounts.reauthenticate("pw", null)
        workspace = "w2" // switched after the sign-in, before the retry runs: the retry asks the binding first
        accounts.retryAfterReauth()
        assertEquals(SettingsText.ENDED, job.await())
        assertNull(p.shown.value)
    }
}

class AuditAndClientsStoreTest : DeveloperTestBase() {
    @Test fun theLogAppendsWithoutDoublingAndTheFlagIsReleasedWhateverHappens() = runBlocking {
        desk.on("GET /v1/audit-logs") { r -> if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"id":"a1","action":"login","entity_type":"user","data":{"method":"password","nested":{"x":1}},"created_at":"2026-01-01T00:00:00Z"}],"next_cursor":"c2"}""") else json(500, """{"detail":"down"}""") }
        val s = AuditStore(desk.client, bound, gate)
        s.load(); assertEquals(listOf("a1"), s.state.value.rows.map { it.id }); assertNotNull(s.state.value.next)
        s.load(more = true)
        assertFalse("the more-flag is released after a failure", s.state.value.loading)
        assertEquals("the rows already shown stay", listOf("a1"), s.state.value.rows.map { it.id })
    }

    @Test fun aSecondPageAddsRowsAndFiltersAreChecked() = runBlocking {
        desk.on("GET /v1/audit-logs") { r -> if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"id":"a1","action":"x"}],"next_cursor":"c2"}""") else json(body = """{"data":[{"id":"a1","action":"x"},{"id":"a2","action":"y"}],"next_cursor":null}""") }
        val s = AuditStore(desk.client, bound, gate)
        s.load(action = "login", entityType = "api_key; drop")
        val q = desk.requests("GET /v1/audit-logs").last().url
        assertEquals("login", q.queryParameter("action")); assertNull("a hostile filter is not sent", q.queryParameter("entity_type"))
        s.load(more = true)
        assertEquals(listOf("a1", "a2"), s.state.value.rows.map { it.id })
    }

    @Test fun hostileLogTextIsPlainBoundedLines() {
        val data = Json.parseToJsonElement("""{"note":"<script>alert(1)</script>‮","deep":{"a":{"b":{"c":"hidden"}}},"list":[1,2,3],"n":null}""")
        val lines = FlattenJson.lines(data)
        assertTrue(lines.any { it == "note: <script>alert(1)</script>" })
        assertTrue(lines.any { it.startsWith("deep.a.b") })
        assertTrue(lines.none { it.contains('‮') })
        assertTrue(FlattenJson.lines(Json.parseToJsonElement("{" + (1..100).joinToString(",") { "\"k$it\":\"v\"" } + "}")).size <= 12)
    }

    @Test fun aiClientsListAndDisconnectWithA404AsSuccess() = runBlocking {
        desk.on("GET /v1/ai-clients/server") { json(body = """{"url":"https://api.opendesk.sh/mcp"}""") }
        desk.on("GET /v1/ai-clients/connections") { json(body = """{"data":[{"id":"c1","client_name":"Claude"},{"id":"../x"}]}""") }
        desk.on("DELETE /v1/ai-clients/connections/c1") { json(404, """{"code":"not_found"}""") }
        val s = AiClientsStore(desk.client, bound); s.load()
        assertEquals("https://api.opendesk.sh/mcp", s.state.value.serverUrl)
        assertEquals(listOf("c1"), s.state.value.connections.map { it.id })
        assertNull(s.disconnect("c1"))
        assertTrue(s.state.value.connections.isEmpty())
    }

    @Test fun aCancelledMoreLoadReleasesItsFlag() = runBlocking {
        desk.on("GET /v1/audit-logs") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"id":"a1","action":"x"}],"next_cursor":"c2"}""")
            else { Thread.sleep(3000); json(body = """{"data":[],"next_cursor":null}""") }
        }
        val s = AuditStore(desk.client, bound, gate)
        s.load()
        val job = CoroutineScope(Dispatchers.IO).launch { s.load(more = true) }
        desk.await { s.state.value.loading }
        job.cancelAndJoin()
        assertFalse("leaving the screen mid-load must not leave the list stuck on loading", s.state.value.loading)
        assertEquals("what was shown stays", listOf("a1"), s.state.value.rows.map { it.id })
    }
}
