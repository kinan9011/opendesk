package de.swovo.opendesk.core.push

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushActionsTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val ticketPush = PushPayload.fromData(mapOf("kind" to "alert", "server" to "https://api.opendesk.sh", "type" to "customer_replied", "workspace_id" to "w1", "notification_id" to "n1", "ticket_id" to "t1", "ticket_number" to "42"))!!
    private val workspacePush = PushPayload.fromData(mapOf("kind" to "alert", "server" to "https://api.opendesk.sh", "type" to "ai_balance_low", "workspace_id" to "w1", "notification_id" to "n2"))!!

    @Test fun aTicketNotificationHasReplyAssignAndMarkRead() {
        val actions = PushActions.build(context, ticketPush, "acct")
        assertEquals(listOf("Reply", "Assign to me", "Mark read"), actions.map { it.title.toString() })
        assertNotNull(actions[0].remoteInputs?.single()); assertTrue(actions[0].isAuthenticationRequired); assertTrue(actions[1].isAuthenticationRequired); assertFalse(actions[2].isAuthenticationRequired)
        assertFalse("generated replies are off: the system never proposes text", actions[0].allowGeneratedReplies)
    }

    @Test fun aWorkspaceAlertOnlyOffersMarkRead() {
        assertEquals(listOf("Mark read"), PushActions.build(context, workspacePush, "acct").map { it.title.toString() })
    }

    @Test fun intentsAreExplicitAndHoldNoText() {
        val intent = PushActions.intent(context, PushActions.ACTION_REPLY, ticketPush, "acct")
        assertEquals(PushActionReceiver::class.java.name, intent.component?.className); assertNull(intent.data)
        assertEquals(setOf(PushActions.EXTRA_ACCOUNT, PushActions.EXTRA_SERVER, PushActions.EXTRA_WORKSPACE, PushActions.EXTRA_TICKET, PushActions.EXTRA_NOTIFICATION, PushActions.EXTRA_TAG), intent.extras!!.keySet())
        assertFalse(intent.extras!!.keySet().any { it.contains("text", true) || it.contains("body", true) || it.contains("subject", true) })
        for (action in PushActions.build(context, ticketPush, "acct")) {
            val pending = shadowOf(action.actionIntent)
            assertTrue(pending.isBroadcastIntent); assertEquals(PushActionReceiver::class.java.name, pending.savedIntent.component?.className)
        }
    }

    @Test fun theNotificationShowsOnlyTheAppsOwnStrings() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        PushNotifications.show(context, ticketPush, "acct")
        val manager = context.getSystemService(NotificationManager::class.java)
        val note = shadowOf(manager).allNotifications.single()
        assertEquals(PushText.title(context, "customer_replied"), note.extras.getCharSequence("android.title").toString())
        assertEquals(PushText.body(context, "customer_replied", 42), note.extras.getCharSequence("android.text").toString())
        assertEquals(3, note.actions.size); assertEquals("tickets", note.channelId)
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, note.visibility); assertNotNull(note.publicVersion)
        assertEquals("opendesk", note.publicVersion.extras.getCharSequence("android.title").toString())
    }

    @Test fun withoutAKnownAccountThereAreNoActions() {
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        PushNotifications.show(context, ticketPush, null)
        assertEquals(0, (shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.single().actions ?: emptyArray()).size)
    }

    @Test fun theReceiverIsNotExported() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").takeIf { it.exists() } ?: java.io.File("app/src/main/AndroidManifest.xml")
        val receiver = Regex("""<receiver\b[^>]*>""", RegexOption.DOT_MATCHES_ALL).findAll(manifest.readText()).map { it.value }.toList()
        assertEquals(1, receiver.size); assertTrue(receiver.single(), "android:exported=\"false\"" in receiver.single()); assertTrue("PushActionReceiver" in receiver.single())
    }
}
