package de.swovo.opendesk.core.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import de.swovo.opendesk.OpendeskApp
import kotlinx.coroutines.launch

/** Firebase's callbacks: a new registration token, and a message that arrives while the app is open. */
class FcmService : FirebaseMessagingService() {
    private val container get() = (application as OpendeskApp).realContainer

    override fun onNewToken(token: String) {
        container.scope.launch { container.push.onNewToken(token) }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val payload = PushPayload.fromData(message.data) ?: return
        // Firebase calls this off the main thread and allows several seconds; a cold start waits for the launch to read the accounts.
        val account = kotlinx.coroutines.runBlocking { PushDelivery.resolveAccount(container.session, payload) }
        PushNotifications.show(this, payload, account?.id)
    }
}
