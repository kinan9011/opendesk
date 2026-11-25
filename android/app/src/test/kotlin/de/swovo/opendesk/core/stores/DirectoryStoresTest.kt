package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.DirectoryPatch
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

private fun contact(id: String, name: String = "Contact $id", email: String = "$id@x.co") = """{"id":"$id","name":"$name","email":"$email","created_at":"2026-01-01T00:00:00Z"}"""

class ContactsStoreTest {
    private val desk = Desk()
    private val store = contactsStore(desk.scope)
    @After fun tearDown() { store.stop(); desk.close() }

    private fun page(vararg ids: String, next: String? = null) = json(body = """{"data":[${ids.joinToString(",") { contact(it) }}],"next_cursor":${next?.let { "\"$it\"" } ?: "null"}}""")

    @Test fun loadsAPageAndAsksForTheDefaultSort() {
        desk.on("GET /v1/contacts") { page("c1", "c2") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        assertEquals(listOf("c1", "c2"), store.state.value.items.map { it.id })
        assertEquals("-created", desk.requests("GET /v1/contacts").first().url.queryParameter("sort"))
        assertEquals("50", desk.requests("GET /v1/contacts").first().url.queryParameter("limit"))
    }

    @Test fun searchAndFiltersGoInTheQueryAndALateAnswerIsDropped() {
        val slow = AtomicInteger()
        desk.on("GET /v1/contacts") { r ->
            if (r.url.queryParameter("q") == "old") { Thread.sleep(300); page("stale") } else { slow.incrementAndGet(); page("fresh") }
        }
        store.start(desk.client)
        store.setSearch("old"); desk.settle(350)
        store.setSearch("ada"); store.setTag("vip"); store.setCompany("co1")
        desk.await { store.state.value.items.map { it.id } == listOf("fresh") }
        desk.settle(400)
        assertEquals(listOf("fresh"), store.state.value.items.map { it.id })
        val last = desk.requests("GET /v1/contacts").last().url
        assertEquals("ada", last.queryParameter("q")); assertEquals("vip", last.queryParameter("tag")); assertEquals("co1", last.queryParameter("company_id"))
    }

    @Test fun pagesAppendWithoutDuplicates() {
        desk.on("GET /v1/contacts") { r -> if (r.url.queryParameter("cursor") == "n1") page("c2", "c3") else page("c1", "c2", next = "n1") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        kotlinx.coroutines.runBlocking { store.loadMore() }
        assertEquals(listOf("c1", "c2", "c3"), store.state.value.items.map { it.id })
    }

    @Test fun aPageInFlightDuringAReloadDoesNotBlockLaterLoadMore() {
        desk.on("GET /v1/contacts") { r -> if (r.url.queryParameter("cursor") == "n1") { Thread.sleep(300); page("c9") } else page("c1", next = "n1") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        val more = desk.scope.launch { store.loadMore() }
        desk.await { desk.requests("GET /v1/contacts").any { it.url.queryParameter("cursor") == "n1" } }
        store.reload(); kotlinx.coroutines.runBlocking { more.join() }
        desk.await { store.state.value.loadedOnce && !store.state.value.loading }
        assertFalse(store.state.value.loadingMore)
        kotlinx.coroutines.runBlocking { store.loadMore() }
        assertTrue(desk.requests("GET /v1/contacts").count { it.url.queryParameter("cursor") == "n1" } >= 2)
    }

    @Test fun deletedContactLeavesTheListAndDetail() {
        desk.on("GET /v1/contacts") { page("c1", "c2") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        store.handle(Desk.event("contact.deleted", """{"contact_id":"c1"}"""))
        assertEquals(listOf("c2"), store.state.value.items.map { it.id })
        store.handle(Desk.event("contact.deleted", """{"contact_id":"../x"}"""))
        assertEquals(1, store.state.value.items.size)
    }

    @Test fun anUpdatedRowIsPatchedInPlaceAndABurstReloadsOnce() {
        val loads = AtomicInteger()
        desk.on("GET /v1/contacts") { loads.incrementAndGet(); page("c1") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        val before = loads.get()
        repeat(3) { store.handle(Desk.event("contact.updated", """{"contact":${contact("c1", "Renamed")}}""", seq = it + 1L)) }
        assertEquals("Renamed", store.state.value.items.single().name)
        desk.settle(900)
        assertEquals(1, loads.get() - before)
    }

    @Test fun aSecondEventDoesNotDropAKind() {
        desk.on("GET /v1/contacts") { page("c1") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        store.handle(Desk.event("contact.created", """{"contact":${contact("c9")}}""", 1)); store.handle(Desk.event("contact.merged", "{}", 2))
        desk.settle(900)
        assertTrue(desk.requests("GET /v1/contacts").size >= 2)
    }

    @Test fun stopForgetsEveryRow() {
        desk.on("GET /v1/contacts") { page("c1") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        store.stop()
        assertTrue(store.state.value.items.isEmpty()); assertFalse(store.state.value.loadedOnce)
    }
}

class CompaniesStoreTest {
    private val desk = Desk()
    private val store = companiesStore(desk.scope)
    @After fun tearDown() { store.stop(); desk.close() }

    @Test fun companiesSortByNameAndDecode() {
        desk.on("GET /v1/companies") { json(body = """{"data":[{"id":"k1","name":"Acme","domain":"acme.com","contact_count":3,"created_at":"x"}],"next_cursor":null}""") }
        store.start(desk.client); desk.await { store.state.value.loadedOnce }
        assertEquals("Acme", store.state.value.items.single().name)
        assertEquals("name", desk.requests("GET /v1/companies").first().url.queryParameter("sort"))
        store.setSort("-contacts"); desk.await { desk.requests("GET /v1/companies").size >= 2 }
        assertEquals("-contacts", desk.requests("GET /v1/companies").last().url.queryParameter("sort"))
    }
}

class ContactDetailStoreTest {
    private val desk = Desk()
    @After fun tearDown() = desk.close()

    private fun routes() {
        desk.on("GET /v1/contacts/c1") { json(body = contact("c1")) }
        desk.on("GET /v1/custom-fields") { json(body = """{"data":[{"key":"plan","name":"Plan","type":"text"}]}""") }
        desk.on("GET /v1/contacts/c1/tickets") { json(body = """{"data":[${Desk.ticketJson("t1")}]}""") }
    }

    @Test fun loadsContactFieldsAndTickets() = kotlinx.coroutines.runBlocking {
        routes(); val s = ContactDetailStore("c1", desk.client, desk.scope); s.load()
        assertEquals("c1@x.co", s.state.value.contact!!.email); assertEquals(1, s.state.value.fields.size); assertEquals(1, s.state.value.tickets.size)
        assertEquals("contact", desk.requests("GET /v1/custom-fields").single().url.queryParameter("entity"))
    }

    @Test fun badIdIsRefusedBeforeTheNetwork() {
        for (bad in listOf("..", "a/b", "", "x?y")) try { ContactDetailStore(bad, desk.client, desk.scope); fail(bad) } catch (_: IllegalArgumentException) {}
        assertEquals(0, desk.requests.size)
    }

    @Test fun a404IsGoneAndForgotten() = kotlinx.coroutines.runBlocking {
        val gone = mutableListOf<String>()
        val s = ContactDetailStore("c1", desk.client, desk.scope, onGone = { gone += it }); s.load()
        assertTrue(s.state.value.gone); assertEquals(null, s.state.value.contact); assertEquals(listOf("c1"), gone)
    }

    @Test fun anEditSendsOnlyWhatChangedAndKeepsTheAnswer() = kotlinx.coroutines.runBlocking {
        routes(); desk.on("PATCH /v1/contacts/c1") { json(body = contact("c1", "Ada")) }
        val s = ContactDetailStore("c1", desk.client, desk.scope); s.load()
        assertTrue(s.update(DirectoryPatch().text("name", " Ada ")))
        assertEquals("""{"name":"Ada"}""", desk.requests("PATCH /v1/contacts/c1").single().bodyText); assertEquals("Ada", s.state.value.contact!!.name)
    }

    @Test fun aRefusedEditSaysSoWithFixedTextAndKeepsTheContact() = kotlinx.coroutines.runBlocking {
        routes(); desk.on("PATCH /v1/contacts/c1") { json(403, """{"code":"forbidden","detail":"Ada Lovelace private"}""") }
        val s = ContactDetailStore("c1", desk.client, desk.scope); s.load()
        assertFalse(s.update(DirectoryPatch().text("name", "x")))
        assertEquals("You can't change this.", s.state.value.notice); assertEquals("c1@x.co", s.state.value.contact!!.email)
    }

    @Test fun mergingMakesThisOneGoneAndRefusesABadTarget() = kotlinx.coroutines.runBlocking {
        routes(); desk.on("POST /v1/contacts/c1/merge") { json(body = contact("c2")) }
        val s = ContactDetailStore("c1", desk.client, desk.scope); s.load()
        try { s.mergeInto("../x"); fail() } catch (_: IllegalArgumentException) {}
        assertTrue(s.mergeInto("c2")); assertTrue(s.state.value.gone)
        assertEquals("""{"into":"c2"}""", desk.requests("POST /v1/contacts/c1/merge").single().bodyText)
    }

    @Test fun deleteMakesItGoneAndTheEventToo() = kotlinx.coroutines.runBlocking {
        routes(); desk.on("DELETE /v1/contacts/c1") { json(200, "{}") }
        val s = ContactDetailStore("c1", desk.client, desk.scope); s.load()
        assertTrue(s.delete()); assertTrue(s.state.value.gone)
        val t = ContactDetailStore("c1", desk.client, desk.scope); t.load()
        t.handle(Desk.event("contact.deleted", """{"contact_id":"c1"}""")); assertTrue(t.state.value.gone)
    }
}

class CompanyDetailStoreTest {
    private val desk = Desk()
    @After fun tearDown() = desk.close()

    @Test fun loadsCompanyFieldsAndPeople() = kotlinx.coroutines.runBlocking {
        desk.on("GET /v1/companies/k1") { json(body = """{"id":"k1","name":"Acme","created_at":"x"}""") }
        desk.on("GET /v1/contacts") { json(body = """{"data":[${contact("c1")}]}""") }
        val s = CompanyDetailStore("k1", desk.client, desk.scope); s.load()
        assertEquals("Acme", s.state.value.company!!.name); assertEquals(1, s.state.value.people.size)
        assertEquals("k1", desk.requests("GET /v1/contacts").single().url.queryParameter("company_id"))
    }

    @Test fun a404IsGoneAndABadIdRefused() = kotlinx.coroutines.runBlocking {
        val s = CompanyDetailStore("k1", desk.client, desk.scope); s.load(); assertTrue(s.state.value.gone)
        try { CompanyDetailStore("a/b", desk.client, desk.scope); fail() } catch (_: IllegalArgumentException) {}
    }
}

class DirectoryEditsTest {
    @Test fun unsentEditsAreMemoryOnlyAndMerge() {
        val e = DirectoryEdits(); e.set("contact:c1", "name", "Ada"); e.set("contact:c1", "phone", "1")
        assertEquals(mapOf("name" to "Ada", "phone" to "1"), e.get("contact:c1")); assertEquals(emptyMap<String, String>(), e.get("contact:c2"))
    }

    @Test fun clearedWithTheAccount() {
        val e = DirectoryEdits(); e.set("a", "x", "1"); e.keyFor("a", "b"); e.clearAll()
        assertTrue(e.get("a").isEmpty())
    }

    @Test fun createKeyResetsWhenTheBodyChanges() {
        var n = 0; val e = DirectoryEdits { "k${++n}" }
        val k1 = e.keyFor("new", "{a}"); assertEquals(k1, e.keyFor("new", "{a}"))
        assertNotEquals(k1, e.keyFor("new", "{b}"))
        e.clear("new"); assertNotEquals("k2", e.keyFor("new", "{b}"))
    }
}

class ContactEmailPathTest {
    private val desk = Desk()
    @After fun tearDown() = desk.close()

    @Test fun anAddressInAPathIsAPlainAddressOnly() = kotlinx.coroutines.runBlocking {
        desk.on("GET /v1/contacts/c1") { json(body = contact("c1")) }
        desk.on("GET /v1/custom-fields") { json(body = """{"data":[]}""") }
        desk.on("POST /v1/contacts/c1/emails/b@x.co/make-primary") { json(body = contact("c1")) }
        val s = ContactDetailStore("c1", desk.client, desk.scope); s.load()
        for (bad in listOf("../x@y.co", "a/b@y.co", "a@y.co?x=1", "a b@y.co", "a%2Fb@y.co")) try { s.makePrimary(bad); fail(bad) } catch (_: IllegalArgumentException) {}
        assertTrue(s.makePrimary("b@x.co")); assertEquals(1, desk.requests("POST /v1/contacts/c1/emails/b@x.co/make-primary").size)
    }
}

class DirectoryHubTest {
    private val desk = Desk()
    private val hub = DirectoryHub(desk.scope)
    @After fun tearDown() { hub.reset(); desk.close() }

    @Test fun aSwitchOfWorkspaceForgetsTheOldOnesRecordsAndAsksWithTheNewHeader() {
        desk.on("GET /v1/contacts") { r -> json(body = """{"data":[${contact("c-" + r.headers["OD-Workspace"])}],"next_cursor":null}""") }
        desk.on("GET /v1/companies") { json(body = """{"data":[],"next_cursor":null}""") }
        desk.on("GET /v1/tags") { json(body = """{"data":[{"id":"t","name":"vip"}]}""") }
        hub.ensure(desk.client, "acct", "w1"); desk.await { hub.contacts.state.value.loadedOnce }
        assertEquals(listOf("c-w1"), hub.contacts.state.value.items.map { it.id })
        hub.edits.set("contact:c-w1", "name", "unsent"); hub.contactDetail(desk.client, "c-w1")
        desk.client.setWorkspace("w2")
        hub.ensure(desk.client, "acct", "w2")
        assertTrue("nothing of w1 is left", hub.contacts.state.value.items.isEmpty() && hub.edits.get("contact:c-w1").isEmpty())
        desk.await { hub.contacts.state.value.items.map { it.id } == listOf("c-w2") }
        assertEquals("w2", desk.requests("GET /v1/contacts").last().headers["OD-Workspace"])
    }

    @Test fun theSameWorkspaceKeepsWhatIsLoadedAndAResetForgetsIt() {
        desk.on("GET /v1/contacts") { json(body = """{"data":[${contact("c1")}],"next_cursor":null}""") }
        desk.on("GET /v1/companies") { json(body = """{"data":[],"next_cursor":null}""") }
        desk.on("GET /v1/tags") { json(body = """{"data":[]}""") }
        hub.ensure(desk.client, "acct", "w1"); desk.await { hub.contacts.state.value.loadedOnce }
        val n = desk.requests("GET /v1/contacts").size
        hub.ensure(desk.client, "acct", "w1"); desk.settle(150); assertEquals(n, desk.requests("GET /v1/contacts").size)
        hub.reset(); assertTrue(hub.contacts.state.value.items.isEmpty())
    }

    @Test fun anotherAccountOnTheSameWorkspaceIdStartsOver() {
        desk.on("GET /v1/contacts") { json(body = """{"data":[${contact("c1")}],"next_cursor":null}""") }
        desk.on("GET /v1/companies") { json(body = """{"data":[],"next_cursor":null}""") }
        desk.on("GET /v1/tags") { json(body = """{"data":[]}""") }
        hub.ensure(desk.client, "acctA", "w1"); desk.await { hub.contacts.state.value.loadedOnce }
        hub.ensure(desk.client, "acctB", "w1"); assertTrue(hub.contacts.state.value.items.isEmpty())
    }
}
