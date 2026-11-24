package de.swovo.opendesk.ui.turnstile

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * The human check on Android: Cloudflare Turnstile in a WebView (contracts/native.md "Human
 * check on Android"). The page is loaded with the instance's app origin as its base, so the
 * hostname Turnstile reports to the server is the app's own. The page talks back through one
 * message listener that accepts only that origin's main frame; there is no JavaScript
 * interface object, no file or content access, and no navigation away from the page.
 */
object Turnstile {
    private val SiteKey = Regex("^[0-9A-Za-z_-]{1,100}$")
    private val Token = Regex("^[0-9A-Za-z._-]{1,2048}$")
    private val Origin = Regex("^https://[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?(:[0-9]{1,5})?$")

    /** What the page posts when the challenge fails; a token never contains `!`. */
    const val ERROR_MESSAGE = "!error"

    /** The name the page reaches the listener by. */
    const val BRIDGE = "odTurnstile"

    /** The origin form the listener rule and the base URL need: https, a host and optional port. */
    fun origin(appOrigin: String): String {
        val origin = appOrigin.trim().trimEnd('/').lowercase()
        require(Origin.matches(origin)) { "the app origin must be an https origin" }
        return origin
    }

    /** The page that renders the challenge for [siteKey]. */
    fun page(siteKey: String): String {
        require(SiteKey.matches(siteKey)) { "malformed Turnstile site key" }
        return """<!doctype html>
<html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;background:transparent;display:flex;justify-content:center;align-items:center;min-height:100vh}</style>
<script src="https://challenges.cloudflare.com/turnstile/v0/api.js?onload=odReady&render=explicit" async defer></script>
<script>
function odReady(){
  turnstile.render('#c',{sitekey:'$siteKey',
    callback:function(t){$BRIDGE.postMessage(t)},
    'error-callback':function(){$BRIDGE.postMessage('$ERROR_MESSAGE')},
    'expired-callback':function(){$BRIDGE.postMessage('$ERROR_MESSAGE')}});
}
</script></head><body><div id="c"></div></body></html>"""
    }

    /** A token the page posted, or null for anything else (an error message, a malformed value). */
    fun token(message: String?): String? = message?.takeIf { Token.matches(it) }
}

/**
 * Renders the challenge and reports its token ([onToken]) or its failure ([onError]). The
 * caller sends the token as `turnstile_token` with the sign-in, registration or reset request.
 */
@SuppressLint("SetJavaScriptEnabled") // Turnstile is a script; the page is ours and the bridge is origin-bound.
@Composable
fun TurnstileChallenge(
    appOrigin: String,
    siteKey: String,
    onToken: (String) -> Unit,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val origin = Turnstile.origin(appOrigin)
    val html = Turnstile.page(siteKey)
    val token by rememberUpdatedState(onToken)
    val error by rememberUpdatedState(onError)
    AndroidView(
        modifier = modifier,
        onRelease = { it.destroy() },
        factory = { context ->
            WebView(context).also { web ->
                web.setBackgroundColor(Color.TRANSPARENT)
                web.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportMultipleWindows(false)
                }
                // Every top-level navigation is refused: the page is the base URL and stays.
                web.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    WebViewCompat.addWebMessageListener(web, Turnstile.BRIDGE, setOf(origin)) { _, message: WebMessageCompat, _, isMainFrame, _ ->
                        if (!isMainFrame) return@addWebMessageListener
                        val data = message.data
                        val t = Turnstile.token(data)
                        when {
                            t != null -> token(t)
                            data == Turnstile.ERROR_MESSAGE -> error()
                        }
                    }
                    web.loadDataWithBaseURL("$origin/", html, "text/html", "utf-8", null)
                } else {
                    error()
                }
            }
        },
    )
}
