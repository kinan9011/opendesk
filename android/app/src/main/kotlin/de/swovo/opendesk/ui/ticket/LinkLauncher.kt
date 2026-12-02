package de.swovo.opendesk.ui.ticket

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import de.swovo.opendesk.ui.ticket.email.LinkAction

/** Runs what [de.swovo.opendesk.ui.ticket.email.LinkPolicy] allowed, with intents built from the validated parts only. */
object LinkLauncher {
    internal fun mailIntent(address: String): Intent = Intent(Intent.ACTION_SENDTO, android.net.Uri.fromParts("mailto", address, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun open(context: Context, action: LinkAction) {
        // In the demo no link leaves the app: the person's tap must never send anything to a browser, a mail app or a dialer.
        if ((context.applicationContext as? de.swovo.opendesk.OpendeskApp)?.container?.env?.isDemo == true) {
            android.widget.Toast.makeText(context, de.swovo.opendesk.R.string.demo_links_off, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        try {
            when (action) {
                is LinkAction.Tab -> CustomTabsIntent.Builder().setShareState(CustomTabsIntent.SHARE_STATE_OFF).build().launchUrl(context, action.url.toString().toUri())
                is LinkAction.Mail -> context.startActivity(mailIntent(action.address))
                is LinkAction.Dial -> context.startActivity(Intent(Intent.ACTION_DIAL, "tel:${action.number}".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                LinkAction.Refuse -> Unit
            }
        } catch (_: ActivityNotFoundException) {
            // No app for it: the tap does nothing.
        }
    }
}
