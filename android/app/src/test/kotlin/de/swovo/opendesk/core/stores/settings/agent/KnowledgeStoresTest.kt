package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The knowledge stores on the knowledge model server (`KnowledgeServer`, from `internal/ai/knowledge/api.go`): three lists by kind, the documents of a source, a sync and a delete. */
class KnowledgeStoresTest : AgentRig() {
    private val server = KnowledgeServer(desk)
    private fun store() = KnowledgeStore(desk.client, bound, gate(), scope).also { runBlocking { it.load() } }
    private fun ids(l: de.swovo.opendesk.core.stores.settings.spec.SpecListStore) = l.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun defaults(page: de.swovo.opendesk.core.settings.spec.SpecPage) = page.create.mapNotNull { f -> f.createDefault?.let { f.key to it } }.toMap()
    private fun seed() { server.seedWebsite("w1", "Docs"); server.seedWebsite("w2", "Blog"); server.seedSnippet("n1"); server.seedFile("f1") }

    @Test fun eachListReadsItsOwnKindByItsOwnQuery() {
        seed(); val s = store()
        assertEquals(listOf("w2", "w1"), ids(s.websites))
        assertEquals(listOf("n1"), ids(s.snippets))
        assertEquals(listOf("f1"), ids(s.files))
        assertEquals(setOf("website", "snippet", "file"), desk.requests("GET /v1/ai/knowledge").map { it.url.queryParameter("kind") }.toSet())
    }

    @Test fun aNewWebsiteSendsTheDefaultsItDraws() = runBlocking {
        seed(); val s = store()
        s.websites.open(null)
        assertNull(s.websites.save(defaults(AgentSpecs.websitePage) + ("website.url" to FieldValue.Text("https://help.example.com/"))))
        val sent = server.bodyOf("POST")
        assertEquals(buildJsonObject { put("max_pages", 100); put("recrawl", "weekly"); put("url", "https://help.example.com/") }, sent["website"])
        assertEquals("website", sent["kind"]!!.jsonPrimitive.content)
        assertFalse("a blank name is left out", "name" in sent)
        val stored = server.sources.values.last()
        assertEquals("weekly", stored["website"]!!.jsonObject["recrawl"]!!.jsonPrimitive.content)
        assertEquals("the server named it from its host", "help.example.com", stored["name"]!!.jsonPrimitive.content)
        assertTrue(ids(s.websites).contains(stored["id"]!!.jsonPrimitive.content))
    }

    @Test fun aNewSnippetSendsKindQuestionAndAnswerOnly() = runBlocking {
        seed(); val s = store()
        s.snippets.open(null)
        assertNull(s.snippets.save(defaults(AgentSpecs.snippetPage) + mapOf("snippet.question" to FieldValue.Text("Do you ship abroad?"), "snippet.answer" to FieldValue.Text("Yes, to the EU."))))
        assertEquals(buildJsonObject { put("kind", "snippet"); put("snippet", buildJsonObject { put("question", "Do you ship abroad?"); put("answer", "Yes, to the EU.") }) }, server.bodyOf("POST"))
    }

