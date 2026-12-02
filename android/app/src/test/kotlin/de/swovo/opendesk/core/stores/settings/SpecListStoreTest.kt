package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules every Inbox list store shares, proved on labels (the engine is the same for custom fields and SLA policies). */
class SpecListStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = InboxServer(desk)
    private fun store(): SpecListStore = SpecListStore(desk.client, bound, Gate { Role.Admin }, scope, InboxSpecs.tags).also { runBlocking { it.load() } }
    private fun ids(s: SpecListStore) = s.state.value.items.map { it["id"]!!.jsonPrimitive.content }

    @Test fun aSaveForAnEndedWorkspaceSendsNothing() = runBlocking {
        server.seedTag("t1", "A")
        val s = store()
        workspace = null // the workspace the store was made for is no longer the open one
        assertEquals(SettingsText.ENDED, s.change("t1", mapOf("archived" to FieldValue.Flag(true))))
        s.open(null)
        assertEquals(SettingsText.ENDED, s.save(mapOf("name" to FieldValue.Text("New"))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aChangeThatIsAlreadyThereIsNotSentAgain() = runBlocking {
        server.seedTag("t1", "A")
        val s = store()
        s.open("t1")
        server.tags["t1"] = server.tags["t1"]!!.let { kotlinx.serialization.json.JsonObject(it + ("name" to kotlinx.serialization.json.JsonPrimitive("B"))) }
        s.load()
        assertNull(s.save(mapOf("name" to FieldValue.Text("B"))))
        assertTrue("the record already says B: nothing is sent", server.writes.isEmpty())
    }

    @Test fun aRetryOfTheSameBodyReusesTheKeyAChangeGetsANewOne() = runBlocking {
        val s = store()
        s.open(null)
        server.failNext = 500 to "internal"
        assertNotNull(s.save(mapOf("name" to FieldValue.Text("New"))))
        assertNull(s.save(mapOf("name" to FieldValue.Text("New"))))
        val keys = desk.requests("POST /v1/tags").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size); assertNotNull("a create always carries a key", keys[0]); assertEquals("the retry of the same body", keys[0], keys[1])
        s.open(null)
        assertNull(s.save(mapOf("name" to FieldValue.Text("Another"))))
        assertNotEquals("a new body is a new request", keys[1], desk.requests("POST /v1/tags").last().headers["Idempotency-Key"])
    }

    @Test fun aRefusedCreateEditedGetsANewKeyAndTheServerDoesNotReplayTheRefusal() = runBlocking {
        server.seedTag("t1", "Billing")
        val s = store()
        s.open(null)
        val refusal = s.save(mapOf("name" to FieldValue.Text("billing")))
        assertTrue(refusal!!.contains("already exists"))
        // The person fixes the name: the body changed, so the key did, and the server's stored 409 is not what comes back.
        assertNull(s.save(mapOf("name" to FieldValue.Text("Billing 2"))))
        assertEquals(0, desk.replayed.get())
        assertEquals(2, ids(s).size)
    }

    @Test fun twoTapsSaveOnce() = runBlocking {
        desk.on("POST /v1/tags") { Thread.sleep(300); json(201, """{"id":"t9","name":"New","color":"gray","description":"","group_id":null,"position":0,"archived":false,"applies_to":["tickets"],"usage":{"tickets":0,"contacts":0,"companies":0}}""") }
        val s = store()
        s.open(null)
        val first = async { s.save(mapOf("name" to FieldValue.Text("New"))) }
        delay(100)
        assertEquals(SettingsText.BUSY, s.save(mapOf("name" to FieldValue.Text("New"))))
        assertNull(first.await())
        assertEquals(1, desk.requests("POST /v1/tags").size)
    }

    @Test fun aCancelledSaveReleasesItsClaim() = runBlocking {
        desk.on("POST /v1/tags") { Thread.sleep(400); json(201, """{"id":"t9","name":"New","color":"gray","description":"","group_id":null,"position":0,"archived":false,"applies_to":["tickets"],"usage":{"tickets":0,"contacts":0,"companies":0}}""") }
        val s = store()
        s.open(null)
        val job = launch(Dispatchers.Default) { s.save(mapOf("name" to FieldValue.Text("New"))) }
        delay(100); job.cancelAndJoin()
        delay(450) // the server finishes the cancelled request (it holds the key until it does: `409 idempotency_in_progress`); the retry then replays its answer
        desk.on("POST /v1/tags") { json(201, """{"id":"t10","name":"New","color":"gray","description":"","group_id":null,"position":0,"archived":false,"applies_to":["tickets"],"usage":{"tickets":0,"contacts":0,"companies":0}}""") }
        s.open(null)
        assertNull("the claim is free again: the next tap is not told to hold on", s.save(mapOf("name" to FieldValue.Text("New"))))
    }

    @Test fun aLateAnswerForAnotherRecordNeverSeedsTheOpenForm() = runBlocking {
        server.seedTag("t1", "A", appliesTo = listOf("tickets")); server.seedTag("t2", "B", appliesTo = listOf("contacts"))
        val s = store()
        s.open("t1")
        // Somebody changed t1's list since the form was seeded; the fresh read is slow.
        desk.on("GET /v1/tags/t1") { Thread.sleep(300); json(200, """{"id":"t1","name":"A","color":"gray","description":"","group_id":null,"position":0,"archived":false,"applies_to":["contacts"],"usage":{"tickets":0,"contacts":0,"companies":0}}""") }
        val job = async { s.save(mapOf("applies_to" to FieldValue.Multi(listOf("tickets", "companies")))) }
        delay(100)
        s.open("t2") // the person went to another record while the answer was out
        assertEquals(SettingsText.CHANGED, job.await())
        val open = s.state.value.open!!
        assertEquals("t2", open.id)
        assertEquals("t2's form keeps t2's own record", "B", open.seed["name"]!!.jsonPrimitive.content)
    }

    @Test fun editReseedsFromTheCurrentRecordUntilTouched() = runBlocking {
        server.seedTag("t1", "A")
        val s = store()
        server.tags["t1"] = kotlinx.serialization.json.JsonObject(server.tags["t1"]!! + ("name" to kotlinx.serialization.json.JsonPrimitive("Renamed elsewhere")))
        s.load()
        s.open("t1")
        assertEquals("Renamed elsewhere", s.state.value.open!!.seed["name"]!!.jsonPrimitive.content)
    }

    @Test fun aWholeCollectionIsNeverSentOverSomeoneElsesEdit() = runBlocking {
        server.seedTag("t1", "A", appliesTo = listOf("tickets"))
        val s = store()
        s.open("t1")
        server.tags["t1"] = kotlinx.serialization.json.JsonObject(server.tags["t1"]!! + ("applies_to" to kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("tickets"), kotlinx.serialization.json.JsonPrimitive("contacts")))))
        assertEquals(SettingsText.CHANGED, s.save(mapOf("applies_to" to FieldValue.Multi(listOf("tickets", "companies")))))
        assertTrue("nothing was sent over it", server.writes.isEmpty())
        assertEquals("the form is seeded again from what is there", "contacts", s.state.value.open!!.seed["applies_to"]!!.let { (it as kotlinx.serialization.json.JsonArray)[1].jsonPrimitive.content })
    }

    @Test fun resyncReplacesTheListWhole() = runBlocking {
        server.seedTag("t1", "A"); server.seedTag("t2", "B")
        val s = store()
        server.tags.remove("t1")
        s.handle(RealtimeUpdate.Resync)
        desk.await { ids(s) == listOf("t2") }
    }

    @Test fun aSecondEventStillReloadsAfterTheFirst() = runBlocking {
        server.seedTag("t1", "A")
        val s = store()
        desk.on("GET /v1/tags") { Thread.sleep(150); json(body = """{"data":[${server.tags.values.joinToString(",")}],"next_cursor":null}""") }
        s.handle(RealtimeUpdate.Resync)
        delay(30)
        server.seedTag("t2", "B")
        s.handle(RealtimeUpdate.Resync) // arrives while the first load is out: it must not be dropped
        desk.await(6000) { ids(s).toSet() == setOf("t1", "t2") }
    }

    @Test fun aStoppedStoreAppliesNoLateAnswer() = runBlocking {
        server.seedTag("t1", "A")
        val s = store()
        desk.on("GET /v1/tags") { Thread.sleep(300); json(body = """{"data":[],"next_cursor":null}""") }
        val job = async { s.load() }
        delay(80); s.stop(); job.await()
        assertEquals("the answer of a stopped store is dropped", listOf("t1"), ids(s))
    }

    @Test fun aDelete204WithAnEmptyBodyIsSuccess() = runBlocking {
        server.seedTag("t1", "A")
        val s = store()
        assertNull(s.delete("t1"))
        assertTrue(ids(s).isEmpty())
    }

    @Test fun aHostileIdFromTheServerIsDroppedAndNeverReachesAPath() = runBlocking {
        desk.on("GET /v1/tags") { json(body = """{"data":[{"id":"../x","name":"Bad"},{"id":"t1","name":"Ok"}],"next_cursor":null}""") }
        val s = store()
        assertEquals(listOf("t1"), ids(s))
        assertEquals("a bad id never opens", false, s.open("../x"))
    }
}
