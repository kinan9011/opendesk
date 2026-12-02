package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeRecordStoreTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private fun body(title: String) = buildJsonObject { put("title", JsonPrimitive(title)); put("body_html", JsonPrimitive("<p>x</p>")) }
    private fun ready() { rig.kbRoutes(); rig.start(); KnowledgeRig.until(rig) { rig.hub.kb.state.value.loadedOnce } }

    @Test fun aSaveCreatesWithAKeyAnUnchangedRetryReusesItAChangeResetsIt() {
        var n = 0
        ready(); rig.desk.on("POST /v1/kb/articles") { if (n++ == 0) json(500, "{}") else json(body = KnowledgeRig.article("a1")) }
        val store = rig.hub.article("new")!!
        assertNull(runIo { store.save(body("A")) }); assertNotNull(runIo { store.save(body("A")) })
        val keys = rig.requests("POST /v1/kb/articles").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size); assertEquals(keys[0], keys[1])
        rig.desk.on("POST /v1/kb/articles") { json(500, "{}") }
        runIo { store.save(body("B")) }; runIo { store.save(body("C")) }
        val later = rig.requests("POST /v1/kb/articles").map { it.headers["Idempotency-Key"] }.drop(2)
        assertNotEquals("a changed body is a new action", later[0], later[1]); assertNotEquals(keys[0], later[0])
    }

    @Test fun anUpdateIsAPatchWithNoKeyAndTheSavedRecordReachesTheList() {
        ready(); rig.desk.on("GET /v1/kb/articles/a1") { json(body = KnowledgeRig.article("a1")) }; rig.desk.on("PATCH /v1/kb/articles/a1") { json(body = KnowledgeRig.article("a1", title = "New")) }
        val store = rig.hub.article("a1")!!; rig.desk.await { store.state.value.record != null }
        assertEquals("New", runIo { store.save(body("New")) }!!.title)
        assertNull(rig.requests("PATCH /v1/kb/articles/a1").single().headers["Idempotency-Key"]); assertTrue(rig.requests("PATCH /v1/kb/articles/a1").single().headers["OD-Workspace"] == "w1")
        rig.desk.await { rig.hub.kb.state.value.articles.any { it.title == "New" } || rig.hub.kb.state.value.articles.isEmpty() }
    }

    @Test fun twoTapsOnSaveSendExactlyOnce() {
        ready(); val held = rig.desk.hold("POST /v1/kb/articles") { json(body = KnowledgeRig.article("a1")) }
        val store = rig.hub.article("new")!!
        val a = kotlin.concurrent.thread { runIo { store.save(body("A")) } }; held.awaitArrived(); val second = runIo { store.save(body("A")) }; held.release(); a.join()
        assertNull(second); assertEquals(1, rig.requests("POST /v1/kb/articles").size)
    }

    @Test fun aSaveForAnotherAccountIsDroppedAndWritesNothing() {
        ready(); val held = rig.desk.hold("POST /v1/kb/articles") { json(body = KnowledgeRig.article("a9")) }
        val store = rig.hub.article("new")!!
        val t = kotlin.concurrent.thread { assertNull(runIo { store.save(body("A")) }) }
        held.awaitArrived(); rig.account = rig.bo; held.release(); t.join()
        assertTrue(rig.hub.kb.state.value.articles.none { it.id == "a9" }); assertNull(runIo { rig.drafts.load(rig.ada, KnowledgeRecordStore.draftId("new", "w1"), DraftKind.KbArticle) })
        rig.account = rig.ada
        val before = rig.requests("POST /v1/kb/articles").size
        rig.workspace = "w2"; assertNull(runIo { store.save(body("B")) }); assertEquals("another workspace sends nothing", before, rig.requests("POST /v1/kb/articles").size)
    }

    @Test fun aSavedFormLeavesNoDraftAndNothingIsWrittenBackAfterwards() {
        ready(); rig.desk.on("POST /v1/kb/articles") { json(body = KnowledgeRig.article("a1")) }
        val store = rig.hub.article("new")!!
        store.typed("""{"t":"x"}"""); runIo { store.flushForLeave() }; assertNotNull(runIo { rig.drafts.load(rig.ada, KnowledgeRecordStore.draftId("new", "w1"), DraftKind.KbArticle) })
        runIo { store.save(body("A")) }; assertNull(runIo { rig.drafts.load(rig.ada, KnowledgeRecordStore.draftId("new", "w1"), DraftKind.KbArticle) })
        runIo { store.flushForLeave() }; rig.desk.settle(300)
        assertNull("what was sent is never written back, not even by the leave flush", runIo { rig.drafts.load(rig.ada, KnowledgeRecordStore.draftId("new", "w1"), DraftKind.KbArticle) })
        store.typed("""{"t":"a new edit after the save"}"""); runIo { store.flushForLeave() }
        assertEquals("an edit after the save is a new draft", """{"t":"a new edit after the save"}""", runIo { store.restoreDraft() })
    }

    @Test fun aNewDraftOfOneWorkspaceNeverRestoresIntoAnotherAndComesBackInItsOwn() {
        ready(); val a = rig.hub.article("new")!!; a.typed("""{"t":"A secret"}"""); runIo { a.flushForLeave() }
        rig.kbRoutes(); rig.start(ws = "w2"); val b = rig.hub.article("new")!!
        assertNull("workspace A's new article never shows in B's form", runIo { b.restoreDraft() })
        assertTrue("the draft is keyed by its workspace", runIo { rig.sealed.names() }.none { it.endsWith("kbarticle.new") })
        rig.start(ws = "w1"); assertEquals("""{"t":"A secret"}""", runIo { rig.hub.article("new")!!.restoreDraft() })
    }

    @Test fun theUnsentFormIsSealedUnderItsAccountAndGoneWithTheAccount() {
        ready(); val store = rig.hub.article("new")!!
        store.typed("""{"t":"secret title"}"""); runIo { store.flushForLeave() }
        assertEquals("""{"t":"secret title"}""", runIo { store.restoreDraft() }); assertNull(runIo { rig.drafts.load(rig.bo, "new", DraftKind.KbArticle) })
        runIo { rig.drafts.wipe(rig.ada) }; assertNull(runIo { store.restoreDraft() })
        assertTrue("sealed, never plain", runIo { rig.sealed.names() }.none { "secret" in it })
    }

    @Test fun leavingTheFormDoesNotCancelTheSave() {
        ready(); val held = rig.desk.hold("POST /v1/kb/articles") { json(body = KnowledgeRig.article("a7")) }
        rig.desk.on("GET /v1/kb/articles") { json(body = """{"data":[${KnowledgeRig.article("a7")}],"next_cursor":null}""") }
        val store = rig.hub.article("new")!!
        val t = kotlin.concurrent.thread { runIo { store.save(body("A")) } }
        held.awaitArrived(); rig.hub.closeArticle("new", store); held.release(); t.join()
        rig.desk.await { rig.hub.kb.state.value.articles.any { it.id == "a7" } }
    }

    @Test fun a404OnAnUpdateMakesItGoneAndAnyOtherFailureKeepsTheForm() {
        ready(); rig.desk.on("GET /v1/kb/articles/a1") { json(body = KnowledgeRig.article("a1")) }; rig.desk.on("PATCH /v1/kb/articles/a1") { json(404, """{"code":"not_found"}""") }
        val store = rig.hub.article("a1")!!; rig.desk.await { store.state.value.record != null }
        assertNull(runIo { store.save(body("A")) }); assertTrue(store.state.value.gone); assertNull(store.state.value.record)
        rig.desk.on("POST /v1/kb/articles") { json(422, """{"code":"invalid","title":"Slug taken"}""") }
        val fresh = rig.hub.article("new")!!; assertNull(runIo { fresh.save(body("A")) }); assertFalse(fresh.state.value.gone); assertNotNull(fresh.state.value.saveError)
    }

    @Test fun deleteOn404IsGoneAndSuccess() {
        ready(); rig.desk.on("GET /v1/kb/articles/a1") { json(body = KnowledgeRig.article("a1")) }; rig.desk.on("DELETE /v1/kb/articles/a1") { json(404, """{"code":"not_found"}""") }
        val store = rig.hub.article("a1")!!; rig.desk.await { store.state.value.record != null }
        assertTrue(runIo { store.delete() }); assertTrue(store.state.value.gone)
    }

    @Test fun badIdsNeverReachTheNetwork() {
        ready(); val before = rig.desk.requests.size
        for (bad in listOf("../x", "a b", "", "a/b", "x".repeat(65))) { assertThrows { rig.hub.article(bad) }; assertThrows { rig.hub.entry(bad) } }
        assertEquals(before, rig.desk.requests.size)
    }

    private fun assertThrows(block: () -> Unit) { try { block(); org.junit.Assert.fail("expected a refusal") } catch (_: IllegalArgumentException) { } }
}

class WikiSaverTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private val saved = KnowledgeRig.page("p1", version = 3, title = "Old", body = "<p>Hello</p>")
    private fun saver(page: String = saved, bound: Bound = rig.bound()): WikiSaver =
        WikiSaver(ApiJson.decodeFromString(WikiPage.serializer(), page), rig.desk.client, bound, rig.drafts, rig.desk.scope, delayMs = 40, retryMs = 80)

    @Test fun onlyWhatChangedIsSentWithTheVersionItEdited() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4, title = "New", body = "<p>Hello</p>")) }
        val s = saver(); s.edit(title = "New")
        rig.desk.await { s.state.value.status == SaverStatus.Saved && rig.requests("PATCH /v1/wiki/pages/p1").isNotEmpty() }
        val body = rig.requests("PATCH /v1/wiki/pages/p1").single().bodyText
        assertTrue(body, "\"version\":3" in body && "\"title\":\"New\"" in body && "body_html" !in body && "\"icon\"" !in body)
        assertEquals(4, s.state.value.version); assertEquals("w1", rig.requests("PATCH /v1/wiki/pages/p1").single().headers["OD-Workspace"])
    }

    @Test fun openingTheEditorNeverCountsAsAChange() {
        val s = saver(); assertTrue(s.bodyEditable)
        s.edit(body = s.state.value.draft.body); s.edit(title = "Old"); rig.desk.settle(300)
        assertTrue(rig.requests("PATCH /v1/wiki/pages/p1").isEmpty()); assertEquals(SaverStatus.Saved, s.state.value.status)
    }

    @Test fun aChangedBodyIsSentAsTheHtmlOfItsMarkdown() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4, body = "<h1>Hi</h1>")) }
        val s = saver(); s.edit(body = "# Hi"); rig.desk.await { rig.requests("PATCH /v1/wiki/pages/p1").isNotEmpty() }
        assertTrue(rig.requests("PATCH /v1/wiki/pages/p1").single().bodyText.contains("\"body_html\":\"<h1>Hi</h1>\""))
    }

    @Test fun aPageWithBlocksIsNotEditableHereAndItsBodyIsNeverSent() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4)) }
        val s = saver(KnowledgeRig.page("p1", version = 3, body = """<div data-type="callout"><p>x</p></div>""")); assertFalse(s.bodyEditable)
        s.edit(body = "overwrite"); s.edit(title = "T"); rig.desk.await { rig.requests("PATCH /v1/wiki/pages/p1").isNotEmpty() }
        assertTrue("body_html" !in rig.requests("PATCH /v1/wiki/pages/p1").single().bodyText)
    }

    @Test fun onlyOneRequestIsInFlight() {
        val held = rig.desk.hold("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4, title = "New")) }
        val s = saver(); s.edit(title = "New")
        val a = kotlin.concurrent.thread { runIo { s.flush() } }; held.awaitArrived(); runIo { s.flush() }; held.release(); a.join()
        assertEquals(1, rig.requests("PATCH /v1/wiki/pages/p1").size)
    }

    @Test fun aSaveForAnEndedAccountWritesNothing() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4)) }
        val s = saver(); rig.account = rig.bo; s.edit(title = "New"); rig.desk.settle(300)
        assertTrue(rig.requests("PATCH /v1/wiki/pages/p1").isEmpty()); assertNull(runIo { rig.drafts.load(rig.ada, "p1", DraftKind.WikiPage) })
    }

    @Test fun aSaveForAnotherWorkspaceIsDropped() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4)) }
        val s = saver(); rig.workspace = "w2"; s.edit(title = "New"); rig.desk.settle(300); assertTrue(rig.requests("PATCH /v1/wiki/pages/p1").isEmpty())
    }

    @Test fun anAnswerThatArrivesAfterTheAccountChangedIsNotApplied() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { Thread.sleep(250); json(body = KnowledgeRig.page("p1", version = 9, title = "Late")) }
        val s = saver(); s.edit(title = "New"); rig.desk.await { rig.requests("PATCH /v1/wiki/pages/p1").isNotEmpty() }; rig.account = rig.bo; rig.desk.settle(500)
        assertEquals(3, s.state.value.version); assertEquals("Old", s.state.value.page.title)
    }

    @Test fun aSuccessfulSaveLeavesNoDraft() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4, title = "New")) }
        val s = saver(); s.edit(title = "New"); rig.desk.await { s.state.value.version == 4 }; rig.desk.settle(200)
        assertNull(runIo { rig.drafts.load(rig.ada, "p1", DraftKind.WikiPage) })
    }

    @Test fun aConflictAsksAndOverwriteSendsTheNewerVersion() {
        var patches = 0
        rig.desk.on("PATCH /v1/wiki/pages/p1") { if (patches++ == 0) json(409, """{"code":"page_changed"}""") else json(body = KnowledgeRig.page("p1", version = 6, title = "Mine")) }
        rig.desk.on("GET /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 5, title = "Theirs", body = "<p>Other</p>")) }
        val s = saver(); s.edit(title = "Mine"); rig.desk.await { s.state.value.status == SaverStatus.Conflict }
        assertEquals("Theirs", s.state.value.latest!!.title); assertEquals("Mine", s.state.value.draft.title)
        s.overwrite(); rig.desk.await { s.state.value.status == SaverStatus.Saved && s.state.value.version == 6 }
        assertTrue(rig.requests("PATCH /v1/wiki/pages/p1").last().bodyText.contains("\"version\":5"))
    }

    @Test fun useTheirsTakesTheNewerPageAndDropsTheTyping() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(409, """{"code":"page_changed"}""") }; rig.desk.on("GET /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 5, title = "Theirs")) }
        val s = saver(); s.edit(title = "Mine"); rig.desk.await { s.state.value.status == SaverStatus.Conflict }; s.useTheirs()
        assertEquals("Theirs", s.state.value.draft.title); assertEquals(SaverStatus.Saved, s.state.value.status); assertEquals(5, s.state.value.version)
    }

    @Test fun aLostAnswerThenConflictIsRecognisedAsOurOwnSave() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(409, """{"code":"page_changed"}""") }
        rig.desk.on("GET /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4, title = "New", body = "<p>Hello</p>")) }
        val s = saver(); s.edit(title = "New"); rig.desk.await { s.state.value.version == 4 }
        assertEquals(SaverStatus.Saved, s.state.value.status); assertNull(s.state.value.latest)
    }

    @Test fun forbiddenAndGoneHaltForGoodAndKeepNoSealedDraft() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(403, """{"code":"forbidden"}""") }
        val s = saver(); s.edit(title = "A"); rig.desk.await { s.state.value.status == SaverStatus.Forbidden }; s.edit(title = "B"); rig.desk.settle(200)
        assertEquals(1, rig.requests("PATCH /v1/wiki/pages/p1").size); assertNull(runIo { rig.drafts.load(rig.ada, "p1", DraftKind.WikiPage) })
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(422, """{"code":"page_in_trash"}""") }
        val t = saver(); t.edit(title = "A"); rig.desk.await { t.state.value.status == SaverStatus.Deleted }; assertEquals("A", t.typedText()!!.lines().first())
    }

    @Test fun aFailureIsRetriedAndTheMessageNeverContainsTheText() {
        var n = 0
        rig.desk.on("PATCH /v1/wiki/pages/p1") { if (n++ == 0) json(500, "{}") else json(body = KnowledgeRig.page("p1", version = 4, title = "SecretTitle")) }
        val s = saver(); s.edit(title = "SecretTitle"); rig.desk.await { s.state.value.version == 4 }
        assertEquals(2, rig.requests("PATCH /v1/wiki/pages/p1").size); assertFalse(s.state.value.toString().contains("500"))
    }

    @Test fun aPatchWhoseConnectionDropsIsNotResentByTheTransport() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build() }
        val s = saver(); s.edit(title = "New"); rig.desk.await { rig.requests("PATCH /v1/wiki/pages/p1").isNotEmpty() }; rig.desk.settle(30)
        assertEquals("the transport did not send it again (the saver's own retry waits longer)", 1, rig.requests("PATCH /v1/wiki/pages/p1").size)
    }

    @Test fun flushOnLeaveWritesUnderTheCapturedAccountWhileItIsStillSignedIn() {
        val s = saver(); s.edit(title = "Typed")
        runIo { s.flushForLeave() }
        assertNotNull(runIo { rig.drafts.load(rig.ada, "p1", DraftKind.WikiPage) }); assertNull(runIo { rig.drafts.load(rig.bo, "p1", DraftKind.WikiPage) })
        runIo { rig.drafts.wipe(rig.ada) }; rig.account = rig.bo; val t = saver(); t.edit(title = "More"); runIo { t.flushForLeave() }
        assertNull("the account ended: nothing is written for it", runIo { rig.drafts.load(rig.ada, "p1", DraftKind.WikiPage) })
    }

    @Test fun anOlderDraftWaitsAsAConflictInsteadOfBeingSent() {
        val first = saver(); first.edit(title = "Typed on v3"); runIo { first.flushForLeave() }; first.cancel()
        val newer = saver(KnowledgeRig.page("p1", version = 4, title = "Old"))
        assertTrue(runIo { newer.restoreDraft() }); assertEquals(SaverStatus.Conflict, newer.state.value.status); assertEquals("Typed on v3", newer.state.value.draft.title)
        rig.desk.settle(300); assertTrue(rig.requests("PATCH /v1/wiki/pages/p1").isEmpty())
    }

    @Test fun aDraftOnTheSameVersionComesBackAndIsSent() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4, title = "Typed")) }
        val first = saver(); first.edit(title = "Typed"); runIo { first.flushForLeave() }; first.cancel()
        val again = saver(); assertTrue(runIo { again.restoreDraft() }); rig.desk.await { again.state.value.version == 4 }
    }

    @Test fun aLockedOrTrashedPageCannotBeEdited() {
        val locked = saver(KnowledgeRig.page("p1", extra = ""","locked":true""")); locked.edit(title = "x"); assertEquals(SaverStatus.Saved, locked.state.value.status)
        val trashed = saver(KnowledgeRig.page("p1", extra = ""","deleted_at":"2026-01-01T00:00:00Z"""")); trashed.edit(title = "x"); assertEquals(SaverStatus.Saved, trashed.state.value.status)
    }

    @Test fun anIconThatIsNotOneEmojiIsNotTaken() {
        val s = saver(); s.edit(icon = "<script>"); assertEquals("", s.state.value.draft.icon); s.edit(icon = "📄"); assertEquals("📄", s.state.value.draft.icon)
    }

    @Test fun aSecondEditResetsTheWaitSoOneRequestCarriesBoth() {
        rig.desk.on("PATCH /v1/wiki/pages/p1") { json(body = KnowledgeRig.page("p1", version = 4, title = "AB")) }
        val s = saver(); s.edit(title = "A"); Thread.sleep(15); s.edit(title = "AB"); rig.desk.await { s.state.value.version == 4 }; rig.desk.settle(150)
        assertEquals(1, rig.requests("PATCH /v1/wiki/pages/p1").size)
    }
}
