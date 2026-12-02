package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.route
import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.channels.BrandsAndWidgetsStore
import de.swovo.opendesk.core.stores.settings.channels.PhoneStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lesson 47: the server stores every answer below 500 (not 429, not 499) under the Idempotency-Key and replays it for the same key, route and body for 24 hours
 * (`internal/idempotency/idempotency.go` `keep` 298, `answer` 230). A retry of a request the server REFUSED (a 409 that was true then, a provider that was down, a plan that was full) with the key of
 * the refused one gets the stale refusal back and the handler never runs. `Desk` models the rule (replay, `422 idempotency_key_reused`, `409 idempotency_in_progress`); these tests run the real stores on it.
 */
class KeyedRefusalTest : ChannelRig() {
    private val ph = PhoneServer(server)
    private val bw = BrandsWidgetsServer(server)
    private val clip = FakeClipboard()
    private val presenter = SecretPresenter(scope, clip, open = { SecretPresenter.Owner(owner.id, workspace) })
    private fun phone() = PhoneStore(desk.client, bound, gate(), stepUp, presenter, scope).also { runBlocking { it.load() } }
    private fun brands() = BrandsAndWidgetsStore(desk.client, bound, gate(), stepUp, presenter, scope).also { runBlocking { it.load() } }
    private fun typed() = mutableMapOf("api_id" to "id-9", "api_token" to "tok-secret-9")
    private fun keys(route: String) = desk.requests(route).map { it.headers["Idempotency-Key"] }

    @Test fun aPhoneConnectThatGotAConflictRunsAgainAfterTheOtherConnectionIsGone() = runBlocking {
        ph.seed("pc1")
        val s = phone()
        val line = s.connect("callco", "", typed())!!
        assertTrue(line.contains("already connected"))
        assertNull(s.list.delete("pc1"))
        assertNull("the same typing, now that nothing is in the way", s.connect("callco", "", typed()))
        assertEquals(1, s.list.state.value.items.size)
        val k = keys("POST /v1/phone/connections")
        assertEquals(2, k.size); assertNotEquals("a refusal the server stored is never asked for again under its key", k[0], k[1])
        assertEquals(0, desk.replayed.get())
    }

    @Test fun aRefusedCredentialRunsAgainOnceTheProviderAcceptsIt() = runBlocking {
        val s = phone()
        ph.refusedValue = "tok-secret-9"
        assertTrue(s.connect("callco", "", typed())!!.contains("refused"))
        ph.refusedValue = "never" // the provider recovered, or the admin fixed the account at the provider
        assertNull(s.connect("callco", "", typed()))
        assertEquals(1, s.list.state.value.items.size)
        assertEquals(0, desk.replayed.get())
    }

    @Test fun aWidgetCreateThatWasRefusedRunsAgain() = runBlocking {
        val s = brands()
        bw.failNext = 422 to "limit_reached"
        assertNotNull(s.createWidget("Site", "b1", null))
        assertNull(s.createWidget("Site", "b1", null))
        assertEquals(1, s.widgets.state.value.items.size)
        val k = keys("POST /v1/widgets")
        assertNotEquals(k[0], k[1]); assertEquals(0, desk.replayed.get())
    }

    @Test fun aSpecCreateThatGotAConflictIsANewRequestOnceTheSlugIsFree() = runBlocking {
        bw.seedBrand("b2", "Other", slug = "taken")
        val s = brands()
        s.brands.open(null)
        val typedForm = mapOf("name" to FieldValue.Text("Beta"), "slug" to FieldValue.Text("taken"))
        assertNotNull(s.brands.save(typedForm))
        bw.brands.remove("b2")
        assertNull(s.brands.save(typedForm))
        val k = keys("POST /v1/brands")
        assertEquals(2, k.size); assertNotEquals(k[0], k[1]); assertEquals(0, desk.replayed.get())
    }

    @Test fun aTransportFailureOrAServerErrorKeepsTheKeySoTheRetryReplays() = runBlocking {
        val s = phone()
        ph.failNext = 500 to "internal"
        assertNotNull(s.connect("callco", "", typed()))
        assertNull(s.connect("callco", "", typed()))
        val k = keys("POST /v1/phone/connections")
        assertEquals("a 5xx is not stored, so the same key is right", k[0], k[1])
    }

    @Test fun aSuccessIsReplayedForTheSameKeyAndBody() = runBlocking {
        desk.on("POST /v1/things") { json(201, """{"id":"a1"}""") }
        val first: JsonObject = desk.client.post("v1/things", buildJsonObject { put("n", 1) }, idempotencyKey = "k-ok")
        val again: JsonObject = desk.client.post("v1/things", buildJsonObject { put("n", 1) }, idempotencyKey = "k-ok")
        assertEquals(first, again)
        assertEquals("a stored success is the answer to a retry of the same request", 1, desk.requests("POST /v1/things").size - desk.replayed.get())
        assertEquals(listOf<String?>("k-ok", "k-ok"), keys("POST /v1/things"))
    }