    @Test fun aUrlWithoutASchemeIsSentAsTypedAndTheServerAddsHttps() = runBlocking {
        seed(); val s = store()
        s.websites.open(null)
        assertNull(s.websites.save(defaults(AgentSpecs.websitePage) + ("website.url" to FieldValue.Text("help.example.com/docs"))))
        assertEquals("help.example.com/docs", server.bodyOf("POST")["website"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals("https://help.example.com/docs", server.sources.values.last()["website"]!!.jsonObject["url"]!!.jsonPrimitive.content)
    }

    @Test fun aUrlThatLooksPrivateIsRefusedLocallyAndNothingIsSent() = runBlocking {
        seed(); val s = store()
        s.websites.open(null)
        for (bad in listOf("https://10.0.0.1/", "localhost/docs", "https://127.0.0.1", "http://example.com", "https://user:pw@example.com", "https://db.internal/", "[::1]")) {
            assertNotNull(bad, s.websites.save(defaults(AgentSpecs.websitePage) + ("website.url" to FieldValue.Text(bad))))
        }
        assertTrue(desk.requests("POST /v1/ai/knowledge").isEmpty())
    }

    @Test fun includeAndExcludeAreSentWholeAfterAFreshRead() = runBlocking {
        seed(); val s = store()
        s.websites.open("w1")
        assertNull(s.websites.save(mapOf("website.include" to FieldValue.Multi(listOf("/docs", "/help")), "website.exclude" to FieldValue.Multi(listOf("/blog")))))
        assertEquals(buildJsonObject { put("website", buildJsonObject { put("include", JsonArray(listOf(JsonPrimitive("/docs"), JsonPrimitive("/help")))); put("exclude", JsonArray(listOf(JsonPrimitive("/blog")))) }) }, server.bodyOf("PATCH w1"))
        assertEquals("a fresh read came first", 1, desk.requests("GET /v1/ai/knowledge/w1").size)
    }

    @Test fun anIncludeListSomeoneElseChangedIsNotOverwritten() = runBlocking {
        seed(); val s = store()
        s.websites.open("w1")
        server.seedWebsite("w1", "Docs", include = listOf("/other"))
        assertEquals(SettingsText.CHANGED, s.websites.save(mapOf("website.include" to FieldValue.Multi(listOf("/docs")))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aPrefixWithASpaceOrAQueryIsRefusedLocally() = runBlocking {
        seed(); val s = store()
        s.websites.open("w1")
        for (bad in listOf("/a b", "/a?x=1", "/a#b", "/" + "x".repeat(200))) assertNotNull(bad, s.websites.save(mapOf("website.include" to FieldValue.Multi(listOf(bad)))))
        assertTrue(desk.requests("GET /v1/ai/knowledge/w1").isEmpty())
    }

    @Test fun aSnippetNeedsQuestionAndAnswerInRangeCountedInCharacters() = runBlocking {
        seed(); val s = store()
        s.snippets.open("n1")
        assertNotNull(s.snippets.save(mapOf("snippet.question" to FieldValue.Text("ab"))))
        assertNotNull(s.snippets.save(mapOf("snippet.answer" to FieldValue.Text("x".repeat(4001)))))
        assertNotNull(s.snippets.save(mapOf("snippet.answer" to FieldValue.Text("   "))))
        assertTrue(server.writes.isEmpty())
        assertNull("4000 two-byte characters are 8000 bytes: characters are counted", s.snippets.save(mapOf("snippet.answer" to FieldValue.Text("é".repeat(4000)))))
    }

    @Test fun editSendsOnlyChangedKeys() = runBlocking {
        seed(); val s = store()
        s.websites.open("w1")
        assertNull(s.websites.save(mapOf("name" to FieldValue.Text(" Help docs "), "enabled" to FieldValue.Flag(true), "website.max_pages" to FieldValue.Whole(100), "website.recrawl" to FieldValue.Pick("weekly"))))
        assertEquals("""{"name":"Help docs"}""", server.writes.last().substringAfter("PATCH w1 "))
        assertNull(s.websites.change("w1", mapOf("enabled" to FieldValue.Flag(false))))
        assertEquals("""{"enabled":false}""", server.writes.last().substringAfter("PATCH w1 "))
        assertNull(s.websites.change("w1", mapOf("website.url" to FieldValue.Text("https://docs.example.com/"))))
        assertEquals("""{"website":{"url":"https://docs.example.com/"}}""", server.writes.last().substringAfter("PATCH w1 "))
    }

    @Test fun aFileCanBeRenamedAndToggledButNotUploadedHere() = runBlocking {
        seed(); val s = store()
        s.files.open("f1")
        assertNull(s.files.save(mapOf("name" to FieldValue.Text("Guide v2"), "enabled" to FieldValue.Flag(false))))
        assertEquals("""{"name":"Guide v2","enabled":false}""", server.writes.last().substringAfter("PATCH f1 "))
        assertTrue("no create page for a file", AgentSpecs.filePage.create.isEmpty())
    }

    @Test fun syncUpdatesOnlyThatSourceAndWhileSyncingShowsTheFixedLine() = runBlocking {
        seed(); val s = store()
        assertNull(s.sync("website", "w1"))
        assertEquals("pending", server.sources.getValue("w1")["status"]!!.jsonPrimitive.content)
        assertEquals("pending", s.websites.state.value.items.first { it["id"]!!.jsonPrimitive.content == "w1" }["status"]!!.jsonPrimitive.content)
        assertEquals("the other source is untouched", "ready", s.websites.state.value.items.first { it["id"]!!.jsonPrimitive.content == "w2" }["status"]!!.jsonPrimitive.content)
        assertEquals(AgentText.KNOWLEDGE_SYNCING, s.sync("website", "w1"))
    }

    @Test fun aLimitAnswerShowsTheFixedLine() = runBlocking {
        seed(); val s = store()
        for (i in 1..46) server.seedSnippet("x$i")
        s.snippets.load()
        s.snippets.open(null)
        assertEquals(AgentText.KNOWLEDGE_LIMIT, s.snippets.save(defaults(AgentSpecs.snippetPage) + mapOf("snippet.question" to FieldValue.Text("One more?"), "snippet.answer" to FieldValue.Text("No."))))
    }

    @Test fun deleteAGoneSourceIsSuccessAndAFailedDeleteLeavesTheRow() = runBlocking {
        seed(); val s = store()
        server.failNext = 500 to "internal"
        assertNotNull(s.websites.delete("w1"))
        assertTrue(ids(s.websites).contains("w1"))
        server.sources.remove("w1")
        assertNull(s.websites.delete("w1"))
        assertFalse(ids(s.websites).contains("w1"))
    }

    // ---- documents ----

    @Test fun documentsAreReadPageByPage() = runBlocking {
        seed(); server.seedDocs("w1", 120); val s = store()
        s.docs.open("w1")
        assertEquals(50, s.docs.state.value.items.size)
        assertNotNull(s.docs.state.value.nextCursor)
        s.docs.more(); s.docs.more()
        assertEquals(120, s.docs.state.value.items.size)
        assertNull(s.docs.state.value.nextCursor)
        assertEquals(3, desk.requests("GET /v1/ai/knowledge/w1/docs").size)
    }

    @Test fun aFailedDocumentPageIsAnErrorAndTheEarlierRowsStay() = runBlocking {
        seed(); server.seedDocs("w1", 120); server.docsFailOnPage = 2; val s = store()
        s.docs.open("w1")
        s.docs.more()
        assertNotNull(s.docs.state.value.error)
        assertEquals("the first page is still there, not replaced by a short list", 50, s.docs.state.value.items.size)
        assertNotNull("the cursor is kept so it can be tried again", s.docs.state.value.nextCursor)
        server.docsFailOnPage = 0
        s.docs.more()
        assertNull(s.docs.state.value.error)
        assertEquals(100, s.docs.state.value.items.size)
    }

    @Test fun aFailedFirstPageIsAnErrorNotNoDocuments() = runBlocking {
        seed(); server.seedDocs("w1", 5); server.docsFailOnPage = 1; val s = store()
        s.docs.open("w1")
        assertNotNull(s.docs.state.value.error)
        assertTrue(s.docs.state.value.items.isEmpty())
        assertTrue(s.docs.state.value.loaded)
    }

    @Test fun aDocumentListOfSourceAIsNeverShownUnderSourceB() = runBlocking {
        seed(); server.seedDocs("w1", 3); server.seedDocs("w2", 2); val s = store()
        server.docsDelayMs = 300
        val a = CoroutineScope(Dispatchers.IO).async { s.docs.open("w1") }
        delay(100)
        server.docsDelayMs = 0
        s.docs.open("w2")
        a.await()
        assertEquals("w2", s.docs.state.value.sourceId)
        assertEquals(listOf("dw2-1", "dw2-2"), s.docs.state.value.items.map { it["id"]!!.jsonPrimitive.content })
    }

    @Test fun excludingADocumentLeavesTheRowOnlyOnSuccess() = runBlocking {
        seed(); server.seedDocs("w1", 3); val s = store()
        s.docs.open("w1")
        server.failNext = 500 to "internal"
        assertNotNull(s.docs.exclude("dw1-1"))
        assertEquals(3, s.docs.state.value.items.size)
        assertNull(s.docs.exclude("dw1-1"))
        assertEquals(2, s.docs.state.value.items.size)
        assertEquals("DELDOC w1 dw1-1", server.writes.last())
    }

    @Test fun anIdThatIsNotAnIdIsNeverPutInAPath() = runBlocking {
        seed(); val s = store()
        assertEquals(SettingsText.GONE, s.sync("website", "../x"))
        s.docs.open("w1"); assertEquals(SettingsText.GONE, s.docs.exclude("../x"))
        assertTrue(desk.requests("POST /v1/ai/knowledge/../x/sync").isEmpty())
    }

    // ---- everything else ----

    @Test fun anAiKnowledgeEventReloadsTheLists() = runBlocking {
        seed(); val s = store()
        server.seedWebsite("w3", "Third")
        s.handle(Desk.event("ai_knowledge.created"))
        desk.await { ids(s.websites).size == 3 }
        server.sources.remove("w3")
        s.handle(de.swovo.opendesk.core.realtime.RealtimeUpdate.Resync)
        desk.await { ids(s.websites).size == 2 }
    }

    @Test fun aViewerReadsButHasNoControlsAndNothingIsSent() = runBlocking {
        seed(); role = Role.Viewer
        val s = store()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.sync("website", "w1"))
        assertEquals(RefusalText.Write, s.websites.delete("w1"))
        s.websites.open("w1")
        assertEquals(RefusalText.Write, s.websites.save(mapOf("name" to FieldValue.Text("X"))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        seed(); val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.sync("website", "w1"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun theSourceAddressIsNeverRequestedByTheApp() {
        seed(); server.seedDocs("w1", 2); val s = store()
        runBlocking { s.docs.open("w1") }
        assertTrue("every request went to the API", desk.requests.all { it.url.encodedPath.startsWith("/v1/") })
        assertTrue(s.docs.state.value.items.isNotEmpty())
    }

    @Test fun aListThatFailedToLoadIsAnErrorRowNotNoSources() = runBlocking {
        seed()
        desk.on("GET /v1/ai/knowledge") { de.swovo.opendesk.core.net.json(500, """{"code":"internal","detail":"boom"}""") }
        val s = KnowledgeStore(desk.client, bound, gate(), scope)
        s.load()
        assertNotNull(s.websites.state.value.error)
        assertTrue(s.websites.state.value.loaded)
    }

    @Test fun tryAgainAfterAFailedFirstPageReadsTheFirstPageAgain() = runBlocking {
        seed(); server.seedDocs("w1", 120); server.docsFailOnPage = 1; val s = store()
        s.docs.open("w1")
        assertNotNull(s.docs.state.value.error)
        assertTrue(s.docs.state.value.items.isEmpty())
        assertNull("there is no cursor yet", s.docs.state.value.nextCursor)
        server.docsFailOnPage = 0
        val before = desk.requests("GET /v1/ai/knowledge/w1/docs").size
        s.docs.more()
        assertEquals("the retry sent a request", before + 1, desk.requests("GET /v1/ai/knowledge/w1/docs").size)
        assertNull(s.docs.state.value.error)
        assertEquals(50, s.docs.state.value.items.size)
        assertNotNull(s.docs.state.value.nextCursor)
    }

    @Test fun tryAgainWhileTheRetryRunsSendsNothingMore() = runBlocking {
        seed(); server.seedDocs("w1", 20); server.docsFailOnPage = 1; val s = store()
        s.docs.open("w1")
        server.docsFailOnPage = 0; server.docsDelayMs = 300
        val first = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { s.docs.more() }
        desk.await { desk.requests("GET /v1/ai/knowledge/w1/docs").size >= 2 }
        s.docs.more()
        first.await()
        assertEquals(2, desk.requests("GET /v1/ai/knowledge/w1/docs").size)
    }

    @Test fun aSecondLoadMoreWhileOneRunsSendsNothingMore() = runBlocking {
        seed(); server.seedDocs("w1", 120); val s = store()
        s.docs.open("w1")
        server.docsDelayMs = 300
        val first = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).async { s.docs.more() }
        desk.await { desk.requests("GET /v1/ai/knowledge/w1/docs").size >= 2 }
        s.docs.more()
        first.await()
        assertEquals("the open and one page, not two", 2, desk.requests("GET /v1/ai/knowledge/w1/docs").size)
        assertEquals(100, s.docs.state.value.items.size)
    }

    @Test fun aRefusedExcludeTakesTheControlsAwayLikeEveryOtherWrite() = runBlocking {
        seed(); server.seedDocs("w1", 3)
        val g = gate()
        val s = KnowledgeStore(desk.client, bound, g, scope).also { it.load() }
        s.docs.open("w1")
        assertTrue(g.offers(de.swovo.opendesk.core.settings.Capability.write(de.swovo.opendesk.core.settings.SettingsPage.Knowledge)))
        server.failNext = 403 to "forbidden"
        assertNotNull(s.docs.exclude("dw1-1"))
        assertFalse("a 403 removes the write controls", g.offers(de.swovo.opendesk.core.settings.Capability.write(de.swovo.opendesk.core.settings.SettingsPage.Knowledge)))
        assertEquals("the document stays", 3, s.docs.state.value.items.size)
    }

    @Test fun aFailedDocumentReadForAnEndedWorkspaceWritesNoError() = runBlocking {
        seed(); server.seedDocs("w1", 3); server.docsFailOnPage = 1; server.docsDelayMs = 300
        val s = store()
        val job = io.async { s.docs.open("w1") }
        desk.await { desk.requests("GET /v1/ai/knowledge/w1/docs").isNotEmpty() }
        workspace = null
        job.await()
        assertNull("nothing of an ended workspace is written", s.docs.state.value.error)
    }
}
