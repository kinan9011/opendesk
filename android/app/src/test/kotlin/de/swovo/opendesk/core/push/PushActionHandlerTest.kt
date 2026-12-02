package de.swovo.opendesk.core.push

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.dispatcher
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.net.route
import de.swovo.opendesk.core.session.SessionFixture
import kotlinx.coroutines.runBlocking
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushActionHandlerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var handler: PushActionHandler
    private val seen = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Before fun start() = runBlocking {
        f = SessionFixture.start(tmp.root)
        f.server.dispatcher = dispatcher { r ->
            when {
                r.route.startsWith("POST /v1/tickets/") && r.route.endsWith("/messages") -> { seen += r; json(201, """{"id":"m1","ticket_id":"t1","author":{"type":"user"}}""") }
                r.route.startsWith("PATCH /v1/tickets/") -> { seen += r; json(body = """{"id":"t1","number":1}""") }
                r.route == "POST /v1/notifications/read" -> { seen += r; json(204, "") }
                else -> f.api.handle(r)
            }
        }
        f.store.bootstrap(); f.signIn("u1"); f.signIn("u2")
        f.until { it.accounts.size == 2 && it.phase == de.swovo.opendesk.core.session.Phase.Ready }
        handler = PushActionHandler(f.store, waitMs = 500)
    }

    @After fun stop() { runCatching { f.server.close() } }

    private val u1 get() = f.store.state.value.accounts.first { it.userId == "u1" }
    private val u2 get() = f.store.state.value.accounts.first { it.userId == "u2" }
    private val server get() = f.instance.apiUrl.toString().trimEnd('/')

    private fun request(action: String, account: String? = u2.id, srv: String? = server, workspace: String? = "w1", ticket: String? = "t1", notification: String? = "n1", text: String? = null) =
        PushActionRequest(action, account, srv, workspace, ticket, notification, text)

    @Test fun actionRunsForTheAccountThePushBelongsTo() = runBlocking {
        assertEquals(PushActionHandler.Result.Done, handler.run(request(PushActions.ACTION_ASSIGN)))
        val req = seen.first { it.method == "PATCH" }
        val owner = f.api.sessions.first { "Bearer ${it.access}" == req.headers["Authorization"] }.userId
        assertEquals("u2", owner)
        assertEquals("w1", req.headers["OD-Workspace"])
    }

    @Test fun anActionForANonOpenAccountRunsAsThatAccount() = runBlocking {
        assertEquals(PushActionHandler.Result.Done, handler.run(request(PushActions.ACTION_ASSIGN, account = u1.id)))
        val body = seen.first { it.method == "PATCH" }.bodyText
        assertEquals("""{"assignee_id":"u1"}""", body)
    }

    @Test fun aSignedOutAccountDoesNothing() = runBlocking {
        val gone = u1; f.store.signOut(gone)
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_ASSIGN, account = gone.id)))
        assertEquals(emptyList<RecordedRequest>(), seen.toList())
    }

    @Test fun anotherServerDoesNothing() = runBlocking {
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_ASSIGN, srv = "https://evil.example")))
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_REPLY, srv = "http://127.0.0.1:1", text = "hi")))
        assertEquals(0, seen.size)
    }

    @Test fun aWorkspaceTheAccountIsNotInDoesNothing() = runBlocking {
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_ASSIGN, workspace = "w-other")))
        assertEquals(0, seen.size)
    }

    @Test fun anUnknownAccountDoesNothing() = runBlocking {
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_ASSIGN, account = "nobody")))
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_ASSIGN, account = null)))
        assertEquals(0, seen.size)
    }

    @Test fun replyIsEscapedHtmlWithAnIdempotencyKey() = runBlocking {
        assertEquals(PushActionHandler.Result.Done, handler.run(request(PushActions.ACTION_REPLY, text = "On it <b>now</b> & thanks")))
        val reply = seen.first { it.route.endsWith("/messages") }
        assertEquals("""{"kind":"reply","body_html":"<p>On it &lt;b&gt;now&lt;/b&gt; &amp; thanks</p>"}""", reply.bodyText)
        assertEquals("push-reply-n1", reply.headers["Idempotency-Key"])
        assertEquals("then the notification is marked read", """{"ids":["n1"]}""", seen.first { it.route == "POST /v1/notifications/read" }.bodyText)
    }

    @Test fun emptyReplyIsIgnored() = runBlocking {
        for (t in listOf(null, "", "   \n")) assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_REPLY, text = t)))
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_REPLY, text = "x".repeat(10_001))))
        assertEquals(0, seen.size)
    }

    @Test fun assignMeSendsOnlyTheAssignee() = runBlocking {
        handler.run(request(PushActions.ACTION_ASSIGN))
        assertEquals("""{"assignee_id":"u2"}""", seen.first { it.method == "PATCH" }.bodyText)
        assertEquals("/v1/tickets/t1", seen.first { it.method == "PATCH" }.url.encodedPath)
    }

    @Test fun markReadPostsTheNotificationId() = runBlocking {
        assertEquals(PushActionHandler.Result.Done, handler.run(request(PushActions.ACTION_READ, ticket = null)))
        assertEquals(listOf("POST /v1/notifications/read"), seen.map { it.route })
        assertEquals(PushActionHandler.Result.Ignored, handler.run(request(PushActions.ACTION_READ, notification = null)))
    }

    @Test fun aFailureIsReportedWithoutTheText() = runBlocking {
        f.server.dispatcher = dispatcher { json(500, """{"detail":"boom"}""") }
        assertEquals(PushActionHandler.Result.Failed, handler.run(request(PushActions.ACTION_REPLY, text = "a private reply")))
    }

    @Test fun failedReplyNotificationHasNoText() {
        val manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        PushNotifications.showFailure(context, "t1", 7)
        val note = shadowOf(manager).allNotifications.single()
        val title = note.extras.getCharSequence("android.title").toString(); val body = note.extras.getCharSequence("android.text").toString()
        assertEquals("Not sent", title); assertEquals("That action didn't go through. Open the app to try again.", body)
        assertTrue(note.channelId == "tickets" && !body.contains("private"))
    }

    @Test fun theRequestIsReadBackFromAnIntentOfOurs() {
        val intent = Intent(PushActions.ACTION_REPLY).putExtra(PushActions.EXTRA_ACCOUNT, "a|b").putExtra(PushActions.EXTRA_SERVER, "https://x").putExtra(PushActions.EXTRA_WORKSPACE, "w1")
            .putExtra(PushActions.EXTRA_TICKET, "../../x").putExtra(PushActions.EXTRA_NOTIFICATION, "n1")
        val r = PushActionRequest.from(intent, "typed")!!
        assertNull("identifiers are checked again", r.ticketId); assertEquals("w1", r.workspaceId); assertEquals("typed", r.text)
        assertNull(PushActionRequest.from(Intent("some.other.ACTION"), null))
    }
}
