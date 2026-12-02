package de.swovo.opendesk.ui.components

import android.content.Context

/** Puts text on the clipboard flagged as sensitive (a keyboard or a clipboard preview does not show it). */
fun copySensitive(context: Context, text: String) {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
    val clip = android.content.ClipData.newPlainText("", text)
    clip.description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    clipboard.setPrimaryClip(clip)
}


/** Puts a plain address on the clipboard (a page link built from validated ids). */
fun copyPlain(context: Context, text: String) {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", text))
}
