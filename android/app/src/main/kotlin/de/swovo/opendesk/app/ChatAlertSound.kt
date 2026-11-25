package de.swovo.opendesk.app

import android.media.AudioManager
import android.media.ToneGenerator

/** The short tone of a chat alert, on the notification volume; a softer, shorter one for the reminder. */
object ChatAlertSound {
    fun play(reminder: Boolean) {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, if (reminder) 40 else 70)
            tone.startTone(if (reminder) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP2, if (reminder) 120 else 250)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tone.release() }, 600)
        } catch (_: RuntimeException) {
            // No audio available: the banner is the alert.
        }
    }
}
