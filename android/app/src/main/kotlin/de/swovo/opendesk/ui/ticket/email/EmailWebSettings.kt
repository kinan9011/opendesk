package de.swovo.opendesk.ui.ticket.email

import android.webkit.WebSettings

/** Every setting of the message WebView, in one place: no script, no files, no storage, no new windows, nothing from the cache. */
object EmailWebSettings {
    @Suppress("DEPRECATION")
    fun apply(settings: WebSettings) {
        settings.javaScriptEnabled = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.allowFileAccessFromFileURLs = false
        settings.allowUniversalAccessFromFileURLs = false
        settings.domStorageEnabled = false
        settings.databaseEnabled = false
        settings.setGeolocationEnabled(false)
        settings.saveFormData = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = WebSettings.LOAD_NO_CACHE
        settings.safeBrowsingEnabled = true
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.setNeedInitialFocus(false)
        settings.textZoom = 100
    }
}
