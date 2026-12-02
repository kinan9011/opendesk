package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tools store on the tools model server (`ToolsServer`, from `internal/ai/mcp/handlers.go`): servers, their sign-in secrets (write-only), their tools, a sync and a delete. */
class ToolsStoreTest : AgentRig() {
    private val server = ToolsServer(desk)
    private fun store() = ToolsStore(desk.client, bound, gate(), stepUp, scope).also { runBlocking { it.list.load() } }
    private fun ids(s: ToolsStore) = s.list.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun defaults() = AgentSpecs.toolPage.create.mapNotNull { f -> f.createDefault?.let { f.key to it } }.toMap()
    private fun text(v: String) = FieldValue.Text(v)
    private fun new(name: String = "Linear", url: String = "https://mcp.linear.example/sse") = defaults() + mapOf("name" to text(name), "url" to text(url))

    @Test fun aNewServerSendsNameUrlAndAuthNoneAndNothingElse() = runBlocking {
        server.seed("m1", "Old"); val s = store()
        s.list.open(null)
        assertNull(s.create(new()))
        assertEquals(buildJsonObject { put("name", "Linear"); put("url", "https://mcp.linear.example/sse"); put("auth", buildJsonObject { put("kind", "none") }) }, server.bodyOf("POST"))
        assertTrue(ids(s).contains(server.servers.keys.last()))
        assertNull("the form is closed", s.list.state.value.open)
    }

    @Test fun aBearerCreateSendsTheTokenOnceAndNothingComesBack() = runBlocking {
        val s = store()
        s.list.open(null)
        assertNull(s.create(new() + mapOf("auth.kind" to FieldValue.Pick("bearer"), "auth.token" to text("tok-123"))))
        assertEquals(buildJsonObject { put("kind", "bearer"); put("token", "tok-123") }, server.bodyOf("POST")["auth"])
        val id = server.servers.keys.last()
        assertEquals("tok-123", server.secrets[id])
        val record = s.list.state.value.items.last()
        assertEquals(JsonPrimitive(true), (record["auth"] as JsonObject)["has_secret"])
        assertFalse("no secret in what the app holds", record.toString().contains("tok-123") || s.list.state.value.toString().contains("tok-123"))
    }

    @Test fun aHeaderCreateSendsNameAndValue() = runBlocking {
        val s = store()
        s.list.open(null)
        assertNull(s.create(new() + mapOf("auth.kind" to FieldValue.Pick("header"), "auth.header_name" to text("X-Api-Key"), "auth.header_value" to text("k-1"))))
        assertEquals(buildJsonObject { put("kind", "header"); put("header_name", "X-Api-Key"); put("header_value", "k-1") }, server.bodyOf("POST")["auth"])
    }

    @Test fun aCreateWhoseSecretOrNameTheServerWouldRefuseSendsNothing() = runBlocking {
        val s = store()
        s.list.open(null)
        val bad = listOf(
            new() + mapOf("auth.kind" to FieldValue.Pick("bearer")),
            new() + mapOf("auth.kind" to FieldValue.Pick("bearer"), "auth.token" to text(" lead")),
            new() + mapOf("auth.kind" to FieldValue.Pick("header"), "auth.header_value" to text("v")),
            new() + mapOf("auth.kind" to FieldValue.Pick("header"), "auth.header_name" to text("Content-Type"), "auth.header_value" to text("v")),
            new() + mapOf("auth.kind" to FieldValue.Pick("header"), "auth.header_name" to text("X-K")),
            new() + mapOf("auth.token" to text("stray")),
            new(name = "a".repeat(61)), new(name = "  "), new(name = "see www.evil.com"),
        )
        for (b in bad) assertNotNull(b.toString(), s.create(b))
        assertTrue(desk.requests("POST /v1/ai/mcp-servers").isEmpty())
    }

    @Test fun aPrivateOrLoopbackAddressIsRefusedLocallyAndNothingIsSent() = runBlocking {
        val s = store()
        s.list.open(null)
        for (bad in listOf("http://mcp.example.com", "https://localhost/x", "https://127.0.0.1/", "https://10.0.0.1/", "https://[::1]/", "https://user:pw@mcp.example.com/", "mcp.example.com", "https://169.254.169.254/")) assertNotNull(bad, s.create(new(url = bad)))
        assertTrue(desk.requests("POST /v1/ai/mcp-servers").isEmpty())
    }

