package de.swovo.opendesk.ui.ticket.email

import android.webkit.WebResourceResponse
import de.swovo.opendesk.core.instance.InstanceUrl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream

sealed interface RequestVerdict {
    data object Block : RequestVerdict
    data class Fetch(val url: HttpUrl) : RequestVerdict
}

/**
 * What a message's document may fetch. Our own attachment links (the signed `/v1/attachments/` files
 * a message's inline images point at) always load. Any other image loads only once the reader has
 * asked for this message's images, only over https, and never from a private, loopback or link-local
 * host. Everything else (a script, a stylesheet, a font, a frame, a form post) is blocked.
 */
class EmailRequestPolicy(
    private val apiOrigin: HttpUrl,
    private val images: ImageMode,
    private val isNonPublicHost: (String) -> Boolean = InstanceUrl::isNonPublicHost,
) {
    fun decide(method: String, url: String): RequestVerdict {
        if (!method.equals("GET", ignoreCase = true)) return RequestVerdict.Block
        val target = url.toHttpUrlOrNull() ?: return RequestVerdict.Block
        if (target.username.isNotEmpty() || target.password.isNotEmpty()) return RequestVerdict.Block
        if (isOwn(target)) return RequestVerdict.Fetch(target)
        if (images != ImageMode.All || !target.isHttps) return RequestVerdict.Block
        if (isNonPublicHost(target.host)) return RequestVerdict.Block
        return RequestVerdict.Fetch(target)
    }

    /** A redirect is one more request: it passes the same rules. */
    fun allowsRedirect(to: HttpUrl): Boolean = decide("GET", to.toString()) is RequestVerdict.Fetch

    private fun isOwn(url: HttpUrl): Boolean =
        url.scheme == apiOrigin.scheme && url.host == apiOrigin.host && url.port == apiOrigin.port &&
            (url.encodedPath.startsWith("/v1/attachments/") || url.encodedPath.startsWith("/v1/collab/attachments/"))
}

/**
 * Fetches the images the policy allows, itself: no cookies, no `Referer`, no `Authorization`, at most
 * [MAX_REDIRECTS] redirects each re-checked, a raster image type only (never SVG or HTML) and at most
 * [MAX_BYTES]. Every other request gets an empty 403, so the engine never touches the network on its own.
 */
class EmailImageFetcher(private val http: OkHttpClient, private val policy: EmailRequestPolicy) {
    fun fetch(method: String, url: String): WebResourceResponse {
        var current = (policy.decide(method, url) as? RequestVerdict.Fetch)?.url ?: return blocked()
        repeat(MAX_REDIRECTS + 1) {
            val request = Request.Builder().url(current).get().header("Accept", "image/*").header("User-Agent", "opendesk").build()
            val outcome = try {
                http.newCall(request).execute().use { response ->
                    if (response.isRedirect) {
                        val next = response.header("Location")?.let { response.request.url.resolve(it) }
                        return@use if (next != null && policy.allowsRedirect(next)) next else null
                    }
                    if (response.code != 200) return@use null
                    val type = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                    if (type == null || type !in IMAGE_TYPES) return@use null
                    if (response.body.contentLength() > MAX_BYTES) return@use null
                    val bytes = readLimited(response.body.byteStream()) ?: return@use null
                    return image(type, bytes)
                }
            } catch (_: java.io.IOException) {
                null
            }
            current = outcome ?: return blocked()
        }
        return blocked()
    }

    private fun readLimited(stream: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
        return out.toByteArray()
    }

    private fun image(type: String, bytes: ByteArray) =
        WebResourceResponse(type, null, 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(bytes))

    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    companion object {
        const val MAX_REDIRECTS = 2
        const val MAX_BYTES = 10L * 1024 * 1024
        val IMAGE_TYPES = setOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp", "image/avif")
    }
}
