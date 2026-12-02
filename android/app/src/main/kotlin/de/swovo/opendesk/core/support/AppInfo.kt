package de.swovo.opendesk.core.support

/**
 * What the app says about itself to a server. `OD-Client: android/<version>` marks a native
 * request (contracts/native.md): sessions answer with the refresh token in the body, never a cookie.
 */
class AppInfo(versionName: String, val deviceName: String) {
    val version: String = versionName.takeIf { SAFE_VERSION.matches(it) } ?: "0.0.0"
    val clientHeader: String get() = "android/$version"

    private companion object {
        val SAFE_VERSION = Regex("^[0-9A-Za-z][0-9A-Za-z._+-]{0,63}$")
    }
}
