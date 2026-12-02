package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import de.swovo.opendesk.core.stores.Desk
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The workspace's AI settings and its own provider key, on the model server (`AiIntegrationsServer`). */
class AiSettingsStoreTest : StoreTestBase() {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore
    private var role = Role.Admin
    private val server = AiIntegrationsServer(desk)
    private fun gate() = Gate { role }
    private fun settings() = SpecSingletonStore(desk.client, bound, gate(), InboxSpecs.ai).also { runBlocking { it.load() } }
    private fun provider(): AiProviderStore {
        f = runBlocking { SessionFixture.start(tmp.newFolder()) }
        f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        return AiProviderStore(desk.client, bound, gate(), StepUp(accounts)).also { runBlocking { it.load() } }
    }
    @After fun stopFixture() { runCatching { f.server.close() } }
    private fun asked() = runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }

    @Test fun settingsSendOnlyChangedKeysEachOfItsOwnType() = runBlocking {
        val s = settings()
        assertNull(s.change(mapOf("tone" to FieldValue.Text(" concise "), "enabled" to FieldValue.Flag(true), "widget_max_replies" to FieldValue.Whole(5), "widget_monthly_cap_usd" to FieldValue.Real(12.5), "reply_language" to FieldValue.Pick("workspace")), s.state.value.generation))
        assertEquals("""{"tone":"concise","reply_language":"workspace","widget_max_replies":5,"widget_monthly_cap_usd":12.5}""", server.writes.single().substringAfter("PATCH settings "))
    }

    // Round 2 A: the singleton keeps the config's own top-level `enabled`, from its own read.
    @Test fun theSingletonKeepsTheConfigsOwnEnabledFromItsOwnRead() = runBlocking {
        assertEquals(true, settings().state.value.available)
        server.aiEnabled = false
        val off = settings()
        assertEquals(false, off.state.value.available); assertNotNull(off.state.value.record)
    }

    @Test fun aSaveKeepsWhatTheReadSaidAboutAvailability() = runBlocking {
        server.aiEnabled = false
        val s = settings()
        assertNull(s.change(mapOf("tone" to FieldValue.Text("brief")), s.state.value.generation))
        assertEquals("a PATCH answer says nothing of it", false, s.state.value.available)
    }

    @Test fun aFailedReadLeavesAvailabilityUnknownAndIsAnError() = runBlocking {
        desk.on("GET /v1/ai/config") { json(500, """{"code":"internal"}""") }
        val s = settings()
        assertNull(s.state.value.available); assertNotNull(s.state.value.error); assertTrue(s.state.value.loaded)
    }

    @Test fun theRecordIsReadInsideTheConfigAndAnsweredFlat() = runBlocking {
        val s = settings()
        assertEquals("friendly", (s.state.value.record!!["tone"] as JsonPrimitive).content)
        assertNull(s.change(mapOf("auto_triage" to FieldValue.Flag(true)), s.state.value.generation))
        assertEquals("the server's answer replaces it", "true", (s.state.value.record!!["auto_triage"] as JsonPrimitive).content)
    }

    @Test fun aToneWithMarkupOrAnOutOfRangeCapNeverLeavesTheStore() = runBlocking {
        val s = settings(); val g = s.state.value.generation
        assertEquals("Reply tone isn't in the right form.", s.change(mapOf("tone" to FieldValue.Text("<b>loud</b>")), g))
        assertEquals("Widget monthly cap (US dollars, 0 is none) must be between 0.0 and 10000.0.", s.change(mapOf("widget_monthly_cap_usd" to FieldValue.Real(-1.0)), g))
        assertEquals("Widget replies in one conversation must be between 1 and 100.", s.change(mapOf("widget_max_replies" to FieldValue.Whole(0)), g))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aViewerSeesTheStatusOnly() = runBlocking {
        role = Role.Agent
        val s = settings(); val p = provider()
        assertFalse(s.canWrite()); assertFalse(p.canWrite())
        assertEquals(RefusalText.Write, s.change(mapOf("auto_triage" to FieldValue.Flag(true)), s.state.value.generation))
        assertEquals(RefusalText.Write, p.save(ProviderInput("openrouter", "sk-secret-1234")))
        assertTrue("the provider is not even asked for", desk.requests("GET /v1/ai/provider").isEmpty())
        assertTrue(server.writes.isEmpty())
    }

    @Test fun theTypedKeyIsSentOnceAndNeverInStateOrText() = runBlocking {
        val p = provider()
        val input = ProviderInput("openrouter", "sk-or-SECRET-1234")
        assertNull(p.save(input))
        assertEquals("sk-or-SECRET-1234", server.lastKeySeen)
        val shown = p.state.value.toString() + input.toString()
        assertFalse("the key is nowhere in what the store holds or prints", shown.contains("SECRET"))
        assertEquals("only its last four characters come back", "1234", (p.state.value.key!!["last4"] as JsonPrimitive).content)
        assertEquals("own_key", p.state.value.mode)
    }

    @Test fun aTestShowsAFixedLineForTheReasonNotTheServersText() = runBlocking {
        server.keyWorks = false
        val p = provider()
        assertNull(p.test(ProviderInput("anthropic", "sk-ant-x")))
        assertEquals(ProviderTest(false, "invalid_key"), p.state.value.test)
        assertFalse(p.state.value.toString().contains("<b>"))
    }

    private fun noRequestFor(vararg inputs: Pair<ProviderInput, String>, p: AiProviderStore) = runBlocking {
        for ((input, line) in inputs) {
            assertEquals(line, p.save(input)); assertEquals(line, p.test(input))
        }
        assertTrue("every one was refused here, with no request", desk.requests("PUT /v1/ai/provider").isEmpty() && desk.requests("POST /v1/ai/provider/test").isEmpty())
    }

    @Test fun anOpenAiKeyNeedsAnAddressAndAModelBeforeAnythingIsSent() {
        val p = provider()
        noRequestFor(
            ProviderInput("openai", "sk-key-12345", model = "gpt") to "Enter a full URL starting with https://.",
            ProviderInput("openai", "sk-key-12345", baseUrl = "http://llm.example.com/v1", model = "gpt") to "That address was refused. Use a public https address.",
            ProviderInput("openai", "sk-key-12345", baseUrl = "https://user:pw@llm.example.com/v1", model = "gpt") to "That address was refused. Use a public https address.",
            ProviderInput("openai", "sk-key-12345", baseUrl = "https://llm.example.com/v1") to "Enter the model to use on this endpoint.",
            ProviderInput("openai", "sk-key-12345", baseUrl = "https://llm.example.com/v1", model = "  ") to "Enter the model to use on this endpoint.",
            p = p,
        )
    }

    @Test fun theKeyIsEightToFiveHundredPlainCharactersWithoutSpaces() {
        val p = provider()
        val line = "Enter the API key exactly as the provider shows it."
        noRequestFor(
            ProviderInput("openrouter", "short") to line, ProviderInput("openrouter", "1234567") to line,
            ProviderInput("openrouter", "sk-or key-123") to line, ProviderInput("openrouter", "sk-or\tkey-123") to line,
            ProviderInput("openrouter", "sk-or-k\u00e9y-123") to line, ProviderInput("openrouter", "sk-or-\u4e2d\u6587-123") to line,
            ProviderInput("openrouter", "x".repeat(501)) to line,
            p = p,
        )
    }

    @Test fun anAddressIsOnlyForOpenAiAndModelIdsHaveNoSpaces() {
        val p = provider()
        noRequestFor(
            ProviderInput("anthropic", "sk-ant-12345", baseUrl = "https://llm.example.com/v1") to "Only an OpenAI-compatible provider takes an address.",
            ProviderInput("openrouter", "sk-or-12345", model = "a b") to "Model ids are up to 200 bytes of plain text, without spaces.",
            ProviderInput("openrouter", "sk-or-12345", fastModel = "x".repeat(201)) to "Model ids are up to 200 bytes of plain text, without spaces.",
            ProviderInput("openrouter", "sk-or-12345", model = "a<b") to "Model ids are up to 200 bytes of plain text, without spaces.",
            p = p,
        )
    }

    // Round 2 D (NIT-4): the length is counted in bytes, as the server counts it (Go `len`): 150 two-byte letters are 300 bytes.
    @Test fun aModelIdIsCountedInBytesAsTheServerCountsIt() = runBlocking {
        val p = provider(); val line = "Model ids are up to 200 bytes of plain text, without spaces."
        noRequestFor(
            ProviderInput("openrouter", "sk-or-12345", model = "\u00e9".repeat(150)) to line,
            ProviderInput("openrouter", "sk-or-12345", fastModel = "\u00e9".repeat(101)) to line,
            p = p,
        )
        assertNull("exactly 200 bytes is fine", p.save(ProviderInput("openrouter", "sk-or-12345", model = "\u00e9".repeat(100))))
        assertEquals(1, server.writes.size)
        fun refused(model: String) = runCatching { runBlocking { desk.client.post<kotlinx.serialization.json.JsonObject>("v1/ai/provider/test", kotlinx.serialization.json.buildJsonObject { put("kind", "openrouter"); put("api_key", "sk-or-12345"); put("model", model) }, bound.scope) } }.exceptionOrNull() as? de.swovo.opendesk.core.net.ApiError.Problem
        assertEquals("the model server counts bytes too", 422, refused("\u00e9".repeat(150))!!.status)
        assertNull(refused("\u00e9".repeat(100)))
    }

    @Test fun aValidOpenAiInputSendsTheAddressAndTheModelAndKeepsSurroundingSpacesOut() = runBlocking {
        val p = provider()
        assertNull(p.save(ProviderInput("openai", "  sk-key-12345  ", baseUrl = " https://llm.example.com/v1 ", model = " gpt-x ")))
        assertEquals("""PUT provider {"kind":"openai","api_key":"sk-key-12345","base_url":"https://llm.example.com/v1","model":"gpt-x"}""", server.writes.single())
    }

    @Test fun theModelServerRefusesWhatTheServerRefuses() = runBlocking {
        val body = { kind: String, key: String, url: String?, model: String? -> kotlinx.serialization.json.buildJsonObject { put("kind", kind); put("api_key", key); url?.let { put("base_url", it) }; model?.let { put("model", it) } } }
        fun refused(b: kotlinx.serialization.json.JsonObject) = runCatching { runBlocking { desk.client.post<kotlinx.serialization.json.JsonObject>("v1/ai/provider/test", b, bound.scope) } }.exceptionOrNull() as? de.swovo.opendesk.core.net.ApiError.Problem
        assertEquals(422, refused(body("openai", "sk-key-12345", null, "gpt"))!!.status)
        assertEquals(422, refused(body("openai", "sk-key-12345", "https://llm.example.com/v1", null))!!.status)
        assertEquals(422, refused(body("openai", "sk-key-12345", "http://llm.example.com/v1", "gpt"))!!.status)
        assertEquals(422, refused(body("openrouter", "short", null, null))!!.status)
        assertEquals(422, refused(body("openrouter", "sk or key 123", null, null))!!.status)
        assertEquals(422, refused(body("openrouter", "sk-or-k\u00e9y-123", null, null))!!.status)
        assertEquals(422, refused(body("openrouter", "sk-or-12345", null, "a b"))!!.status)
        assertNull("a good one is accepted", refused(body("openai", "sk-key-12345", "https://llm.example.com/v1", "gpt")))
        assertNull(refused(body("anthropic", "sk-ant-12345", "https://ignored.example.com", null)))
    }

    @Test fun aDeniedStepUpSavesNothing() = runBlocking {
        desk.on("PUT /v1/ai/provider") { json(403, """{"code":"reauth_required"}""") }
        val p = provider()
        val job = CoroutineScope(Dispatchers.IO).async { p.save(ProviderInput("openrouter", "sk-or-1234")) }
        asked(); accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertNull(p.state.value.key)
        assertEquals(1, desk.requests("PUT /v1/ai/provider").size)
    }

    @Test fun aRetryAfterASwitchNeverRuns() = runBlocking {
        desk.on("PUT /v1/ai/provider") { json(403, """{"code":"reauth_required"}""") }
        val p = provider()
        val job = CoroutineScope(Dispatchers.IO).async { p.save(ProviderInput("openrouter", "sk-or-1234")) }
        asked()
        workspace = null // the workspace the key was typed in is no longer open
        accounts.retryAfterReauth()
        assertEquals(SettingsText.ENDED, job.await())
        assertEquals("the retry never reached the server", 1, desk.requests("PUT /v1/ai/provider").size)
    }

    @Test fun removeIsA204AndA404IsSuccessToo() = runBlocking {
        server.providerKey = kotlinx.serialization.json.buildJsonObject { put("kind", "openrouter"); put("last4", "1234"); put("status", "ok") }
        val p = provider()
        assertNotNull(p.state.value.key)
        assertNull(p.remove())
        assertNull(p.state.value.key)
        assertNull("already gone is gone", p.remove())
    }

    @Test fun aRefusedKeyShowsTheServersTypedLineAndKeepsTheOldState() = runBlocking {
        server.keyWorks = false
        val p = provider()
        assertEquals("The provider refused the key.", p.save(ProviderInput("openrouter", "bad-key-1")))
        assertNull(p.state.value.key)
    }
}

