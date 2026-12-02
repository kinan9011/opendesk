package de.swovo.opendesk.core.support

import android.util.Log

/**
 * The app's only log. A line is one of a fixed set of [Event]s, so no token, address, body or
 * URL can reach it; there is no free text parameter.
 */
object AppLog {
    enum class Event {
        SocketClosed, SocketHeartbeatMissed, SocketJoinRefused, RefreshRejected, RefreshFailed,
        VaultUnreadable, PushRegistrationFailed, PushTokenFailed, DeviceRegistrationFailed, ActionFailed,
    }

    /** Where lines go; tests replace it. */
    @Volatile var sink: (Event) -> Unit = { event ->
        try {
            Log.w("opendesk", event.name)
        } catch (_: RuntimeException) {
            // Not on a device (plain JVM test): nothing to write to.
        }
    }

    fun warn(event: Event) = sink(event)
}
