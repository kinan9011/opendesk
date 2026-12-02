package de.swovo.opendesk.core.push

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import de.swovo.opendesk.OpendeskApp
import de.swovo.opendesk.R
import kotlinx.coroutines.launch

/** The buttons of a notification land here (an explicit intent; the receiver is not exported). */
class PushActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(PushActions.KEY_REPLY)
        val request = PushActionRequest.from(intent, text) ?: return
        val container = (context.applicationContext as OpendeskApp).realContainer
        val pending = goAsync()
        container.scope.launch {
            try {
                val result = container.pushActions.run(request)
                finish(context, request, result)
            } finally {
                pending.finish()
            }
        }
    }

    internal fun finish(context: Context, request: PushActionRequest, result: PushActionHandler.Result) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val tag = request.tag ?: request.ticketId ?: request.notificationId ?: return
        val id = request.notificationId.hashCode()
        when (result) {
            PushActionHandler.Result.Done -> manager.cancel(tag, id)
            // The notification stops waiting for the reply, and says so in the app's own words: never what was typed.
            PushActionHandler.Result.Failed -> PushNotifications.showFailure(context, tag, id)
            // The app was not ready or the account is gone: a typed reply is not dropped silently.
            PushActionHandler.Result.Ignored ->
                if (request.action == PushActions.ACTION_REPLY && !request.text.isNullOrBlank()) PushNotifications.showFailure(context, tag, id, R.string.push_reply_lost_body)
                else manager.cancel(tag, id)
        }
    }
}
