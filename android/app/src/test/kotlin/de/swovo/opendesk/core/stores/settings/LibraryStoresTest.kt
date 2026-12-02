package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.SavedReplyItem
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.ShortcutKeys
import de.swovo.opendesk.core.storage.SealedStore
import de.swovo.opendesk.core.stores.Draft
import de.swovo.opendesk.core.stores.DraftKind
import de.swovo.opendesk.core.stores.DraftStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutKeysTest {
    @Test fun table() {
        for (ok in listOf("j", "mod+k", "shift+s", "g i", "mod+shift+enter", "arrowdown", "f5", "/", "#", "alt+shift+x", "shift+;", "shift+enter", "?")) assertTrue(ok, ShortcutKeys.valid(ok))
        for (bad in listOf("", " ", "J", "shift+#", "shift+mod+k", "mod+k x", "g i j", "mod+", "foo", "mod+shift", "ctrl+k", "g  i", "x".repeat(100), "a b\u0000", "mod+mod+k", "shift+shift+k")) assertFalse("refused: $bad", ShortcutKeys.valid(bad))
    }

    @Test fun adversarialInputStaysFast() {
        val start = System.nanoTime()
        repeat(2000) { ShortcutKeys.valid("mod+".repeat(40) + "k") }
        assertTrue(System.nanoTime() - start < 1_000_000_000L)
    }
}

class SavedRepliesStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private lateinit var f: SessionFixture
    private val gate = Gate { Role.Agent }

    private fun drafts(): DraftStore {
        val dir = java.nio.file.Files.createTempDirectory("sr").toFile()
        f = runBlocking { SessionFixture.start(dir) }
        return DraftStore(f.sealed)
    }

    private fun store(drafts: DraftStore = drafts(), debounce: Long = 10) = SavedRepliesStore(desk.client, bound, gate, drafts, scope, debounce)
    private val list = """{"data":[{"id":"r2","title":"b reply","shortcut":"b","body_html":"<p>Hi</p>"},{"id":"r1","title":"A reply","shortcut":"a","body_html":"<p><b>Rich</b> text</p>"},{"id":"../x","title":"bad"}],"next_cursor":null}"""

    @Test fun theListIsSortedByTitleAndDropsBadIds() = runBlocking {
        desk.on("GET /v1/saved-replies") { json(body = list) }
        val s = store(); s.load()
        assertEquals(listOf("r1", "r2"), s.state.value.replies.map { it.id })
    }

    @Test fun everyReplyIsReadThroughItsCursor() = runBlocking {
        desk.on("GET /v1/saved-replies") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"id":"r1","title":"A","body_html":"<p>a</p>"}],"next_cursor":"c2"}""")
            else json(body = """{"data":[{"id":"r2","title":"B","body_html":"<p>b</p>"}],"next_cursor":null}""")
        }
        val s = store(); s.load()
        assertEquals(listOf("r1", "r2"), s.state.value.replies.map { it.id })
    }

    @Test fun theShortcutRuleIsTheServers() {
        assertNull(ReplyDraft("t", "/Hello_1", "b").shortcutProblem)
        assertEquals("hello_1", ReplyDraft("t", "/Hello_1", "b").cleanShortcut)
        assertEquals("Use letters, numbers, dashes and underscores.", ReplyDraft("t", "a b", "b").shortcutProblem)
        assertEquals("Keep the shortcut to 32 characters.", ReplyDraft("t", "a".repeat(33), "b").shortcutProblem)
        assertFalse(ReplyDraft("", "", "b").valid); assertFalse(ReplyDraft("t", "", " ").valid); assertTrue(ReplyDraft("t", "", "b").valid)
    }

    @Test fun anUnchangedBodyIsNeverSentSoRichTextSurvives() = runBlocking {
        desk.on("GET /v1/saved-replies") { json(body = list) }
        desk.on("PATCH /v1/saved-replies/r1") { json(body = """{"id":"r1","title":"Renamed","shortcut":"a","body_html":"<p><b>Rich</b> text</p>"}""") }
        val s = store(); s.load()
        val r = s.state.value.replies.first { it.id == "r1" }
        assertNull(s.save(ReplyDraft.of(r).copy(title = "Renamed"), r))
        assertEquals(setOf("title"), bodyOf("PATCH /v1/saved-replies/r1").keys)
    }

    @Test fun aChangedBodyIsSentAsEscapedHtml() = runBlocking {
        desk.on("GET /v1/saved-replies") { json(body = list) }
        desk.on("PATCH /v1/saved-replies/r2") { json(body = """{"id":"r2","title":"b reply","shortcut":"b","body_html":"x"}""") }
        val s = store(); s.load()
        val r = s.state.value.replies.first { it.id == "r2" }
        assertNull(s.save(ReplyDraft.of(r).copy(body = "a <b>x</b>"), r))
        assertEquals("<p>a &lt;b&gt;x&lt;/b&gt;</p>", bodyOf("PATCH /v1/saved-replies/r2")["body_html"]!!.jsonPrimitive.content)
    }

    @Test fun nothingChangedSendsNothing() = runBlocking {
        desk.on("GET /v1/saved-replies") { json(body = list) }
        val s = store(); s.load()
        val r = s.state.value.replies.first { it.id == "r2" }
        assertNull(s.save(ReplyDraft.of(r), r))
        assertTrue(desk.requests("PATCH /v1/saved-replies/r2").isEmpty())
    }

    @Test fun aCreateCarriesOneKeyAndARetryOfTheSameBodyReusesIt() = runBlocking {
        var n = 0
        desk.on("POST /v1/saved-replies") { if (n++ == 0) json(500, """{"detail":"down"}""") else json(201, """{"id":"r9","title":"New","shortcut":"n","body_html":"<p>Hi</p>"}""") }
        val s = store()
        assertEquals("down", s.save(ReplyDraft("New", "n", "Hi"), null))
        assertNull(s.save(ReplyDraft("New", "n", "Hi"), null))
        val keys = desk.requests("POST /v1/saved-replies").map { it.headers["Idempotency-Key"] }
        assertNotNull(keys[0]); assertEquals(keys[0], keys[1])
        assertEquals(listOf("r9"), s.state.value.replies.map { it.id })
        assertNull(s.save(ReplyDraft("Other", "o", "Hi"), null)) // a new action after a success: a new key
        assertNotEquals(keys[1], desk.requests("POST /v1/saved-replies").last().headers["Idempotency-Key"])
    }

    @Test fun aChangedBodyGetsANewKey() = runBlocking {
        desk.on("POST /v1/saved-replies") { json(500, """{"detail":"down"}""") }
        val s = store()
        s.save(ReplyDraft("New", "n", "Hi"), null); s.save(ReplyDraft("New", "n", "Hi there"), null)
        val keys = desk.requests("POST /v1/saved-replies").map { it.headers["Idempotency-Key"] }
        assertNotEquals(keys[0], keys[1])
    }

    @Test fun aViewerOrARefusedWriteIsNotSent() = runBlocking {
        val viewerGate = Gate { Role.Viewer }
        val s = SavedRepliesStore(desk.client, bound, viewerGate, drafts(), scope)
        assertEquals(RefusalText.Write, s.save(ReplyDraft("t", "", "b"), null))
        assertEquals(RefusalText.Write, s.delete("r1"))
        assertTrue(desk.requests("POST /v1/saved-replies").isEmpty())
        desk.on("POST /v1/saved-replies") { json(403, """{"code":"forbidden","detail":"nope"}""") }
        val s2 = store(); s2.save(ReplyDraft("t", "", "b"), null)
        assertFalse("a 403 removes the control", gate.offers(s2.capability))
    }

    @Test fun aDeleteThatIsAlreadyDoneIsSuccessAndTheRowGoes() = runBlocking {
        desk.on("GET /v1/saved-replies") { json(body = list) }
        desk.on("DELETE /v1/saved-replies/r1") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertNull(s.delete("r1"))
        assertEquals(listOf("r2"), s.state.value.replies.map { it.id })
    }

    @Test fun aGoneReplyHaltsItsSaverAndClearsTheDraft() = runBlocking {
        desk.on("GET /v1/saved-replies") { json(body = list) }
        desk.on("PATCH /v1/saved-replies/r1") { json(404, """{"code":"not_found"}""") }
        val d = drafts(); val s = store(d); s.load()
        s.keepText("r1", "typed"); delay(100)
        assertEquals("typed", s.savedText("r1"))
        val r = s.state.value.replies.first { it.id == "r1" }
        assertEquals(SettingsText.GONE, s.save(ReplyDraft.of(r).copy(title = "x"), r))
        assertNull("the sealed draft went with it", s.savedText("r1"))
        assertEquals(listOf("r2"), s.state.value.replies.map { it.id })
    }

    @Test fun aSavedFormLeavesNoDraftAndNothingIsWrittenBack() = runBlocking {
        desk.on("POST /v1/saved-replies") { json(201, """{"id":"r9","title":"T","shortcut":"","body_html":"<p>Hi</p>"}""") }
        val d = drafts(); val s = store(d, debounce = 400)
        s.keepText(null, "Hi"); assertNull(s.save(ReplyDraft("T", "", "Hi"), null))
        delay(700)
        assertNull("the debounced keep did not write a sent form back", s.savedText(null))
    }

    @Test fun theSealedKeyHasTheModeTheTargetAndTheWorkspace() {
        val a = SettingsDrafts.id("sr", "create", null, "w1")
        assertNotEquals(a, SettingsDrafts.id("sr", "create", null, "w2"))
        assertNotEquals(a, SettingsDrafts.id("sr", "edit", null, "w1"))
        assertNotEquals(SettingsDrafts.id("sr", "edit", "r1", "w1"), SettingsDrafts.id("sr", "edit", "r2", "w1"))
        assertTrue(de.swovo.opendesk.core.support.Ids.ok(a))
    }

    @Test fun aDraftNeverRestoresInAnotherWorkspace() = runBlocking {
        val d = drafts(); val s = store(d)
        s.keepText(null, "typed in w1"); delay(100)
        assertEquals("typed in w1", s.savedText(null))
        val other = SavedRepliesStore(desk.client, de.swovo.opendesk.core.stores.Bound(owner, "w2", { active }, { "w2" }), gate, d, scope, 10)
        assertNull(other.savedText(null))
    }

    @Test fun aSaveForAnEndedAccountWritesNothing() = runBlocking {
        val d = drafts(); val s = store(d)
        s.keepText(null, "typed"); active = null; delay(100)
        assertNull("nothing sealed under an ended account", s.savedText(null))
        desk.on("POST /v1/saved-replies") { json(201, "{}") }
        assertEquals(SettingsText.ENDED, s.save(ReplyDraft("T", "", "Hi"), null))
        assertTrue(desk.requests("POST /v1/saved-replies").isEmpty())
    }
}

class ViewsStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val admin = Gate { Role.Admin }
    private val agent = Gate { Role.Agent }
    private val list = """{"data":[{"id":"v1","name":"Mine","position":0,"filters":{"status":["open"],"tag":"vip"}},{"id":"v2","name":"Shared","shared":true,"position":1,"section":"Team"},{"id":"v3","name":"Third","position":2}],"next_cursor":null}"""
    private fun store(g: Gate = admin) = ViewsStore(desk.client, bound, g, scope) { Role.Admin }

    @Test fun anAgentEditsOnlyThePersonalOnesAndAnAdminAll() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        val s = store(agent); s.load()
        assertTrue(s.canEdit(s.state.value.views.first { it.id == "v1" }))
        assertFalse(s.canEdit(s.state.value.views.first { it.id == "v2" }))
        assertTrue(store(admin).canEdit(SavedView("v2", shared = true)))
    }

    @Test fun aSaveSendsOnlyWhatChangedAndNeverTheFilters() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        desk.on("PATCH /v1/views/v1") { json(body = """{"id":"v1","name":"Renamed","position":0}""") }
        val s = store(); s.load()
        val v = s.state.value.views.first { it.id == "v1" }
        assertNull(s.save(v, ViewEdit("Renamed", Audience.Personal, null, "")))
        assertEquals(setOf("name"), bodyOf("PATCH /v1/views/v1").keys)
        assertNull("no change, nothing sent", s.save(v, ViewEdit("Mine", Audience.Personal, null, "")))
        assertEquals(1, desk.requests("PATCH /v1/views/v1").size)
    }

    @Test fun aTeamViewIsTheTeamsAndSectionsClearWithNull() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        desk.on("PATCH /v1/views/v2") { json(body = """{"id":"v2","name":"Shared","position":1}""") }
        val s = store(); s.load()
        val v2 = s.state.value.views.first { it.id == "v2" }
        assertNull(s.save(v2, ViewEdit("Shared", Audience.Team, "t1", "Team")))
        val body = bodyOf("PATCH /v1/views/v2")
        assertEquals("false", body["shared"]!!.jsonPrimitive.content)
        assertEquals("t1", body["team_id"]!!.jsonPrimitive.content)
        assertNull(s.save(v2, ViewEdit("Shared", Audience.Everyone, null, "")))
        assertEquals(JsonNull, bodyOf("PATCH /v1/views/v2")["section"])
    }

    @Test fun audienceChangesMatchTheServersRules() = runBlocking {
        // views.go: `shared` counts only when no team_id is sent; a team view is sent shared:false with its team_id; leaving a team is an empty team_id plus the shared it becomes.
        val rules = """{"data":[{"id":"v1","name":"Mine","position":0},{"id":"v2","name":"All","shared":true,"position":1},{"id":"v4","name":"Team","team_id":"t1","position":2}],"next_cursor":null}"""
        desk.on("GET /v1/views") { json(body = rules) }
        for (id in listOf("v1", "v2", "v4")) desk.on("PATCH /v1/views/$id") { json(body = """{"id":"$id","name":"n","position":0}""") }
        val s = store(); s.load()
        fun view(id: String) = s.state.value.views.first { it.id == id }
        fun golden(id: String, audience: Audience, teamId: String?, expected: String) = runBlocking {
            s.load() // every case starts from the server's own copy
            assertNull(s.save(view(id), ViewEdit(view(id).name, audience, teamId, "")))
            assertEquals("$id to $audience", Json.parseToJsonElement(expected), bodyOf("PATCH /v1/views/$id"))
        }
        golden("v1", Audience.Everyone, null, """{"shared":true}""")
        golden("v2", Audience.Personal, null, """{"shared":false}""")
        golden("v1", Audience.Team, "t1", """{"team_id":"t1","shared":false}""")
        golden("v4", Audience.Personal, null, """{"team_id":"","shared":false}""")
        golden("v4", Audience.Everyone, null, """{"team_id":"","shared":true}""")
        golden("v4", Audience.Team, "t2", """{"team_id":"t2","shared":false}""")
    }

    @Test fun aMoveRenumbersFromServerPositionsThatAreNotTheListIndices() = runBlocking {
        // The server keeps the position of a view that is not sent: positions 3, 4, 5 with two views written as 1 and 2 would collide with the third.
        val server = mutableMapOf("v1" to 3, "v2" to 4, "v3" to 5)
        desk.on("GET /v1/views") { json(body = """{"data":[{"id":"v1","name":"A","position":3},{"id":"v2","name":"B","position":4},{"id":"v3","name":"C","position":5}],"next_cursor":null}""") }
        for (id in server.keys) desk.on("PATCH /v1/views/$id") { r -> server[id] = Json.parseToJsonElement(r.bodyText).jsonObject["position"]!!.jsonPrimitive.content.toInt(); json(body = """{"id":"$id","name":"n"}""") }
        val s = store(); s.load()
        assertNull(s.move("v3", up = true))
        assertEquals(listOf("v1", "v3", "v2"), s.state.value.views.map { it.id })
        assertEquals("the server holds one distinct position per view, in the shown order", mapOf("v1" to 0, "v3" to 1, "v2" to 2), server.toMap())
        assertEquals(listOf(0, 1, 2), s.state.value.views.map { it.position })
    }

    @Test fun badFormsNeverReachTheNetwork() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        val s = store(); s.load(); val v = s.state.value.views.first()
        assertEquals("Give the view a name.", s.save(v, ViewEdit(" ", Audience.Personal, null, "")))
        assertEquals("Pick a team.", s.save(v, ViewEdit("x", Audience.Team, null, "")))
        assertNotNull(s.save(v, ViewEdit("x", Audience.Personal, null, "<b>")))
        assertTrue(desk.requests("PATCH /v1/views/v1").isEmpty())
    }

    @Test fun anAgentCannotShare() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        val s = store(agent); s.load(); val v = s.state.value.views.first { it.id == "v1" }
        assertEquals(RefusalText.Write, s.save(v, ViewEdit("Mine", Audience.Everyone, null, "")))
    }

    @Test fun aCopyCarriesTheFiltersAsTheServerSentThemAndIsPersonalForAnAgent() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        desk.on("POST /v1/views") { json(201, """{"id":"v9","name":"Mine (copy)","position":1}""") }
        val s = store(agent); s.load()
        assertNull(s.copy(s.state.value.views.first { it.id == "v2" }))
        val body = bodyOf("POST /v1/views")
        assertEquals("Shared (copy)", body["name"]!!.jsonPrimitive.content)
        assertEquals("false", body["shared"]!!.jsonPrimitive.content)
        assertNull(body["team_id"])
        assertNotNull(desk.requests("POST /v1/views").single().headers["Idempotency-Key"])
        assertTrue(s.state.value.views.any { it.id == "v9" })
        s.copy(s.state.value.views.first { it.id == "v1" })
        assertEquals("vip", bodyOf("POST /v1/views")["filters"]!!.jsonObject["tag"]!!.jsonPrimitive.content)
    }

    @Test fun aDeleteOf404IsSuccess() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        desk.on("DELETE /v1/views/v3") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertNull(s.delete(s.state.value.views.first { it.id == "v3" }))
        assertEquals(listOf("v1", "v2"), s.state.value.views.map { it.id })
    }

    /** A server that keeps the positions it was given: GET answers what the accepted PATCHes left, and [failing] ids answer 500. */
    private fun viewServer(positions: Map<String, Int>, shared: Set<String> = emptySet(), failing: MutableSet<String> = mutableSetOf()): MutableMap<String, Int> {
        val server = positions.toMutableMap()
        desk.on("GET /v1/views") { json(body = """{"data":[${server.entries.sortedBy { it.value }.joinToString(",") { """{"id":"${it.key}","name":"${it.key}","position":${it.value}${if (it.key in shared) ""","shared":true""" else ""}}""" }}],"next_cursor":null}""") }
        for (id in positions.keys) desk.on("PATCH /v1/views/$id") { r ->
            if (id in failing) json(500, """{"detail":"down"}""")
            else { server[id] = Json.parseToJsonElement(r.bodyText).jsonObject["position"]!!.jsonPrimitive.content.toInt(); json(body = """{"id":"$id","name":"n"}""") }
        }
        return server
    }

    @Test fun aMoveSwapsTwoViewsAndARefusedOneShowsWhatTheServerHas() = runBlocking {
        val failing = mutableSetOf<String>()
        val server = viewServer(mapOf("v1" to 0, "v2" to 1, "v3" to 2), failing = failing)
        val s = store(); s.load()
        assertNull(s.move("v3", up = true))
        assertEquals(listOf("v1", "v3", "v2"), s.state.value.views.map { it.id })
        failing += "v3"
        assertEquals("down", s.move("v3", up = true))
        assertEquals("nothing was accepted: what is shown is what the server has", listOf("v1", "v3", "v2"), s.state.value.views.map { it.id })
        assertEquals(server.entries.sortedBy { it.value }.map { it.key }, s.state.value.views.map { it.id })
    }

    @Test fun aPartialFailureShowsOnlyWhatTheServerAcceptedAndReadsTheListAgain() = runBlocking {
        val failing = mutableSetOf("v2")
        val server = viewServer(mapOf("v1" to 0, "v2" to 1, "v3" to 2), failing = failing)
        val s = store(); s.load()
        val reads = desk.requests("GET /v1/views").size
        // v3 and v2 change places: v3 is saved first, v2 is refused.
        assertNotNull(s.move("v3", up = true))
        assertTrue("the list was read again", desk.requests("GET /v1/views").size > reads)
        assertEquals("v3 took its new place, v2 did not move", mapOf("v1" to 0, "v2" to 1, "v3" to 1), server.toMap())
        assertEquals("what is shown is what the server has", listOf("v1", "v2", "v3"), s.state.value.views.map { it.id })
        assertEquals(listOf(0, 1, 1), s.state.value.views.map { it.position })
    }

    @Test fun aRefusedMoveShowsOnlyWhatWasAcceptedEvenWhenTheListCannotBeReadAgain() = runBlocking {
        val failing = mutableSetOf("v2")
        viewServer(mapOf("v1" to 0, "v2" to 1, "v3" to 2), failing = failing)
        val s = store(); s.load()
        desk.on("GET /v1/views") { json(500, """{"detail":"down"}""") } // the reread fails too: what is shown is what the server accepted
        assertNotNull(s.move("v3", up = true))
        val byId = s.state.value.views.associate { it.id to it.position }
        assertEquals("v3 was accepted at its new place; v2 and v1 did not move", mapOf("v1" to 0, "v2" to 1, "v3" to 1), byId)
    }

    @Test fun viewsThePersonCannotEditAreNeverRenumberedTheTwoSwapThePlacesTheyHold() = runBlocking {
        // An agent's list holds a shared view they cannot edit; renumbering would have to move it too, so the two personal views swap their own places.
        val server = viewServer(mapOf("v1" to 0, "v2" to 5, "v3" to 6, "v4" to 7), shared = setOf("v2"))
        val s = store(agent); s.load()
        assertNull(s.move("v4", up = true))
        assertTrue("the shared view was never written", desk.requests("PATCH /v1/views/v2").isEmpty() && desk.requests("PATCH /v1/views/v1").isEmpty())
        assertEquals(mapOf("v1" to 0, "v2" to 5, "v3" to 7, "v4" to 6), server.toMap())
        assertEquals(listOf("v1", "v2", "v4", "v3"), s.state.value.views.map { it.id })
        assertEquals(listOf(0, 5, 6, 7), s.state.value.views.map { it.position })
    }

    @Test fun aRoleThatCannotNeverSendsAMove() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        val s = store(Gate { Role.Viewer }); s.load()
        assertEquals(RefusalText.Write, s.move("v3", up = true))
        assertTrue(desk.requests("PATCH /v1/views/v3").isEmpty())
    }

    @Test fun aGoneViewLeavesTheList() = runBlocking {
        desk.on("GET /v1/views") { json(body = list) }
        desk.on("PATCH /v1/views/v1") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertEquals(SettingsText.GONE, s.save(s.state.value.views.first(), ViewEdit("x", Audience.Personal, null, "")))
        assertFalse(s.state.value.views.any { it.id == "v1" })
    }
}

class ShortcutsStoreTest : StoreTestBase() {
    private var seen: Map<String, String?>? = null
    private var server = """{"bindings":{"go.mail":"g x","ticket.solve":null,"web.only":"q"}}"""
    private fun store(): ShortcutsStore {
        desk.on("GET /v1/me/shortcuts") { json(body = server) }
        desk.on("PUT /v1/me/shortcuts") { r -> server = r.bodyText; json(body = r.bodyText) }
        return ShortcutsStore(desk.client, bound) { seen = it }
    }

    @Test fun loadParsesKeysAndOff() = runBlocking {
        val s = store(); s.load()
        assertEquals(mapOf("go.mail" to "g x", "ticket.solve" to null, "web.only" to "q"), s.state.value.overrides)
        assertEquals(s.state.value.overrides, seen)
    }

    @Test fun aChangeIsWrittenFromAFreshReadSoAnotherDevicesChangeSurvives() = runBlocking {
        val s = store(); s.load()
        server = """{"bindings":{"go.mail":"g x","other.device":"z"}}""" // another device changed things since
        assertNull(s.set("tickets.solve", "shift+e"))
        val sent = bodyOf("PUT /v1/me/shortcuts")["bindings"]!!.jsonObject
        assertEquals("z", sent["other.device"]!!.jsonPrimitive.content)
        assertEquals("shift+e", sent["tickets.solve"]!!.jsonPrimitive.content)
        assertEquals("g x", sent["go.mail"]!!.jsonPrimitive.content)
    }

    @Test fun turnedOffIsNullAndResetRemovesTheId() = runBlocking {
        val s = store(); s.load()
        assertNull(s.set("go.inbox", null))
        assertEquals(JsonNull, bodyOf("PUT /v1/me/shortcuts")["bindings"]!!.jsonObject["go.inbox"])
        assertNull(s.reset("go.mail"))
        assertFalse("go.mail" in bodyOf("PUT /v1/me/shortcuts")["bindings"]!!.jsonObject)
        assertNull(s.resetAll())
        assertEquals(0, bodyOf("PUT /v1/me/shortcuts")["bindings"]!!.jsonObject.size)
    }

    @Test fun badBindingsAndIdsNeverReachTheNetwork() = runBlocking {
        val s = store()
        assertNotNull(s.set("go.inbox", "ctrl+x")); assertNotNull(s.set("../x", "j")); assertNotNull(s.set("go.inbox", "mod+k x"))
        assertTrue(desk.requests("PUT /v1/me/shortcuts").isEmpty())
    }

    @Test fun theCapsAreMirrored() = runBlocking {
        val many = (1..301).joinToString(",") { "\"a.k$it\":\"j\"" }
        server = """{"bindings":{$many}}"""
        val s = store()
        assertEquals("Too many shortcuts are changed. Reset some first.", s.set("go.inbox", "j"))
        assertTrue(desk.requests("PUT /v1/me/shortcuts").isEmpty())
    }
}
