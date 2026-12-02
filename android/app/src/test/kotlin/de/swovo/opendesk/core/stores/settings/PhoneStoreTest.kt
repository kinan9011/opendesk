package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.channels.PhoneStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4: phone connections on the model server (`PhoneServer`, from `internal/phone/api.go`). */
class PhoneStoreTest : ChannelRig() {
    private val ph = PhoneServer(server)
    private val clip = FakeClipboard()
    private val presenter = SecretPresenter(scope, clip, open = { SecretPresenter.Owner(owner.id, workspace) })
    private val io = CoroutineScope(Dispatchers.IO)
    private fun store(p: SecretPresenter = presenter) = PhoneStore(desk.client, bound, gate(), stepUp, p, scope).also { runBlocking { it.load() } }
    private fun ids(s: PhoneStore) = s.list.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun typed(vararg kv: Pair<String, String>) = mutableMapOf(*kv)
    private val callco get() = typed("api_id" to "id-9", "api_token" to "tok-secret-9")

    @Test fun fieldsComeFromTheProviderDescriptor() = runBlocking {
        val s = store()
        val call = s.providers.value.items.first { it.key == "callco" }
        assertEquals(listOf("api_id" to false, "api_token" to true), call.fields.map { it.name to it.secret })
        assertFalse(call.manualWebhook); assertTrue(s.providers.value.items.first { it.key == "handco" }.manualWebhook)
    }

    @Test fun connectSendsProviderNameAndEveryCredentialOnly() = runBlocking {
        val s = store()
        assertNull(s.connect("callco", " Main  line ", callco))
        val sent = Json.parseToJsonElement(desk.requests("POST /v1/phone/connections").last().bodyText).jsonObject
        assertEquals(setOf("provider", "name", "credentials"), sent.keys)
        assertEquals(setOf("api_id", "api_token"), sent["credentials"]!!.jsonObject.keys)
        assertEquals("what the server makes of the keys left out", listOf("7", "false", "true"), ph.connections.values.last().let { listOf(it["reuse_days"]!!.jsonPrimitive.content, it["assign_answered"]!!.jsonPrimitive.content, it["insight_cards"]!!.jsonPrimitive.content) })
        assertEquals(1, ids(s).size)
    }

    @Test fun aNameIsOptionalAndLeftOutWhenBlank() = runBlocking {
        val s = store()
        assertNull(s.connect("callco", "  ", callco))
        assertEquals(setOf("provider", "credentials"), Json.parseToJsonElement(desk.requests("POST /v1/phone/connections").last().bodyText).jsonObject.keys)
        assertNotNull(s.connect("handco", "a<b", typed("api_key" to "k")))
    }

    @Test fun aBlankOrTooLongCredentialSendsNothing() = runBlocking {
        val s = store()
        assertNotNull(s.connect("callco", "", typed("api_id" to "x", "api_token" to "  ")))
        assertNotNull(s.connect("callco", "", typed("api_id" to "x")))
        assertNotNull(s.connect("callco", "", typed("api_id" to "x", "api_token" to "x".repeat(501))))
        assertNotNull("251 two-byte characters are 502 bytes", s.connect("callco", "", typed("api_id" to "x", "api_token" to "é".repeat(251))))
        assertNotNull("an unknown provider", s.connect("nope", "", callco))
        assertTrue(desk.requests("POST /v1/phone/connections").isEmpty())
    }

    @Test fun credentialsAreWriteOnlyNeverEchoed() = runBlocking {
        val s = store()
        assertNull(s.connect("callco", "", callco))
        val held = s.list.state.value.toString() + s.list.state.value.items.joinToString() + s.providers.value.toString() + s.toString()
        assertFalse(held.contains("tok-secret-9") || held.contains("id-9"))
        assertEquals("tok-secret-9", ph.stored.values.last()["api_token"])
        assertFalse(s.list.state.value.items.any { it.containsKey("credentials") || it.containsKey("api_token") })
    }

