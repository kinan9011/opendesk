package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.channels.SupportChannelsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C5: support channel connections on the model server (`SupportServer`, from `internal/supportchannels/api.go`). */
class SupportChannelsStoreTest : ChannelRig() {
    private val sc = SupportServer(server)
    private val io = CoroutineScope(Dispatchers.IO)
    private fun store() = SupportChannelsStore(desk.client, bound, gate(), stepUp, scope).also { runBlocking { it.load() } }
    private fun ids(s: SupportChannelsStore) = s.list.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun typed(vararg kv: Pair<String, String>) = mutableMapOf(*kv)

    @Test fun fieldsAndFlagsComeFromTheDescriptor() = runBlocking {
        val s = store()
        val tg = s.providers.value.items.first { it.key == "tgco" }
        assertEquals(listOf("bot_token", "webhook_secret"), tg.fields.map { it.name })
        assertTrue(tg.fields.first { it.name == "webhook_secret" }.generated); assertFalse(tg.configures)
        assertTrue(s.providers.value.items.first { it.key == "slackco" }.fields.first { it.name == "workspace" }.discovered)
    }

    @Test fun renameNeedsEveryNonGeneratedFieldAgain() = runBlocking {
        sc.seed("sc1")
        val s = store()
        assertNotNull("the name alone is what the server refuses", s.rename("sc1", "New name", typed()))
        assertNotNull(s.rename("sc1", "New name", typed("bot_token" to "  ")))
        assertTrue(sc.writes.isEmpty())
        assertNull(s.rename("sc1", "New name", typed("bot_token" to "tok2")))
        assertEquals(buildJsonObject { put("name", "New name"); put("credentials", "sent") }, sc.bodyOf("PATCH sc1"))
        assertEquals("tok2", sc.stored["sc1"]!!["bot_token"])
        assertEquals("New name", s.list.state.value.items.single()["name"]!!.jsonPrimitive.content)
    }

    @Test fun generatedAndDiscoveredFieldsStayBlankAndTheServerKeepsThem() = runBlocking {
        sc.seed("sc1"); sc.seed("sc2", "tgco", "Telegram")
        val s = store()
        assertNull(s.rename("sc1", "", typed("bot_token" to "tok2")))
        assertEquals("ws-1", sc.stored["sc1"]!!["workspace"])
        assertNull(s.rename("sc2", "", typed("bot_token" to "tok3")))
        assertEquals("gen-secret", sc.stored["sc2"]!!["webhook_secret"])
        val sent = desk.requests("PATCH /v1/support-channels/connections/sc2").last().let { Json2.parse(it.body!!.utf8()) }
        assertEquals(setOf("bot_token"), (sent["credentials"] as kotlinx.serialization.json.JsonObject).keys)
    }

    @Test fun aNameThatDidNotChangeIsNotSentAndABadNameSendsNothing() = runBlocking {
        sc.seed("sc1", name = "Same")
        val s = store()
        assertNull(s.rename("sc1", "Same", typed("bot_token" to "tok2")))
        assertEquals(setOf("credentials"), desk.requests("PATCH /v1/support-channels/connections/sc1").last().let { (Json2.parse(it.body!!.utf8())).keys })
        assertNotNull(s.rename("sc1", "a<b", typed("bot_token" to "tok2")))
        assertNotNull(s.rename("sc1", "mail me@x.io", typed("bot_token" to "tok2")))
        assertEquals(1, sc.writes.size)
    }

    @Test fun credentialsAreWriteOnlyAndBlankedBeforeSend() = runBlocking {
        sc.seed("sc1")
        val s = store()
        val v = typed("bot_token" to "tok-secret-7")
        assertNull(s.rename("sc1", "", v))
        assertTrue(v.values.all { it.isEmpty() })
        val bad = typed("bot_token" to sc.badToken)
        assertNotNull(s.rename("sc1", "", bad)); assertTrue("a refusal is a new typing", bad.values.all { it.isEmpty() })
        val held = s.list.state.value.toString() + s.list.state.value.items.joinToString() + s.providers.value.toString() + s.toString()
        assertFalse(held.contains("tok-secret-7"))
    }

