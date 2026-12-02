package de.swovo.opendesk.core.push

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.route
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.session.SessionFixture
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Repair round 1: cold-start push (S6) and the push action details (C11). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushRepairTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Application = ApplicationProvider.getApplicationContext()
    private var fixture: SessionFixture? = null
    @After fun tearDown() { runCatching { fixture?.server?.close() } }

    private val payload = PushPayload.fromData(mapOf("kind" to "alert", "server" to "https://api.opendesk.sh", "type" to "customer_replied", "workspace_id" to "w1", "notification_id" to "n1", "ticket_id" to "t1", "ticket_number" to "42"))!!

    private fun manager() = context.getSystemService(NotificationManager::class.java)

    // MARK: S6

    @Test fun aColdWakeWaitsForTheLaunchThenFindsTheAccount() {
        val first = SessionFixture.start(tmp.newFolder())
        runBlocking { first.store.bootstrap(); first.signIn("u1"); first.until { it.phase == Phase.Ready } }
        val cold = runBlocking { first.restart() } // a new process: the accounts are not loaded yet
        fixture = cold
        val serverPayload = payload.copy(server = cold.instance.apiUrl.toString().trimEnd('/'))
        assertEquals(Phase.Launching, cold.store.state.value.phase)
        val found = java.util.concurrent.atomic.AtomicReference<de.swovo.opendesk.core.session.DeviceAccount?>()
        val waiter = Thread { found.set(runBlocking { PushDelivery.resolveAccount(cold.store, serverPayload, waitMs = 4_000) }) }.also { it.start() }
        Thread.sleep(200)
        assertNull("still waiting for the launch", found.get())
        runBlocking { cold.store.bootstrap() }
        waiter.join(5_000)
        assertEquals("u1", found.get()?.userId)
    }

    @Test fun ifTheLaunchNeverFinishesTheNotificationStillComesWithoutActions() {
        val f = SessionFixture.start(tmp.newFolder()); fixture = f
        assertNull(runBlocking { PushDelivery.resolveAccount(f.store, payload, waitMs = 150) })
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        PushNotifications.show(context, payload, null)
        assertEquals(0, (shadowOf(manager()).allNotifications.single().actions ?: emptyArray()).size)
    }

    @Test fun aSignedOutPhaseAnswersAtOnceWithNoAccount() {
        val f = SessionFixture.start(tmp.newFolder()); fixture = f
        runBlocking { f.store.bootstrap() }
        val t0 = System.currentTimeMillis()
        assertNull(runBlocking { PushDelivery.resolveAccount(f.store, payload, waitMs = 4_000) })
        assertTrue(System.currentTimeMillis() - t0 < 2_000)
    }

    @Test fun anIgnoredReplyIsNotSilentlyLost() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val request = PushActionRequest(PushActions.ACTION_REPLY, "acct", payload.server, "w1", "t1", "n1", "my private answer", tag = "t1")
        PushActionReceiver().finish(context, request, PushActionHandler.Result.Ignored)
        val note = shadowOf(manager()).allNotifications.single()
        assertEquals("Couldn't send your reply. Open the ticket to try again.", note.extras.getCharSequence("android.text").toString())
        assertTrue(!note.extras.getCharSequence("android.text").toString().contains("private") && !note.extras.getCharSequence("android.title").toString().contains("private"))
    }

    @Test fun anIgnoredAssignOrMarkReadJustDismisses() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        PushNotifications.show(context, payload, "acct")
        PushActionReceiver().finish(context, PushActionRequest(PushActions.ACTION_ASSIGN, "acct", payload.server, "w1", "t1", "n1", null, tag = "t1"), PushActionHandler.Result.Ignored)
        assertEquals(0, shadowOf(manager()).allNotifications.size)
    }

    // MARK: C11

    @Test fun markReadDismissesAPushThatHasNoTicket() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val ticketless = PushPayload.fromData(mapOf("kind" to "alert", "server" to "https://api.opendesk.sh", "type" to "ai_balance_low", "workspace_id" to "w1", "notification_id" to "n2"))!!
        PushNotifications.show(context, ticketless, "acct")
        assertEquals(1, shadowOf(manager()).allNotifications.size)
        val intent = PushActions.intent(context, PushActions.ACTION_READ, ticketless, "acct")
        val request = PushActionRequest.from(intent, null)!!
        PushActionReceiver().finish(context, request, PushActionHandler.Result.Done)
        assertEquals("the notification is gone", 0, shadowOf(manager()).allNotifications.size)
    }

    @Test fun theTagTravelsInTheIntentAndMatchesTheNotification() {
        val intent = PushActions.intent(context, PushActions.ACTION_READ, payload, "acct")
        assertEquals(PushNotifications.tagFor(payload), PushActionRequest.from(intent, null)!!.tag)
        assertEquals("t1", PushNotifications.tagFor(payload))
        assertEquals("ai_balance_low", PushNotifications.tagFor(payload.copy(ticketId = null, type = "ai_balance_low")))
        assertEquals("alert", PushNotifications.tagFor(payload.copy(ticketId = null, type = null)))
        assertNotNull(Intent(PushActions.ACTION_READ))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushActionRepairTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private val seen = java.util.concurrent.CopyOnWriteArrayList<String>()
    @After fun stop() { runCatching { f.server.close() } }

    @Test fun aFailedMarkReadAfterASuccessfulReplyIsStillDone() = runBlocking {
        f = SessionFixture.start(tmp.root)
        f.server.dispatcher = dispatcher { r ->
            when {
                r.route.endsWith("/messages") -> { seen += r.route; json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
                r.route == "POST /v1/notifications/read" -> { seen += r.route; json(500, """{"detail":"down"}""") }
                r.route.startsWith("PATCH /v1/tickets/") -> { seen += r.route; json(body = """{"id":"t1"}""") }
                else -> f.api.handle(r)
            }
        }
        f.store.bootstrap(); f.signIn("u1"); f.until { it.phase == Phase.Ready }
        val acct = f.store.state.value.accounts.single()
        val handler = PushActionHandler(f.store, waitMs = 500)
        val server = f.instance.apiUrl.toString().trimEnd('/')
        assertEquals(PushActionHandler.Result.Done, handler.run(PushActionRequest(PushActions.ACTION_REPLY, acct.id, server, "w1", "t1", "n1", "On it", tag = "t1")))
        assertEquals(PushActionHandler.Result.Done, handler.run(PushActionRequest(PushActions.ACTION_ASSIGN, acct.id, server, "w1", "t1", "n1", null, tag = "t1")))
        assertEquals(listOf("POST /v1/tickets/t1/messages", "POST /v1/notifications/read", "PATCH /v1/tickets/t1", "POST /v1/notifications/read"), seen.toList())
    }
}