    @Test fun theServerModelRefusesAReusedKeyWithAnotherBodyAndAnswersInProgress() {
        val held = desk.hold("POST /v1/things") { json(201, """{"id":"a1"}""") }
        val first = Thread { runCatching { runBlocking { desk.client.post<JsonObject>("v1/things", buildJsonObject { put("n", 1) }, idempotencyKey = "k-live") } } }
        first.start(); held.awaitArrived()
        val clash = runCatching { runBlocking { desk.client.post<JsonObject>("v1/things", buildJsonObject { put("n", 1) }, idempotencyKey = "k-live") } }.exceptionOrNull() as de.swovo.opendesk.core.net.ApiError.Problem
        assertEquals("idempotency_in_progress", clash.code); assertEquals(409, clash.status)
        held.release(); first.join()
        val reused = runCatching { runBlocking { desk.client.post<JsonObject>("v1/things", buildJsonObject { put("n", 2) }, idempotencyKey = "k-live") } }.exceptionOrNull() as de.swovo.opendesk.core.net.ApiError.Problem
        assertEquals("idempotency_key_reused", reused.code); assertEquals(422, reused.status)
    }
}

/** The rule of `ApiClient`: which answers make a key unusable. A key the server refused is replaced; one that was not answered, or answered with something the server does not store, is kept. */
class ApiClientKeyRuleTest {
    private val desk = de.swovo.opendesk.core.stores.Desk()
    @org.junit.After fun close() = desk.close()
    private fun send(key: String, n: Int = 1) = runCatching { runBlocking { desk.client.post<JsonObject>("v1/things", buildJsonObject { put("n", n) }, idempotencyKey = key) } }
    private fun keys() = desk.requests("POST /v1/things").map { it.headers["Idempotency-Key"] }

    private fun refusal(status: Int, code: String) = desk.on("POST /v1/things") { json(status, """{"code":"$code"}""") }

    @Test fun everyStoredRefusalMakesItsKeyUnusable() {
        for (status in listOf(400, 403, 404, 409, 410, 413, 415, 422, 451, 498)) {
            val key = "k-$status"
            refusal(status, "refused")
            send(key)
            refusal(status, "refused") // the same request again, as a retry would send it
            send(key)
            val sent = keys().takeLast(2)
            assertNotEquals("a $status the server stored is never asked for again under its key", sent[0], sent[1])
        }
    }

    @Test fun aServerErrorATooManyRequestsAndWhatTheServerDoesNotStoreKeepTheKey() {
        for ((status, code) in listOf(500 to "internal", 502 to "bad_gateway", 503 to "unavailable", 429 to "rate_limited", 409 to "idempotency_in_progress", 422 to "idempotency_key_reused", 499 to "closed")) {
            val key = "keep-$status-$code"
            refusal(status, code)
            send(key); send(key)
            val sent = keys().takeLast(2)
            assertEquals("$status $code keeps its key", sent[0], sent[1])
        }
    }

    @Test fun aStoredSuccessKeepsItsKeySoARetryReplaysIt() {
        desk.on("POST /v1/things") { json(201, """{"id":"a"}""") }
        assertTrue(send("k-ok").isSuccess); assertTrue(send("k-ok").isSuccess)
        assertEquals(listOf<String?>("k-ok", "k-ok"), keys()); assertEquals(1, desk.replayed.get())
    }

    @Test fun aKeyAnswerIsRememberedPerKeyNotPerClient() {
        refusal(409, "conflict"); send("a1")
        desk.on("POST /v1/things") { json(201, """{"id":"a"}""") }
        send("a2")
        assertEquals("another key is untouched", "a2", keys().last())
    }

    // ---- repair round 2: the substitute is stable until the next stored refusal ----
    @Test fun theSubstituteIsStableUntilTheNextStoredRefusalThenANewOne() {
        refusal(409, "conflict"); send("same")                     // the server stores the refusal under "same": the next send goes out under a substitute S1
        desk.on("POST /v1/things") { json(500, """{"code":"internal"}""") }
        send("same"); send("same")                                 // a server error is not stored: the retry keeps S1
        refusal(409, "conflict"); send("same")                     // S1 is refused (stored) in turn
        send("same")                                               // so the next one is S2
        val sent = keys()
        assertEquals(5, sent.size)
        assertEquals("same", sent[0])
        assertNotEquals("same", sent[1]); assertEquals(sent[1], sent[2]); assertEquals("a server error keeps it", sent[1], sent[3])
        assertNotEquals("a second stored refusal rotates the substitute", sent[1], sent[4])
        assertEquals(3, sent.toSet().size)
    }