    @Test fun aDifferentAccountRefusalShowsTheFixedLine() = runBlocking {
        sc.seed("sc1")
        val s = store()
        val line = s.rename("sc1", "", typed("bot_token" to sc.otherAccountToken))!!
        assertTrue(line.contains("same provider account"))
        assertEquals("tok1", sc.stored["sc1"]!!["bot_token"])
        assertEquals("Couldn't connect to the provider.", s.rename("sc1", "", typed("bot_token" to sc.badToken)))
    }

    @Test fun aDeniedSignInKeepsTheOldCredentials() = runBlocking {
        sc.seed("sc1")
        val s = store()
        desk.on("PATCH /v1/support-channels/connections/sc1") { de.swovo.opendesk.core.net.json(403, """{"code":"reauth_required"}""") }
        val job = io.async { s.rename("sc1", "", typed("bot_token" to "tok2")) }
        asked(); accounts.dismissReauth()
        assertNotNull(job.await())
        assertEquals("tok1", sc.stored["sc1"]!!["bot_token"])
    }

    @Test fun testRepairsOnlyThatRow() = runBlocking {
        sc.seed("sc1"); sc.seed("sc2", "tgco", "Telegram")
        val s = store()
        assertNull(s.test("sc2"))
        val rows = s.list.state.value.items.associate { it["id"]!!.jsonPrimitive.content to it["health_checked_at"]?.toString() }
        assertTrue(rows["sc2"]!!.contains("2026-02-01")); assertTrue(rows["sc1"] == null)
    }

    @Test fun deleteIsConfirmedByThePageAndAGoneOneIsSuccess() = runBlocking {
        sc.seed("sc1")
        val s = store()
        sc.connections.remove("sc1")
        assertNull(s.list.delete("sc1")); assertTrue(ids(s).isEmpty())
    }

    @Test fun aFailedDeleteLeavesTheRow() = runBlocking {
        sc.seed("sc1")
        val s = store()
        sc.failNext = 500 to "internal"
        assertNotNull(s.list.delete("sc1"))
        assertEquals(listOf("sc1"), ids(s))
    }

    @Test fun aViewerOrAgentHasNoControls() = runBlocking {
        sc.seed("sc1")
        server.role = "viewer"; role = Role.Viewer
        val s = store()
        assertEquals(1, ids(s).size); assertFalse(s.list.canWrite())
        assertEquals(RefusalText.Write, s.rename("sc1", "x", typed("bot_token" to "t")))
        assertEquals(RefusalText.Write, s.test("sc1"))
        assertTrue(sc.writes.isEmpty())
    }

    @Test fun aReadFailureIsAnErrorRowNeverNone() = runBlocking {
        sc.seed("sc1")
        server.role = "nobody"; role = Role.Viewer
        val s = store()
        assertNotNull(s.list.state.value.error)
        assertTrue(s.list.state.value.items.isEmpty())
        assertNotNull(s.providers.value.error)
    }

    @Test fun aRealtimeEventReloads() = runBlocking {
        sc.seed("sc1")
        val s = store()
        sc.seed("sc2", "tgco", "Telegram")
        s.handle(Desk.event("support_channel_connection.created"))
        desk.await { ids(s).size == 2 }
    }

    // ---- N4: the cleaned seed is compared with the cleaned stored name ----
    @Test fun aNameThatOnlyCleaningChangedIsNotSentAsARename() = runBlocking {
        sc.seed("sc1", name = "Hel\u200Bp desk")
        val s = store()
        assertNull(s.rename("sc1", "Help desk", typed("bot_token" to "tok2")))
        assertEquals("the person saw the cleaned name and left it: credentials only", setOf("credentials"), desk.requests("PATCH /v1/support-channels/connections/sc1").last().let { Json2.parse(it.body!!.utf8()).keys })
    }

    // ---- N2 ----
    @Test fun aProvidersListThatFailedToLoadIsNotSaidToBeAGoneConnection() = runBlocking {
        sc.seed("sc1")
        desk.on("GET /v1/support-channels/providers") { de.swovo.opendesk.core.net.json(500, """{"code":"internal"}""") }
        val s = store()
        val line = s.rename("sc1", "x", typed("bot_token" to "t"))
        assertNotNull(line); assertNotEquals(SettingsText.GONE, line); assertTrue(line!!.contains("providers"))
        assertEquals(listOf("sc1"), ids(s))
    }
}

private object Json2 { fun parse(s: String) = kotlinx.serialization.json.Json.parseToJsonElement(s) as kotlinx.serialization.json.JsonObject }
