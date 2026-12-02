package de.swovo.opendesk.core.push

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import de.swovo.opendesk.R

/** What an action button of a notification asks, as the receiver reads it back. The reply text is the person's own, typed into the notification. */
data class PushActionRequest(
    val action: String,
    val accountId: String?,
    val server: String?,
    val workspaceId: String?,
    val ticketId: String?,
    val notificationId: String?,
    val text: String?,
    /** The tag the notification was shown under, so a button can dismiss exactly that notification. */
    val tag: String? = null,
) {
    companion object {
        private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
        private fun id(v: String?) = v?.takeIf { ID.matches(it) }

        /** Reads an intent of ours; identifiers are checked again, as the intent is only as trusted as the app that sent it. */
        fun from(intent: Intent, text: CharSequence?): PushActionRequest? {
            val action = intent.action?.takeIf { it in PushActions.ALL } ?: return null
            return PushActionRequest(
                action = action, accountId = intent.getStringExtra(PushActions.EXTRA_ACCOUNT)?.takeIf { it.length <= 400 },
                server = intent.getStringExtra(PushActions.EXTRA_SERVER)?.takeIf { it.length <= 300 },
                workspaceId = id(intent.getStringExtra(PushActions.EXTRA_WORKSPACE)), ticketId = id(intent.getStringExtra(PushActions.EXTRA_TICKET)),
                notificationId = id(intent.getStringExtra(PushActions.EXTRA_NOTIFICATION)), text = text?.toString(), tag = id(intent.getStringExtra(PushActions.EXTRA_TAG)),
            )
        }
    }
}

/**
 * The buttons of a ticket notification: Reply (a text field in the notification), Assign to me, Mark read. Each is an explicit
 * intent for the app's own, unexported receiver and carries identifiers only (never ticket text). Reply and assign ask for the
 * device to be unlocked first.
 */
object PushActions {
    const val ACTION_REPLY = "de.swovo.opendesk.action.PUSH_REPLY"
    const val ACTION_ASSIGN = "de.swovo.opendesk.action.PUSH_ASSIGN"
    const val ACTION_READ = "de.swovo.opendesk.action.PUSH_READ"
    val ALL = setOf(ACTION_REPLY, ACTION_ASSIGN, ACTION_READ)
    const val KEY_REPLY = "reply_text"
    const val EXTRA_ACCOUNT = "account_id"
    const val EXTRA_SERVER = "server"
    const val EXTRA_WORKSPACE = "workspace_id"
    const val EXTRA_TICKET = "ticket_id"
    const val EXTRA_NOTIFICATION = "notification_id"
    const val EXTRA_TAG = "notification_tag"

    fun intent(context: Context, action: String, payload: PushPayload, accountId: String): Intent =
        Intent(action).setClass(context, PushActionReceiver::class.java)
            .putExtra(EXTRA_ACCOUNT, accountId).putExtra(EXTRA_SERVER, payload.server).putExtra(EXTRA_WORKSPACE, payload.workspaceId)
            .putExtra(EXTRA_TICKET, payload.ticketId).putExtra(EXTRA_NOTIFICATION, payload.notificationId).putExtra(EXTRA_TAG, PushNotifications.tagFor(payload))

    private fun pending(context: Context, code: String, intent: Intent, mutable: Boolean): PendingIntent =
        PendingIntent.getBroadcast(context, code.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)

    fun build(context: Context, payload: PushPayload, accountId: String): List<NotificationCompat.Action> {
        val tag = payload.notificationId ?: payload.ticketId ?: return emptyList()
        val actions = mutableListOf<NotificationCompat.Action>()
        if (payload.ticketId != null) {
            val input = RemoteInput.Builder(KEY_REPLY).setLabel(context.getString(R.string.push_reply_hint)).build()
            actions += NotificationCompat.Action.Builder(0, context.getString(R.string.push_action_reply), pending(context, "reply$tag", intent(context, ACTION_REPLY, payload, accountId), mutable = true))
                .addRemoteInput(input).setAllowGeneratedReplies(false).setAuthenticationRequired(true).build()
            actions += NotificationCompat.Action.Builder(0, context.getString(R.string.push_action_assign), pending(context, "assign$tag", intent(context, ACTION_ASSIGN, payload, accountId), mutable = false))
                .setAuthenticationRequired(true).build()
        }
        if (payload.notificationId != null) {
            actions += NotificationCompat.Action.Builder(0, context.getString(R.string.push_action_read), pending(context, "read$tag", intent(context, ACTION_READ, payload, accountId), mutable = false)).build()
        }
        return actions
    }
}