    @Test fun anAuthChangeAlwaysCarriesTheKindAndOnlyWhatChanged() = runBlocking {
        server.seed("m1", "Linear", kind = "bearer", hasSecret = true); server.secrets["m1"] = "old"; val s = store()
        s.list.open("m1")
        assertNull(s.list.save(mapOf("auth.token" to text("new-tok"))))
        assertEquals("""{"auth":{"token":"new-tok","kind":"bearer"}}""".replace(" ", ""), server.writes.last().substringAfter("PATCH m1 ").replace(" ", ""))
        assertEquals("new-tok", server.secrets["m1"])
    }

    @Test fun editSendsOnlyChangedKeys() = runBlocking {
        server.seed("m1", "Linear"); val s = store()
        s.list.open("m1")
        assertNull(s.list.save(mapOf("name" to text(" Linear 2 "), "enabled" to FieldValue.Flag(true), "url" to text("https://mcp.example.com/sse"))))
        assertEquals("""{"name":"Linear 2"}""", server.writes.last().substringAfter("PATCH m1 "))
        assertNull(s.list.change("m1", mapOf("enabled" to FieldValue.Flag(false))))
        assertEquals("""{"enabled":false}""", server.writes.last().substringAfter("PATCH m1 "))
    }

    @Test fun aNewUrlOnABearerServerNeedsTheTokenAgain() = runBlocking {
        server.seed("m1", "Linear", kind = "bearer", hasSecret = true); server.secrets["m1"] = "old"; val s = store()
        s.list.open("m1")
        assertNotNull(s.list.save(mapOf("url" to text("https://other.example.com/sse"))))
        assertTrue("nothing left the app", desk.requests("PATCH /v1/ai/mcp-servers/m1").isEmpty())
        assertNull(s.list.save(mapOf("url" to text("https://other.example.com/sse"), "auth.token" to text("fresh"))))
        assertEquals("fresh", server.secrets["m1"])
        assertEquals("https://other.example.com/sse", server.servers.getValue("m1")["url"]!!.jsonPrimitive.content)
    }

    @Test fun aNewUrlOnAnUnauthenticatedServerNeedsNoSecret() = runBlocking {
        server.seed("m1", "Open"); val s = store()
        s.list.open("m1")
        assertNull(s.list.save(mapOf("url" to text("https://other.example.com/sse"))))
        assertEquals("""{"url":"https://other.example.com/sse"}""", server.writes.last().substringAfter("PATCH m1 "))
    }

    @Test fun aKindChangeToBearerNeedsAToken() = runBlocking {
        server.seed("m1", "Open"); val s = store()
        s.list.open("m1")
        assertNotNull(s.list.save(mapOf("auth.kind" to FieldValue.Pick("bearer"))))
        assertNull(s.list.save(mapOf("auth.kind" to FieldValue.Pick("bearer"), "auth.token" to text("t"))))
        assertEquals(buildJsonObject { put("kind", "bearer"); put("token", "t") }, server.bodyOf("PATCH m1")["auth"])
    }

    @Test fun theSecretIsNeverInAnythingTheAppHoldsAfterAReload() = runBlocking {
        server.seed("m1", "Linear", kind = "header", hasSecret = true, headerName = "X-K"); server.secrets["m1"] = "super-secret-value"
        val s = store()
        assertFalse(s.list.state.value.toString().contains("super-secret-value"))
        s.list.open("m1")
        assertEquals("a secret box starts empty: the record never carries it", "", AgentSpecs.toolPage.edit.first { it.key == "auth.header_value" }.decode(s.list.state.value.items[0]["auth"]).let { (it as FieldValue.Text).value })
    }

    // ---- tools ----

    @Test fun aToolSwitchSendsOnlyThatToolAndOnlyThatKey() = runBlocking {
        server.seed("m1", "Linear"); val s = store()
        assertNull(s.setTool("m1", "create_issue", enabled = true))
        assertEquals("""{"tools":{"create_issue":{"enabled":true}}}""", server.writes.last().substringAfter("PATCH m1 "))
        assertNull(s.setTool("m1", "create_issue", policy = "auto"))
        assertEquals("""{"tools":{"create_issue":{"policy":"auto"}}}""", server.writes.last().substringAfter("PATCH m1 "))
        assertNull(s.setTool("m1", "search", verifiedOnly = true))
        assertEquals("""{"tools":{"search":{"verified_only":true}}}""", server.writes.last().substringAfter("PATCH m1 "))
        val tool = (s.list.state.value.items[0]["tools"]!!.jsonArray.first { it.jsonObject["name"]!!.jsonPrimitive.content == "create_issue" }).jsonObject
        assertEquals(JsonPrimitive(true), tool["enabled"])
        assertEquals("auto", tool["policy"]!!.jsonPrimitive.content)
    }

