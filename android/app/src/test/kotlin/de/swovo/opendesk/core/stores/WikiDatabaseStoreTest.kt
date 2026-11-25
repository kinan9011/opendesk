package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WikiDatabaseStoreTest {
    private val rig = KnowledgeRig()
    @After fun tearDown() = rig.close()
    private fun open(): WikiDatabaseStore {
        rig.wikiRoutes(wiki = "[${KnowledgeRig.node("d1", kind = "database")}]")
        rig.desk.on("GET /v1/wiki/databases/d1/rows") { json(body = """{"data":[{"id":"r1","title":"Row 1","props":{"status":"s1"}},{"id":"../x","title":"Bad"}],"templates":[{"id":"t9"}]}""") }
        rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        val db = rig.hub.database("d1")!!; rig.desk.await { !db.state.value.loading }; return db
    }

    @Test fun rowsLoadWithOnlyValidIdsAndEveryRequestCarriesTheWorkspace() {
        val db = open(); assertEquals(listOf("r1"), db.state.value.rows.map { it.id }); assertEquals(listOf("t9"), db.state.value.templates.map { it.id })
        assertTrue(rig.requests("GET /v1/wiki/databases/d1/rows").all { it.headers["OD-Workspace"] == "w1" })
    }

    @Test fun aNewRowCarriesItsParentTitleAndKeyThenTheListReloads() {
        val db = open(); rig.desk.on("POST /v1/wiki/pages") { json(201, KnowledgeRig.page("r2", parent = "d1")) }
        assertTrue(runIo { db.createRow("  New  row ", JsonObject(emptyMap()), "rk") })
        val req = rig.requests("POST /v1/wiki/pages").single(); assertEquals("rk", req.headers["Idempotency-Key"]); assertTrue(req.bodyText, "\"parent_id\":\"d1\"" in req.bodyText && "\"title\":\"New row\"" in req.bodyText)
        rig.desk.await { rig.requests("GET /v1/wiki/databases/d1/rows").size >= 2 }
    }

    @Test fun aPropertyIsShownAtOnceAndPutBackForThatPropertyAloneIfRefused() {
        val db = open(); rig.desk.on("PATCH /v1/wiki/pages/r1") { json(500, "{}") }
        assertFalse(runIo { db.setProperty("r1", "status", JsonPrimitive("s2")) })
        assertEquals(JsonPrimitive("s1"), db.state.value.rows.single().props["status"]); assertNotNull(db.state.value.message)
        val body = rig.requests("PATCH /v1/wiki/pages/r1").single().bodyText; assertTrue(body, "\"props\":{\"status\":\"s2\"}" in body && "version" !in body)
    }

    @Test fun aBadPropertyIdOrRowIdNeverReachesTheNetwork() {
        val db = open(); val before = rig.desk.requests.size
        assertFalse(runIo { db.setProperty("r1", "Bad Prop!", JsonPrimitive(1)) })
        try { runIo { db.setProperty("../x", "status", null) }; org.junit.Assert.fail() } catch (_: IllegalArgumentException) { }
        assertEquals(before, rig.desk.requests.size)
    }

    @Test fun a404OnTheRowsMakesTheDatabaseGoneAndKeepsNothing() {
        rig.wikiRoutes(); rig.desk.on("GET /v1/wiki/databases/d9/rows") { json(404, """{"code":"not_found"}""") }; rig.start(); KnowledgeRig.until(rig) { rig.hub.wiki.state.value.loadedOnce }
        val db = rig.hub.database("d9")!!; rig.desk.await { db.state.value.gone }; assertTrue(db.state.value.rows.isEmpty())
    }
}
