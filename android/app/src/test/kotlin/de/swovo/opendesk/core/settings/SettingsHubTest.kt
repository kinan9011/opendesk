package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.stores.Desk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHubTest {
    private val desk = Desk()
    private val api: ApiClient get() = desk.client
    @After fun stop() = desk.close()

    private val owner = DeviceAccount.from(Instance.CLOUD, Me(User("u1", "u1@acme.com", "U1")))
    private var activeAccount: DeviceAccount? = owner
    private var openWorkspace: String? = "w1"
    private var role = Role.Admin
    private val hub = SettingsHub({ activeAccount }, { openWorkspace }, { role })

    private class Probe : SettingsStore {
        var stopped = false; val seen = mutableListOf<String>(); var flushed = 0
        override fun handle(update: RealtimeUpdate) { if (update is RealtimeUpdate.Event) seen += update.envelope.type }
        override fun stop() { stopped = true }
        override suspend fun flushForLeave() { flushed++ }
    }

    private fun ensure(ws: String = "w1", memberships: Set<String> = setOf("w1", "w2")) = hub.ensure(api, owner, ws, memberships, role)

    @Test fun aWorkspaceThatIsNotAMembershipIsRefusedAndNothingIsMade() {
        assertFalse(ensure("w9"))
        assertNull(hub.bound)
        assertNull(hub.store("p") { _, _ -> Probe() })
        assertFalse(hub.ensure(api, owner, "w1 ../x", setOf("w1 ../x"), role))
    }

    @Test fun aSecondEnsureForTheSameKeyKeepsWhatIsLoaded() {
        assertTrue(ensure())
        val first = hub.store("p") { _, _ -> Probe() }!!
        assertTrue(ensure())
        assertSame(first, hub.store("p") { _, _ -> Probe() })
        assertFalse(first.stopped)
    }

    @Test fun nothingOfWorkspaceAAppearsAfterSwitchingToB() {
        ensure("w1")
        val a = hub.store("p") { _, _ -> Probe() }!!
        hub.gate.refuse(Capability.write(SettingsPage.Teams))
        ensure("w2")
        assertTrue("the store of A was stopped", a.stopped)
        assertNotSame(a, hub.store("p") { _, _ -> Probe() })
        assertEquals("w2", hub.workspaceId)
        assertEquals("a refusal of A does not carry to B", emptySet<String>(), hub.gate.refused.value)
    }

    @Test fun aRoleChangeRestartsTheHub() {
        ensure()
        val before = hub.store("p") { _, _ -> Probe() }!!
        role = Role.Viewer
        assertTrue(ensure())
        assertTrue(before.stopped)
        assertNotSame(before, hub.store("p") { _, _ -> Probe() })
    }

    @Test fun anotherAccountIsAFreshStartToo() {
        ensure()
        val a = hub.store("p") { _, _ -> Probe() }!!
        val other = DeviceAccount.from(Instance.CLOUD, Me(User("u2", "u2@acme.com", "U2")))
        hub.ensure(api, other, "w1", setOf("w1"), role)
        assertTrue(a.stopped)
    }

    @Test fun eventsOfAnotherWorkspaceAreDropped() {
        ensure()
        val p = hub.store("p") { _, _ -> Probe() }!!
        hub.handle(Desk.event("member.updated"))
        hub.handle(RealtimeUpdate.Event(de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.Envelope.serializer(), """{"id":"x","seq":2,"workspace_id":"w2","type":"member.removed","data":{}}""")))
        assertEquals(listOf("member.updated"), p.seen)
    }

    @Test fun resetStopsEverythingAndFlushJobsSealTheOpenOnes() = runBlocking {
        ensure()
        val p = hub.store("p") { _, _ -> Probe() }!!
        hub.flushJobs().forEach { it() }
        assertEquals(1, p.flushed)
        hub.reset()
        assertTrue(p.stopped)
        assertNull(hub.bound)
        assertTrue(hub.flushJobs().isEmpty())
    }

    @Test fun theBoundIsLiveOnlyWhileTheAccountAndWorkspaceAreOpen() {
        ensure()
        val bound = hub.bound!!
        assertTrue(bound.live())
        openWorkspace = "w2"
        assertFalse(bound.live())
        openWorkspace = "w1"; activeAccount = null
        assertFalse(bound.live())
    }
}