    @Test fun aLostAnswerAfterARefusalIsRetriedUnderTheSameSubstituteAndRunsOnce() {
        refusal(409, "conflict"); send("lost")                      // refused and stored; the person fixes what was wrong
        var runs = 0
        desk.on("POST /v1/things") { runs++; json(201, """{"id":"a"}""") }
        desk.loseAnswers.set(8)                                     // the server commits it and the answer never arrives (OkHttp's own silent resends are lost too)
        val lost = send("lost")
        assertTrue("the lost answer reaches the caller as a failure: $lost / ${keys()} / replayed=${desk.replayed.get()} runs=$runs", lost.isFailure)
        desk.loseAnswers.set(0)                                     // the network is back
        val retry = send("lost")
        assertTrue("the retry: $retry / ${keys()}", retry.isSuccess)
        val sent = keys()
        assertNotEquals("lost", sent[1]); assertEquals("the retry is the same request: the same substitute", sent[1], sent.last())
        assertEquals("every request after the refusal carries the one substitute", 1, sent.drop(1).toSet().size)
        assertTrue("the server replayed what it had committed", desk.replayed.get() >= 1)
        assertEquals("and ran it once", 1, runs)
    }

    @Test fun aStoredSuccessUnderASubstituteKeepsItForLaterUseOfTheOriginalKey() {
        refusal(409, "conflict"); send("again")
        desk.on("POST /v1/things") { json(201, """{"id":"a"}""") }
        assertTrue(send("again").isSuccess); assertTrue(send("again").isSuccess)
        val sent = keys()
        assertEquals(sent[1], sent[2]); assertNotEquals("again", sent[1])
        assertEquals("a stored success replays", 1, desk.replayed.get())
    }

    @Test fun theMemoryOfRefusedKeysKeepsTheOnesThatAreInUse() {
        val bound = 16
        assertEquals("the real bound", 2048, de.swovo.opendesk.core.net.MAX_REFUSED_KEYS)
        desk.client.rememberedKeys = bound                          // the same rule with a memory of 16, so the test is quick
        refusal(409, "conflict")
        send("old")                                                 // request 0: "old" is the first refused key
        repeat(bound - 1) { send("fill-$it") }                      // requests 1 until bound: the memory is full, nothing is evicted yet
        desk.on("POST /v1/things") { json(201, """{"id":"a"}""") }
        send("old")                                                 // request bound: used again, so now the most recently used, not the oldest
        refusal(409, "conflict")
        send("one-more")                                            // request bound + 1: one more refused key pushes the least recently used one out
        desk.on("POST /v1/things") { json(201, """{"id":"a"}""") }
        send("old")                                                 // request bound + 2
        val sent = keys()
        assertEquals(bound + 3, sent.size)
        assertNotEquals("old", sent[bound])
        assertEquals("the key that was in use was not the one dropped: the same substitute goes out again", sent[bound], sent[bound + 2])
        desk.on("POST /v1/things") { json(201, """{"id":"a"}""") }
        send("fill-0")                                              // the oldest unused key was forgotten: it goes out as itself (a memory with no bound would still hold its substitute)
        assertEquals("fill-0", keys().last())
    }

    @Test fun anExpiredTokenIsRefreshedAndTheRequestGoesAgainUnderTheSameKey() {
        var first = true
        desk.fallback { r ->
            when (r.route) {
                "POST /v1/auth/refresh" -> json(body = de.swovo.opendesk.core.net.tokens("access-new", "refresh-new"))
                "POST /v1/things" -> if (first) { first = false; json(401, """{"code":"unauthenticated"}""") } else json(201, """{"id":"a"}""")
                else -> null
            }
        }
        assertTrue(send("k-401").isSuccess)
        val sent = keys()
        assertEquals("a 401 is not stored by the server: the retry after the refresh is the same request", listOf<String?>("k-401", "k-401"), sent)
    }

    @Test fun anUnauthenticatedAnswerIsNotStoredSoItsKeyIsKeptForTheNextSend() {
        refusal(401, "unauthenticated")
        // No refresh is tried for a request that is not authorised: the 401 reaches the caller, who sends it again (after signing in) under the same key.
        repeat(2) { runCatching { runBlocking { desk.client.post<JsonObject>("v1/things", buildJsonObject { put("n", 1) }, authorized = false, idempotencyKey = "k-401b") } } }
        assertEquals(listOf<String?>("k-401b", "k-401b"), keys())
    }

    @Test fun aRouteTheServerNeverKeepsAnswersForDoesNotSpendItsKey() {
        desk.on("POST /v1/auth/thing") { json(409, """{"code":"conflict"}""") }
        repeat(2) { runCatching { runBlocking { desk.client.post<JsonObject>("v1/auth/thing", buildJsonObject { put("n", 1) }, idempotencyKey = "k-auth") } } }
        assertEquals("`skipPrefixes` of idempotency.go: nothing is stored there, so nothing is refused under a key", listOf<String?>("k-auth", "k-auth"), desk.requests("POST /v1/auth/thing").map { it.headers["Idempotency-Key"] })
    }
}
