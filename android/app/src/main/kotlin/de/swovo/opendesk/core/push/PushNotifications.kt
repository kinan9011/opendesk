package de.swovo.opendesk.core.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import de.swovo.opendesk.MainActivity
import de.swovo.opendesk.R
import java.net.URLEncoder

object PushLinks {
    /** `opendesk://open?path=…&server=…&workspace=…`: the link a tap on a push opens (the app's own deep link shape). */
    /** A ticket alert opens its ticket, a Collab alert its conversation (the box the web link uses), any other the notifications list. */
    fun path(payload: PushPayload): String = when {
        payload.ticketId != null -> "/inbox/mine/${payload.ticketId}"
        payload.threadId != null && payload.type == "collab_assigned" -> "/mail/assigned/${payload.threadId}"
        payload.threadId != null && payload.type == "collab_mention" -> "/mail/all/${payload.threadId}"
        else -> "/notifications"
    }

    fun open(payload: PushPayload): String {
        val path = path(payload)
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        return "opendesk://open?path=${enc(path)}" + (payload.server?.let { "&server=${enc(it)}" } ?: "") + (payload.workspaceId?.let { "&workspace=${enc(it)}" } ?: "")
    }
}

/** What a push says: the app's own strings, `push_<type>_title` and `push_<type>_body` (the server sends identifiers, never text). */
object PushText {
    @SuppressLint("DiscouragedApi") // The names are the notification types of the contract, not known at compile time.
    private fun string(context: Context, name: String, vararg args: Any): String? {
        val id = context.resources.getIdentifier(name, "string", context.packageName)
        return if (id == 0) null else context.getString(id, *args)
    }

    fun title(context: Context, type: String?): String =
        type?.let { string(context, "push_${it}_title") } ?: context.getString(R.string.push_fallback_title)

    fun body(context: Context, type: String?, ticketNumber: Int?): String =
        type?.let { string(context, "push_${it}_body", ticketNumber?.toString().orEmpty()) } ?: context.getString(R.string.push_fallback_body)
}

object PushNotifications {
    /** The tag a notification is shown under (a ticket's own, else its type): the buttons dismiss by it. */
    fun tagFor(payload: PushPayload): String = payload.ticketId ?: payload.type ?: "alert"

    const val CHANNEL = "tickets"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.push_channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.push_channel_description)
            },
        )
    }

    fun permitted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Shows an alert received while the app is open (FCM shows the ones that arrive in the background itself). */
    @SuppressLint("MissingPermission") // Checked by permitted() on the line before.
    fun show(context: Context, payload: PushPayload, accountId: String? = null) {
        if (payload.kind != "alert" || !permitted(context)) return
        ensureChannel(context)
        val open = Intent(Intent.ACTION_VIEW, PushLinks.open(payload).toUri()).setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tag = tagFor(payload)
        val intent = PendingIntent.getActivity(context, tag.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_opendesk)
            .setContentTitle(PushText.title(context, payload.type))
            .setContentText(PushText.body(context, payload.type, payload.ticketNumber))
            .setContentIntent(intent).setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion(context))
            .apply { if (accountId != null) PushActions.build(context, payload, accountId).forEach(::addAction) }
            .build()
        NotificationManagerCompat.from(context).notify(tag, payload.notificationId.hashCode(), notification)
    }

    /** What shows on a locked screen: the app's name and nothing about the ticket. */
    private fun publicVersion(context: Context) = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_opendesk).setContentTitle(context.getString(R.string.push_fallback_title)).build()

    /** An action that did not go through: said in the app's own words, never with what was typed. */
    @SuppressLint("MissingPermission") // Checked by permitted() on the line before.
    fun showFailure(context: Context, tag: String, id: Int, body: Int = R.string.push_action_failed_body) {
        if (!permitted(context)) return
        ensureChannel(context)
        val note = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_opendesk)
            .setContentTitle(context.getString(R.string.push_action_failed_title)).setContentText(context.getString(body))
            .setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        NotificationManagerCompat.from(context).notify(tag, id, note)
    }
}