    @Test fun aToolNameIsSentExactlyAsListedAndAnUnlistedNameOrPolicyNeverLeaves() = runBlocking {
        server.seed("m1", "Linear", toolNames = listOf(Triple("weird.name v1", true, false))); val s = store()
        assertNull(s.setTool("m1", "weird.name v1", enabled = false))
        assertEquals("""{"tools":{"weird.name v1":{"enabled":false}}}""", server.writes.last().substringAfter("PATCH m1 "))
        assertEquals(SettingsText.GONE, s.setTool("m1", "nope", enabled = true))
        assertNotNull(s.setTool("m1", "weird.name v1", policy = "sometimes"))
        assertEquals("the app did not even ask", 1, desk.requests("PATCH /v1/ai/mcp-servers/m1").size)
        assertNotNull("nothing to change", s.setTool("m1", "weird.name v1"))
        assertEquals(1, server.writes.count { it.startsWith("PATCH") })
    }

    @Test fun theToolLimitAndAnUnknownToolShowFixedLines() = runBlocking {
        server.seed("m1", "Linear"); server.enabledToolLimit = 1; val s = store()
        assertEquals("A workspace can enable at most 64 MCP tools.", s.setTool("m1", "create_issue", enabled = true))
        desk.on("PATCH /v1/ai/mcp-servers/m1") { de.swovo.opendesk.core.net.json(422, """{"code":"unknown_tool","detail":"This server has no tool named <b>secret</b>."}""") }
        val line = s.setTool("m1", "search", enabled = true)
        assertEquals(AgentText.TOOL_UNKNOWN, line)
        assertFalse(line!!.contains("secret"))
    }

    // ---- create: the call connects out, so it takes a while ----

    @Test fun aCreateWhoseAnswerIsLostIsReplayedOnRetryAndRunsOnce() = runBlocking {
        val s = store()
        s.list.open(null)
        desk.loseAnswers.set(8)
        assertNotNull(s.create(new()))
        assertEquals("the server made it", 1, server.servers.size)
        desk.loseAnswers.set(0)
        s.list.open(null)
        assertNull(s.create(new()))
        assertEquals("the retry replayed the stored answer", 1, server.servers.size)
        assertTrue(desk.replayed.get() >= 1)
    }

    @Test fun aSecondCreateWhileTheFirstConnectsDoesNothingAndAShownErrorIsNotFalse() = runBlocking {
        val s = store()
        s.list.open(null)
        server.delayMs = 500
        val first = io.async { s.create(new()) }
        desk.await { desk.requests("POST /v1/ai/mcp-servers").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.create(new(name = "Other")))
        assertNull(first.await())
        assertEquals(1, desk.requests("POST /v1/ai/mcp-servers").size)
    }

    @Test fun aRefusedConnectKeepsTheTypingExceptTheSecret() = runBlocking {
        // the server answers 201 with status error when it could not connect: the record shows the app's own status words, never the server's error text
        server.connectOutcome = "error"
        val s = store()
        s.list.open(null)
        assertNull(s.create(new() + mapOf("auth.kind" to FieldValue.Pick("bearer"), "auth.token" to text("t"))))
        val record = s.list.state.value.items.last()
        assertEquals("error", record["status"]!!.jsonPrimitive.content)
        assertEquals("Couldn't connect", AgentText.toolStatus("error"))
        assertFalse(AgentText.toolStatus("error").contains("mcp.example.com"))
    }

    @Test fun anOauthServerNeedsSignInOnTheWebAndTheStartRouteIsNeverCalled() = runBlocking {
        server.connectOutcome = "needs_auth"
        val s = store()
        s.list.open(null)
        assertNull(s.create(new()))
        assertEquals("needs_auth", s.list.state.value.items.last()["status"]!!.jsonPrimitive.content)
        assertTrue(desk.requests.none { it.url.encodedPath.contains("/oauth") })
        assertEquals("Needs sign-in on the web", AgentText.toolStatus("needs_auth"))
    }

    @Test fun everyStatusHasLocalWords() {
        assertEquals(listOf("Connected", "Needs sign-in on the web", "Couldn't connect", "Connecting", "Unknown"), listOf("connected", "needs_auth", "error", "connecting", "<script>").map(AgentText::toolStatus))
    }

    // ---- the sign-in check, sync, delete ----

    @Test fun aCredentialWriteGoesThroughTheSignInCheckAndADeniedOneChangesNothing() = runBlocking {
        server.seed("m1", "Linear", kind = "bearer", hasSecret = true); server.secrets["m1"] = "old"; val s = store()
        s.list.open("m1")
        desk.on("PATCH /v1/ai/mcp-servers/m1") { de.swovo.opendesk.core.net.json(403, """{"code":"reauth_required"}""") }
        val job = io.async { s.list.save(mapOf("auth.token" to text("new"))) }
        asked(); accounts.dismissReauth()
        assertNotNull(job.await())
        assertEquals("the old secret stays", "old", server.secrets["m1"])
    }

