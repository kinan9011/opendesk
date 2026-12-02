package de.swovo.opendesk.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Whether motion should be left out: the system's "remove animations" setting (the animator duration scale at zero). The
 * platform's own animations (scrolling, bottom sheets, ripples) already follow it; what the app draws itself asks this.
 */
fun reduceMotion(context: Context): Boolean =
    try { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f } catch (_: SecurityException) { false }

val LocalReduceMotion = staticCompositionLocalOf { false }