    @Test fun aTypedCredentialIsBlankedBeforeTheCallLeavesWhateverCameBack() = runBlocking {
        val s = store()
        val values = typed("api_id" to "id-9", "api_token" to ph.refusedValue)
        assertNotNull(s.connect("callco", "", values))
        assertTrue("a refusal is a new typing", values.values.all { it.isEmpty() })
        val ok = callco
        assertNull(s.connect("callco", "", ok)); assertTrue(ok.values.all { it.isEmpty() })
    }

    @Test fun aRefusedCredentialShowsTheProvidersFixedReasonOnly() = runBlocking {
        val s = store()
        val line = s.connect("callco", "", typed("api_id" to "id-9", "api_token" to ph.refusedValue))!!
        assertTrue(line.contains("refused"))
        assertFalse(line.contains(ph.refusedValue))
        assertTrue(ids(s).isEmpty())
    }

    @Test fun connectIsOneAttemptPerTapAndAKeyIsReusedOnlyForTheSameBody() = runBlocking {
        val s = store()
        ph.failNext = 500 to "internal"
        assertNotNull(s.connect("callco", "", callco))
        assertNull(s.connect("callco", "", callco))
        val keys = desk.requests("POST /v1/phone/connections").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size); assertNotNull(keys[0]); assertEquals("the retry of the same typing", keys[0], keys[1])
        assertFalse("the key holds no credential", keys[0]!!.contains("tok"))
        ph.connections.clear()
        s.load()
        assertNull(s.connect("callco", "", typed("api_id" to "other", "api_token" to "other-token")))
        assertNotEquals("a changed typing is a new request", keys[1], desk.requests("POST /v1/phone/connections").last().headers["Idempotency-Key"])
    }

    @Test fun aSecondConnectionToTheSameProviderShowsTheConflictLine() = runBlocking {
        ph.seed("pc1")
        val s = store()
        val line = s.connect("callco", "", callco)!!
        assertTrue(line.contains("already connected"))
        assertEquals(listOf("pc1"), ids(s))
    }

    @Test fun editSendsOnlyChangedKeys() = runBlocking {
        ph.seed("pc1")
        val s = store()
        assertNull(s.list.change("pc1", mapOf("name" to FieldValue.Text("Support line"), "reuse_days" to FieldValue.Whole(7), "assign_answered" to FieldValue.Flag(true))))
        assertEquals(buildJsonObject { put("name", "Support line"); put("assign_answered", true) }, ph.bodyOf("PATCH pc1"))
        for (bad in listOf(-1, 91)) assertNotNull(s.list.change("pc1", mapOf("reuse_days" to FieldValue.Whole(bad))))
        assertNotNull(s.list.change("pc1", mapOf("name" to FieldValue.Text("a<b"))))
        assertEquals(1, ph.writes.count { it.startsWith("PATCH") })
    }

    @Test fun replaceCredentialsNeedsEveryFieldAgainAndGoesThroughStepUp() = runBlocking {
        ph.seed("pc1")
        val s = store()
        assertNotNull(s.replaceCredentials("pc1", typed("api_token" to "new")))
        ph.failNext = null
        server.failNext = null
        desk.on("PATCH /v1/phone/connections/pc1") { de.swovo.opendesk.core.net.json(403, """{"code":"reauth_required"}""") }
        val job = io.async { s.replaceCredentials("pc1", typed("api_id" to "id2", "api_token" to "tok2")) }
        asked(); accounts.dismissReauth()
        assertNotNull(job.await())
        assertEquals("the old credentials stay", "tok1", ph.stored["pc1"]!!["api_token"])
    }

    @Test fun replaceCredentialsWorksAndNothingIsEchoed() = runBlocking {
        ph.seed("pc1")
        val s = store()
        val v = typed("api_id" to "id2", "api_token" to "tok-new")
        assertNull(s.replaceCredentials("pc1", v))
        assertEquals("tok-new", ph.stored["pc1"]!!["api_token"])
        assertTrue(v.values.all { it.isEmpty() })
        assertFalse((s.list.state.value.toString() + s.list.state.value.items.joinToString()).contains("tok-new"))
        assertEquals(buildJsonObject { put("credentials", "replaced") }, ph.bodyOf("PATCH pc1"))
    }

    @Test fun testUpdatesOnlyThatRow() = runBlocking {
        ph.seed("pc1"); ph.seed("pc2", "handco", "Other", mapOf("api_key" to "k"))
        val s = store()
        ph.healthAfterTest = "error"
        assertNull(s.test("pc2"))
        val rows = s.list.state.value.items.associate { it["id"]!!.jsonPrimitive.content to it["health_status"]!!.jsonPrimitive.content }
        assertEquals(mapOf("pc1" to "healthy", "pc2" to "error"), rows)
    }

    @Test fun aGoneConnectionLeavesTheList() = runBlocking {
        ph.seed("pc1")
        val s = store()
        ph.connections.remove("pc1")
        assertEquals(SettingsText.GONE, s.test("pc1"))
        assertTrue(ids(s).isEmpty())
    }

    @Test fun theWebhookAddressIsNeverInTheListOrState() = runBlocking {
        ph.seed("pc1"); ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val s = store()
        assertTrue(s.list.state.value.items.none { it.containsKey("webhook_url") })
        assertFalse(s.list.state.value.toString().contains("api.test") || s.list.state.value.items.joinToString().contains("whsec"))
        assertNull(s.test("pc2"))
        assertTrue(s.list.state.value.items.none { it.containsKey("webhook_url") })
    }

    @Test fun theWebhookAddressGoesToTheOverlayOnlyForEveryProvider() = runBlocking {
        ph.seed("pc1"); ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val s = store()
        for (id in listOf("pc1", "pc2")) {
            assertNull(s.showWebhookUrl(id))
            val shown = presenter.shown.value!!
            assertEquals(SecretPresenter.Kind.PhoneWebhookUrl, shown.kind)
            assertEquals(ph.urlOf(id), shown.items.single().value.reveal())
            presenter.dismiss()
        }
        assertTrue("a manual provider's address ends with its secret", ph.urlOf("pc2").contains("whsec_"))
        assertTrue(s.list.state.value.items.none { it.containsKey("webhook_url") })
    }

    @Test fun aWebhookAddressArrivingAfterASwitchIsDropped() = runBlocking {
        ph.seed("pc1")
        val s = store()
        desk.on("GET /v1/phone/connections") { workspace = "w2"; de.swovo.opendesk.core.net.json(200, Json.encodeToString(JsonObject.serializer(), buildJsonObject { put("data", kotlinx.serialization.json.JsonArray(listOf(JsonObject(ph.connections["pc1"]!! + ("webhook_url" to kotlinx.serialization.json.JsonPrimitive(ph.urlOf("pc1"))))))) })) }
        assertNotNull(s.showWebhookUrl("pc1"))
        assertNull(presenter.shown.value)
    }

    @Test fun rotateWebhookIsOnlyOfferedForManualProvidersAndShowsTheNewAddress() = runBlocking {
        ph.seed("pc1"); ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val s = store()
        assertNotNull(s.rotateWebhook("pc1"))
        assertTrue("an automatic provider's address is not replaced by hand: no request left the app", desk.requests("POST /v1/phone/connections/pc1/rotate-webhook").isEmpty())
        val before = ph.urlOf("pc2")
        assertNull(s.rotateWebhook("pc2"))
        assertNotEquals(before, presenter.shown.value!!.items.single().value.reveal())
        assertEquals(ph.urlOf("pc2"), presenter.shown.value!!.items.single().value.reveal())
        presenter.dismiss()
    }

    @Test fun aRotateWhileAnotherSecretIsUpIsRefusedBeforeAnythingIsSent() = runBlocking {
        ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val s = store()
        presenter.offer("Other", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("S", de.swovo.opendesk.core.support.Secret("x"))), owner = SecretPresenter.Owner(owner.id, workspace))
        assertNotNull(s.rotateWebhook("pc2"))
        assertNotNull(s.showWebhookUrl("pc2"))
        assertTrue("nothing was replaced: the old address still works", ph.writes.none { it.contains("rotate-webhook") })
        presenter.dismiss()
    }

    @Test fun connectingAManualProviderShowsTheAddressOnTheOverlay() = runBlocking {
        val s = store()
        assertNull(s.connect("handco", "", typed("api_key" to "k1")))
        assertEquals(SecretPresenter.Kind.PhoneWebhookUrl, presenter.shown.value!!.kind)
        assertTrue(s.list.state.value.items.none { it.containsKey("webhook_url") })
        presenter.dismiss()
    }

    @Test fun aFailedDisconnectLeavesTheRow() = runBlocking {
        ph.seed("pc1")
        val s = store()
        ph.failNext = 500 to "internal"
        assertNotNull(s.list.delete("pc1"))
        assertEquals(listOf("pc1"), ids(s))
        assertNull(s.list.delete("pc1")); assertTrue(ids(s).isEmpty())
    }

    @Test fun aViewerReadsButCannotConnectAndSeesNoWebhookAddress() = runBlocking {
        ph.seed("pc1")
        server.role = "viewer"; role = Role.Viewer
        val s = store()
        assertEquals(1, ids(s).size)
        assertFalse(s.list.canWrite())
        assertEquals(de.swovo.opendesk.core.settings.RefusalText.Write, s.connect("callco", "", callco))
        assertNotNull(s.showWebhookUrl("pc1"))
        assertNull(presenter.shown.value)
    }

    @Test fun aRealtimeEventReloads() = runBlocking {
        ph.seed("pc1")
        val s = store()
        ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        s.handle(Desk.event("phone_connection.created"))
        desk.await { ids(s).size == 2 }
    }

    @Test fun leavingThePageDoesNotCancelAWriteInFlight() = runBlocking {
        ph.seed("pc1")
        val s = store()
        desk.on("POST /v1/phone/connections/pc1/test") { Thread.sleep(200); de.swovo.opendesk.core.net.json(200, Json.encodeToString(JsonObject.serializer(), ph.connections["pc1"]!!)) }
        val job = scope.async { s.test("pc1") }
        assertNull(job.await())
    }

    // ---- repair round 1, C: replacing a manual provider's credentials gives it a new webhook address ----
    @Test fun replacingAManualProvidersCredentialsOffersTheNewWebhookAddress() = runBlocking {
        ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val s = store()
        val before = ph.urlOf("pc2")
        assertNull(s.replaceCredentials("pc2", typed("api_key" to "k-new")))
        val shown = presenter.shown.value!!
        assertEquals(SecretPresenter.Kind.PhoneWebhookUrl, shown.kind)
        assertEquals("the address the provider must now be given", ph.urlOf("pc2"), shown.items.single().value.reveal())
        assertNotEquals(before, shown.items.single().value.reveal())
        assertTrue(s.list.state.value.items.none { it.containsKey("webhook_url") })
        presenter.dismiss()
    }

    @Test fun anUnchangedAddressOfAManualProviderIsNotOfferedAgain() = runBlocking {
        ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k")); ph.rotatesOnReplace = false
        val s = store()
        assertNull(s.replaceCredentials("pc2", typed("api_key" to "k-new")))
        assertNull("the address did not change: nothing to add at the provider", presenter.shown.value)
    }

    @Test fun replacingAnAutomaticProvidersCredentialsOffersNothing() = runBlocking {
        ph.seed("pc1")
        val s = store()
        assertNull(s.replaceCredentials("pc1", typed("api_id" to "id2", "api_token" to "tok2")))
        assertNull(presenter.shown.value)
    }

    @Test fun aReplaceOfAManualProviderWhileAnotherSecretIsUpIsRefusedBeforeAnythingIsSent() = runBlocking {
        ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val s = store()
        presenter.offer("Other", SecretPresenter.Kind.ApiKey, listOf(SecretPresenter.Item("S", de.swovo.opendesk.core.support.Secret("x"))), owner = SecretPresenter.Owner(owner.id, workspace))
        val values = typed("api_key" to "k-new")
        assertNotNull(s.replaceCredentials("pc2", values))
        assertTrue("nothing was replaced: the new address could not have been shown", ph.writes.none { it.startsWith("PATCH") })
        assertEquals("k", ph.stored["pc2"]!!["api_key"])
        presenter.dismiss()
    }

    // ---- N2: a providers list that failed to load is not "gone" ----
    @Test fun aProvidersListThatFailedToLoadIsNotSaidToBeAGoneConnection() = runBlocking {
        ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        desk.on("GET /v1/phone/providers") { de.swovo.opendesk.core.net.json(500, """{"code":"internal"}""") }
        val s = store()
        assertNotNull(s.providers.value.error)
        for (line in listOf(s.replaceCredentials("pc2", typed("api_key" to "x")), s.rotateWebhook("pc2"), s.connect("handco", "", typed("api_key" to "x")))) {
            assertNotNull(line); assertNotEquals(SettingsText.GONE, line); assertTrue(line!!.contains("providers"))
        }
        assertEquals("the connection is still there", listOf("pc2"), ids(s))
    }

    // Replaces the text-scanning invariant that held no record: removing `sanitize` fails here, on every way a record reaches the list (load, a realtime reload, a test, a replace).
    @Test fun noWayARecordReachesTheListKeepsTheWebhookAddress() = runBlocking {
        ph.seed("pc1"); ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val s = store()
        fun clean() = s.list.state.value.items.all { !it.containsKey("webhook_url") } && !s.list.state.value.items.joinToString().contains("api.test")
        assertTrue("load", clean())
        s.handle(Desk.event("phone_connection.updated")); desk.await { desk.requests("GET /v1/phone/connections").size >= 2 }; desk.settle()
        assertTrue("a realtime reload", clean())
        assertNull(s.test("pc1")); assertTrue("a test", clean())
        assertNull(s.replaceCredentials("pc2", typed("api_key" to "k2"))); presenter.dismiss(); assertTrue("a replace", clean())
    }

    // ---- repair round 2, N-c: one replacement per connection from the first tap to the end of its offer ----
    @Test fun aSecondReplaceOfTheSameConnectionWhileTheFirstIsBeingOfferedSendsNothing() = runBlocking {
        ph.seed("pc2", "handco", "Hand", mapOf("api_key" to "k"))
        val hold = kotlinx.coroutines.CompletableDeferred<Unit>(); val reached = kotlinx.coroutines.CompletableDeferred<Unit>(); val held = java.util.concurrent.atomic.AtomicBoolean(false) // only the first call is held
        val s = PhoneStore(desk.client, bound, gate(), stepUp, presenter, scope, beforeOffer = { if (held.compareAndSet(false, true)) { reached.complete(Unit); hold.await() } }).also { runBlocking { it.load() } }
        val first = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async { s.replaceCredentials("pc2", typed("api_key" to "k-1")) }
        kotlinx.coroutines.withTimeout(5000) { reached.await() }
        // The first PATCH is done (the server has rotated the address once) and the claim is free; the address is not on the overlay yet. The person cancelled and opened the form again.
        val second = s.replaceCredentials("pc2", typed("api_key" to "k-2"))
        assertNotNull("the second is refused", second)
        assertEquals("one PATCH, one rotation", 1, ph.writes.count { it.startsWith("PATCH pc2") })
        hold.complete(Unit)
        assertNull(first.await())
        assertEquals("the address on the overlay is the one the server holds", ph.urlOf("pc2"), presenter.shown.value!!.items.single().value.reveal())
        presenter.dismiss()
        assertNull("and the connection can be replaced again once that is over", s.replaceCredentials("pc2", typed("api_key" to "k-3")))
        presenter.dismiss()
    }
}
