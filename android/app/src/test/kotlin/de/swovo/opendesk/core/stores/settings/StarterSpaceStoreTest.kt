package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.stores.SpacesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The starter Space over the existing `SpacesStore` calls (`GET/PUT/DELETE /v1/sidebar/starter`). */
class StarterSpaceStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var role = Role.Admin
    private var starter: String? = null // the starter Space's name on the server model
    private val spaces = SpacesStore(scope)

    private fun store(): StarterSpaceStore {
        desk.on("GET /v1/me/spaces") { json(body = """{"spaces":[{"id":"sp1","name":"Support"},{"id":"sp2","name":"Billing"}]}""") }
        desk.on("GET /v1/sidebar/starter") { json(body = if (starter != null) """{"space":{"id":"st","name":"$starter"}}""" else """{"space":null}""") }
        desk.on("PUT /v1/sidebar/starter") { r -> starter = Regex(""""name":"([^"]*)"""").find(r.bodyText)?.groupValues?.get(1); json(body = """{"space":{"id":"st","name":"$starter"}}""") }
        desk.on("DELETE /v1/sidebar/starter") { starter = null; json(204, "") }
        spaces.start(desk.client, "u1"); runBlocking { spaces.load() }
        return StarterSpaceStore(spaces, bound, Gate { role }).also { runBlocking { it.load() } }
    }

    @Test fun publishSendsTheChosenSpaceOnly() = runBlocking {
        val s = store()
        assertNull(s.state.value.name)
        assertNull(s.publish("sp2"))
        val sent = desk.requests("PUT /v1/sidebar/starter").single().bodyText
        assertTrue(sent.contains("\"Billing\"") && !sent.contains("Support"))
        assertEquals("Billing", s.state.value.name)
    }

    @Test fun aSpaceThatIsNotTheirsIsNeverSent() = runBlocking {
        val s = store()
        assertEquals(SettingsText.GONE, s.publish("someone-elses")); assertEquals(SettingsText.GONE, s.publish("../x"))
        assertTrue(desk.requests("PUT /v1/sidebar/starter").isEmpty())
    }

    @Test fun removeIsSuccessWhenItIsGoneAndAReadAgainSaysSo() = runBlocking {
        starter = "Old"
        val s = store()
        assertEquals("Old", s.state.value.name)
        assertNull(s.remove())
        assertNull(s.state.value.name)
        assertNull("already gone is gone", s.remove())
    }

    // Round 2 E (NIT-7): a read that began before a removal answers older than it and must not bring the starter back.
    @Test fun aReadAlreadyInFlightWhenTheStarterIsRemovedDoesNotBringItBack() = runBlocking {
        starter = "Old"
        val s = store()
        val entered = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        desk.on("GET /v1/sidebar/starter") { entered.countDown(); release.await(); json(body = """{"space":{"id":"st","name":"Old"}}""") }
        val reading = kotlin.concurrent.thread { runBlocking { s.load() } }
        entered.await()
        assertNull(s.remove())
        release.countDown(); reading.join()
        assertNull("the late answer is dropped", s.state.value.name); assertTrue(s.state.value.loaded)
    }

    @Test fun aRemovalThatFailedIsReportedWhileItIsStillThere() = runBlocking {
        starter = "Old"
        val s = store()
        desk.on("DELETE /v1/sidebar/starter") { json(500, """{"code":"internal"}""") }
        assertNotNull(s.remove())
        assertEquals("Old", s.state.value.name)
    }

    @Test fun aViewerReadsItAndChangesNothing() = runBlocking {
        role = Role.Agent
        val s = store()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.publish("sp1")); assertEquals(RefusalText.Write, s.remove())
        assertTrue(desk.requests("PUT /v1/sidebar/starter").isEmpty() && desk.requests("DELETE /v1/sidebar/starter").isEmpty())
    }

    @Test fun aFailedPublishLeavesTheOldStarter() = runBlocking {
        starter = "Old"
        val s = store()
        desk.on("PUT /v1/sidebar/starter") { json(422, """{"code":"validation_failed","detail":"nope"}""") }
        assertEquals(StarterSpaceStore.FAILED, s.publish("sp1"))
        assertEquals("Old", s.state.value.name)
    }

    // S2: a failure is a failure.
    @Test fun anOfflineRemovalIsReportedAndTheStarterStaysShown() = runBlocking {
        starter = "Old"
        val s = store()
        desk.on("DELETE /v1/sidebar/starter") { json(500, """{"code":"internal"}""") }
        val line = s.remove()
        assertNotNull(line)
        assertEquals("Old", s.state.value.name)
    }

    @Test fun aReadThatFailedIsNotNoneAndKeepsWhatWasKnown() = runBlocking {
        starter = "Old"
        val s = store()
        assertEquals("Old", s.state.value.name)
        desk.on("GET /v1/sidebar/starter") { json(500, """{"code":"internal"}""") }
        s.load()
        assertNotNull("the read's failure reaches the state", s.state.value.error)
        assertEquals("what was known stays", "Old", s.state.value.name)
        assertTrue(s.state.value.loaded)
    }

    @Test fun aReadThatFailedFirstShowsTheErrorAndNoName() = runBlocking {
        desk.on("GET /v1/me/spaces") { json(body = """{"spaces":[]}""") }
        desk.on("GET /v1/sidebar/starter") { json(500, """{"code":"internal"}""") }
        spaces.start(desk.client, "u1"); runBlocking { spaces.load() }
        val s = StarterSpaceStore(spaces, bound, Gate { role }); s.load()
        assertNotNull(s.state.value.error); assertNull(s.state.value.name)
    }

    @Test fun aRemovalOfOneThatIsAlreadyGoneIsSuccess() = runBlocking {
        starter = "Old"
        val s = store()
        desk.on("DELETE /v1/sidebar/starter") { json(404, """{"code":"not_found"}""") }
        assertNull(s.remove())
        assertNull(s.state.value.name)
    }
}