/** Integrations on the model server: list, name, on and off, sync, disconnect. */
class IntegrationsStoreTest : StoreTestBase() {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var role = Role.Admin
    private val server = AiIntegrationsServer(desk)
    private fun store(): IntegrationsStore {
        f = runBlocking { SessionFixture.start(tmp.newFolder()) }
        f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        return IntegrationsStore(desk.client, bound, Gate { role }, StepUp(accounts), scope).also { runBlocking { it.load() } }
    }
    @After fun stopFixture() { runCatching { f.server.close() } }
    private fun ids(s: IntegrationsStore) = s.list.state.value.items.map { (it["id"] as JsonPrimitive).content }

    @Test fun enableSendsOnlyEnabledAndNameOnlyName() = runBlocking {
        server.seedIntegration("i1", "GitHub")
        val s = store()
        assertNull(s.list.change("i1", mapOf("enabled" to FieldValue.Flag(false), "name" to FieldValue.Text("GitHub"))))
        assertEquals("""PATCH i1 {"enabled":false}""", server.writes.single())
        assertNull(s.list.change("i1", mapOf("name" to FieldValue.Text(" Repos "))))
        assertEquals("""PATCH i1 {"name":"Repos"}""", server.writes.last())
    }

    @Test fun theToolListsAndTheTokenAreNotInTheForm() = runBlocking {
        server.seedIntegration("i1", "GitHub")
        val s = store()
        assertNull(s.list.change("i1", mapOf("token" to FieldValue.Text("abc"), "disabled_tools" to FieldValue.Multi(listOf("search")))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aSyncOfAnotherRowNeverShowsHere() = runBlocking {
        server.seedIntegration("i1", "A"); server.seedIntegration("i2", "B")
        val s = store()
        assertNull(s.sync("i1"))
        assertEquals("the sync state names no row once it is done", null, s.sync.value.id)
        val mine = s.sync.value.generation
        assertNull(s.sync("i2"))
        assertTrue("a later run has its own generation", s.sync.value.generation > mine)
        assertEquals(listOf("POST sync i1", "POST sync i2"), server.writes)
    }

    @Test fun aSyncThatFindsItGoneLeavesTheList() = runBlocking {
        server.seedIntegration("i1", "A")
        val s = store()
        server.integrations.remove("i1")
        assertEquals(SettingsText.GONE, s.sync("i1"))
        assertTrue(ids(s).isEmpty())
    }

    @Test fun noAddressFromAnAnswerIsOpened() = runBlocking {
        server.seedIntegration("i1", "A")
        val s = store()
        desk.on("POST /v1/integrations/i1/sync") { json(body = """{"id":"i1","name":"A","authorize_url":"https://evil.example.com/oauth","enabled":true}""") }
        assertNull(s.sync("i1"))
        // Nothing of the answer is kept but the row; the store has no field that holds an address and no call that opens one.
        assertFalse(s.sync.value.toString().contains("evil"))
        assertFalse(s.list.state.value.error.orEmpty().contains("evil"))
    }

    @Test fun deleteIsA204ConfirmedByTheStoreAndA404IsSuccess() = runBlocking {
        server.seedIntegration("i1", "A"); server.seedIntegration("i2", "B")
        val s = store()
        assertNull(s.delete("i1"))
        server.integrations.remove("i2")
        assertNull(s.delete("i2"))
        assertTrue(ids(s).isEmpty())
    }

    @Test fun aViewerOrAnAgentIsNeverOfferedAWrite() = runBlocking {
        role = Role.Agent
        server.seedIntegration("i1", "A")
        val s = store()
        assertEquals(RefusalText.Write, s.list.change("i1", mapOf("enabled" to FieldValue.Flag(false))))
        assertEquals(RefusalText.Write, s.sync("i1")); assertEquals(RefusalText.Write, s.delete("i1"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aDeniedStepUpKeepsTheIntegration() = runBlocking {
        server.seedIntegration("i1", "A")
        desk.on("DELETE /v1/integrations/i1") { json(403, """{"code":"reauth_required"}""") }
        val s = store()
        val job = CoroutineScope(Dispatchers.IO).async { s.delete("i1") }
        runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }
        accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertEquals(listOf("i1"), ids(s))
    }

    // S4: the server publishes integration.updated and integration.deleted.
    @Test fun aRealtimeEventOfTheServerReloadsTheList() = runBlocking {
        server.seedIntegration("i1", "A")
        val s = store()
        assertEquals(listOf("i1"), ids(s))
        server.integrations["i1"] = JsonObject(server.integrations["i1"]!! + ("status" to JsonPrimitive("error")))
        s.handle(Desk.event("integration.updated"))
        desk.await { (s.list.state.value.items.single()["status"] as JsonPrimitive).content == "error" }
        server.integrations.clear()
        s.handle(Desk.event("integration.deleted", seq = 2))
        desk.await { s.list.state.value.items.isEmpty() }
    }
}
