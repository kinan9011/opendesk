package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.settings.spec.TextField
import de.swovo.opendesk.core.stores.settings.spec.SpecListConfig
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C0: a list the server pages (mailboxes) is read to its end through its cursor, and a page that fails is an error, never a short list (lessons 43 and 45). */
class PagedSpecListStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val page = SpecPage(create = listOf(TextField("name", "Name", 60, min = 1)), edit = listOf(TextField("name", "Name", 60, min = 1)))
    private fun config(paged: Boolean = true, stale: List<String>? = null) = SpecListConfig(
        listPath = "v1/things", itemPath = { "v1/things/$it" }, page = page, write = Capability.write(SettingsPage.Labels), paged = paged, reorderPath = "v1/things/reorder",
    ).let { c -> if (stale == null) c else SpecListConfig(c.listPath, c.itemPath, c.page, c.write, paged = true, reorderPath = c.reorderPath, staleWords = stale) }
    private fun store(c: SpecListConfig = config()) = SpecListStore(desk.client, bound, Gate { Role.Admin }, scope, c)
    private fun ids(s: SpecListStore) = s.state.value.items.map { it["id"]!!.jsonPrimitive.content }
    private fun row(id: String) = """{"id":"$id","name":"N $id"}"""

    @Test fun aPagedListReadsEveryPageInOrder() = runBlocking {
        desk.on("GET /v1/things") { r ->
            when (r.url.queryParameter("cursor")) {
                null -> json(body = """{"data":[${row("a1")}],"next_cursor":"c2"}""")
                "c2" -> json(body = """{"data":[${row("a2")}],"next_cursor":"c3"}""")
                else -> json(body = """{"data":[${row("a3")}],"next_cursor":null}""")
            }
        }
        val s = store(); s.load()
        assertEquals(listOf("a1", "a2", "a3"), ids(s))
        assertEquals("100 at a time", "100", desk.requests("GET /v1/things").first().url.queryParameter("limit"))
        assertNull(s.state.value.error)
    }

    @Test fun aListThatIsNotPagedIsReadOnceWithNoCursor() = runBlocking {
        desk.on("GET /v1/things") { json(body = """{"data":[${row("a1")}],"next_cursor":"c2"}""") }
        val s = store(config(paged = false)); s.load()
        assertEquals(listOf("a1"), ids(s))
        assertEquals(1, desk.requests("GET /v1/things").size)
    }

    @Test fun aPagedListStopsAtTheCap() = runBlocking {
        desk.on("GET /v1/things") { r -> json(body = """{"data":[${row("a" + (r.url.queryParameter("cursor") ?: "0"))}],"next_cursor":"${(r.url.queryParameter("cursor")?.toInt() ?: 0) + 1}"}""") }
        val s = store(); s.load()
        assertEquals("twenty pages and no more", 20, desk.requests("GET /v1/things").size)
        assertTrue(s.state.value.loaded)
    }

    @Test fun aFailedSecondPageIsAnErrorNotAShortList() = runBlocking {
        var fail = false
        desk.on("GET /v1/things") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[${row("a1")},${row("a2")}],"next_cursor":"c2"}""")
            else if (fail) json(500, """{"code":"internal"}""") else json(body = """{"data":[${row("a3")}],"next_cursor":null}""")
        }
        val s = store(); s.load()
        assertEquals(3, ids(s).size)
        fail = true
        s.load()
        assertNotNull("the failure is shown", s.state.value.error)
        assertEquals("what was known stays, it is not cut to the first page", listOf("a1", "a2", "a3"), ids(s))
    }

    @Test fun staleWordsAreTheConfigsOwn() = runBlocking {
        desk.on("GET /v1/things") { json(body = """{"data":[${row("a1")},${row("a2")}],"next_cursor":null}""") }
        desk.on("POST /v1/things/reorder") { json(422, """{"code":"validation_failed","detail":"ids must list every routing rule of the workspace once"}""") }
        val own = store(config(stale = listOf("must list every")))
        own.load()
        val before = desk.requests("GET /v1/things").size
        assertEquals(SettingsText.REORDER_STALE, own.move("a2", -1))
        assertEquals("the list was read again", before + 1, desk.requests("GET /v1/things").size)
        val plain = store(config()); plain.load()
        val shown = plain.move("a2", -1)
        assertNotNull(shown)
        assertTrue("a refusal that is not one of this list's stale-order lines is shown as itself", shown != SettingsText.REORDER_STALE)
    }

    @Test fun aSanitizedRecordIsCleanOnEveryWayIntoTheList() = runBlocking {
        val cfg = SpecListConfig("v1/things", { "v1/things/$it" }, page, Capability.write(SettingsPage.Labels), sanitize = { JsonObject(it - "secret_url") })
        desk.on("GET /v1/things") { json(body = """{"data":[{"id":"a1","name":"A","secret_url":"https://x/whsec"}],"next_cursor":null}""") }
        val s = store(cfg); s.load()
        assertTrue("a load", s.state.value.items.none { it.containsKey("secret_url") })
        s.addRecord(kotlinx.serialization.json.Json.parseToJsonElement("""{"id":"a2","name":"B","secret_url":"https://x/whsec"}""") as JsonObject)
        assertTrue("an added record", s.state.value.items.none { it.containsKey("secret_url") } && s.state.value.items.size == 2)
        s.adoptRecord(kotlinx.serialization.json.Json.parseToJsonElement("""{"id":"a1","name":"A2","secret_url":"https://x/whsec"}""") as JsonObject)
        assertTrue("an adopted answer", s.state.value.items.none { it.containsKey("secret_url") } && s.state.value.items.first()["name"]!!.jsonPrimitive.content == "A2")
    }
}
