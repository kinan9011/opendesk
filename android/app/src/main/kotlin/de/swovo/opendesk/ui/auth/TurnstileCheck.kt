package de.swovo.opendesk.ui.auth

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.turnstile.Turnstile
import de.swovo.opendesk.ui.turnstile.TurnstileChallenge

/**
 * The production human check: the instance's Turnstile widget in the WebView of `ui/turnstile`.
 * An origin it cannot render (not https) reports a failure instead of loading anything.
 */
val TurnstileHumanCheck: HumanCheck = { appOrigin, siteKey, onToken, onError ->
    val renderable = runCatching { Turnstile.origin(appOrigin); Turnstile.page(siteKey) }.isSuccess
    if (renderable) {
        TurnstileChallenge(appOrigin, siteKey, onToken, onError, Modifier.fillMaxWidth().height(72.dp))
    } else {
        LaunchedEffect(Unit) { onError() }
    }
}