    @Test fun aCreateWithASecretGoesThroughTheSignInCheckToo() = runBlocking {
        val s = store()
        s.list.open(null)
        desk.on("POST /v1/ai/mcp-servers") { de.swovo.opendesk.core.net.json(403, """{"code":"reauth_required"}""") }
        val job = io.async { s.create(new() + mapOf("auth.kind" to FieldValue.Pick("bearer"), "auth.token" to text("t"))) }
        asked(); accounts.dismissReauth()
        assertNotNull(job.await())
        assertTrue(server.servers.isEmpty())
    }

    @Test fun syncUpdatesOnlyThatServer() = runBlocking {
        server.seed("m1", "A", status = "error"); server.seed("m2", "B", status = "error"); val s = store()
        assertNull(s.sync("m1"))
        assertEquals("connected", s.list.state.value.items.first { it["id"]!!.jsonPrimitive.content == "m1" }["status"]!!.jsonPrimitive.content)
        assertEquals("error", s.list.state.value.items.first { it["id"]!!.jsonPrimitive.content == "m2" }["status"]!!.jsonPrimitive.content)
        assertEquals(SettingsText.GONE, s.sync("../x"))
    }

    @Test fun deleteAGoneServerIsSuccessAndAFailedDeleteLeavesTheRow() = runBlocking {
        server.seed("m1", "A"); val s = store()
        server.failNext = 500 to "internal"
        assertNotNull(s.list.delete("m1"))
        assertTrue(ids(s).contains("m1"))
        server.servers.remove("m1")
        assertNull(s.list.delete("m1"))
        assertFalse(ids(s).contains("m1"))
    }

    @Test fun aRealtimeEventReloadsTheList() = runBlocking {
        server.seed("m1", "A"); val s = store()
        server.seed("m2", "B")
        s.handle(Desk.event("ai_mcp_server.created"))
        desk.await { ids(s).size == 2 }
        server.servers.remove("m2")
        s.handle(RealtimeUpdate.Resync)
        desk.await { ids(s).size == 1 }
    }

    @Test fun aViewerOrAgentGetsNoControlsAndTheReadIsAnErrorRow() = runBlocking {
        server.seed("m1", "A"); server.role = "agent"; role = Role.Agent
        val s = store()
        assertFalse(s.canWrite())
        assertNotNull(s.list.state.value.error)
        assertEquals(RefusalText.Write, s.create(new()))
        assertEquals(RefusalText.Write, s.sync("m1"))
        assertEquals(RefusalText.Write, s.setTool("m1", "search", enabled = true))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        server.seed("m1", "A"); val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.sync("m1"))
        assertEquals(SettingsText.ENDED, s.setTool("m1", "search", enabled = true))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aServerThatSignsInWithOauthRefusesATypedSecretBeforeAnythingIsSent() = runBlocking {
        server.seed("m1", "Linear", kind = "oauth", status = "connected")
        val s = store()
        s.list.open("m1")
        val line = s.list.save(mapOf("auth.token" to FieldValue.Text("secret-token")))
        assertNotNull(line)
        assertNotNull("a header value is refused alike", s.list.save(mapOf("auth.header_value" to FieldValue.Text("secret-value"))))
        assertTrue("the secret never left the app", desk.requests("PATCH /v1/ai/mcp-servers/m1").isEmpty())
        assertNull("its other settings still save", s.list.save(mapOf("name" to FieldValue.Text("Linear tools"))))
    }

    @Test fun theAttemptDigestOfABodyWithATokenIsSaltedAndStable() {
        val body = """{"name":"x","auth":{"kind":"bearer","token":"hunter2-hunter2"}}"""
        val a = ByteArray(16) { 1 }; val b = ByteArray(16) { 2 }
        assertEquals(ToolsStore.saltedDigest(a, body), ToolsStore.saltedDigest(a, body))
        assertTrue(ToolsStore.saltedDigest(a, body) != ToolsStore.saltedDigest(b, body))
        assertTrue("never the plain digest of the body", ToolsStore.saltedDigest(a, body) != de.swovo.opendesk.core.settings.Digest.sha256(body))
        assertTrue(ToolsStore.saltedDigest(a, body) != ToolsStore.saltedDigest(a, body.replace("hunter2-hunter2", "hunter3-hunter3")))
    }
}
