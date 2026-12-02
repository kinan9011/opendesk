package de.swovo.opendesk.core.instance

import de.swovo.opendesk.BuildConfig
import de.swovo.opendesk.core.model.AuthConfig
import de.swovo.opendesk.core.model.RuntimeConfig
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.UserFacing
import de.swovo.opendesk.core.net.await
import de.swovo.opendesk.core.support.AppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class InstanceException(message: String) : Exception(message), UserFacing {
    class Rejected(val reason: InstanceUrlError) : InstanceException(
        when (reason) {
            InstanceUrlError.Empty -> "Enter your opendesk address."
            InstanceUrlError.Invalid -> "That doesn't look like a web address."
            InstanceUrlError.Insecure -> "Use an https address."
            InstanceUrlError.Userinfo -> "Leave out the user name and password. Use the plain address."
            InstanceUrlError.PrivateHost -> "That address is on a private network the app doesn't connect to. Use your server's public address."
        },
    )
    class NotFound : InstanceException("No opendesk server answered at that address.")
    class Unreachable : InstanceException("Couldn't reach that server.")
}

/**
 * Turns what someone typed into an instance by reading the runtime config the web app already
 * uses (`/config.json`), then checking the API answers (`/v1/auth/config`). Every address that
 * comes back is validated as strictly as a typed one; nothing follows a redirect.
 */
class InstanceResolver(
    private val http: OkHttpClient,
    private val app: AppInfo,
    private val allowDevHosts: Boolean = BuildConfig.DEBUG,
) {
    suspend fun resolve(raw: String): Pair<Instance, AuthConfig> {
        val origin = when (val result = InstanceUrl.normalize(raw, allowDevHosts)) {
            is InstanceUrlResult.Ok -> result.origin
            is InstanceUrlResult.Rejected -> throw InstanceException.Rejected(result.reason)
        }
        if (origin == Instance.CLOUD_APP_ORIGIN) return Instance.CLOUD to authConfig(Instance.CLOUD.apiUrl)
        var candidate = Instance(appOrigin = origin, apiUrl = origin, gatewayUrl = null, selfHosted = true)
        runtimeConfig(origin)?.let { runtime ->
            if (runtime.apiUrl.isNotEmpty()) {
                val api = InstanceUrl.validatedApi(runtime.apiUrl, origin, allowDevHosts) ?: throw InstanceException.Rejected(InstanceUrlError.Insecure)
                candidate = candidate.copy(apiUrl = trimmed(api))
            }
            runtime.gatewayUrl?.takeIf { it.isNotEmpty() }?.let { gateway ->
                candidate = candidate.copy(gatewayUrl = InstanceUrl.validatedGateway(gateway, origin, allowDevHosts))
            }
            candidate = candidate.copy(selfHosted = (runtime.selfHosted ?: true) && origin.host != Instance.CLOUD_HOST)
        }
        return candidate to authConfig(candidate.apiUrl)
    }

    /** `config.json` of the app origin; null when the origin serves none (the single-domain self-host shape). */
    suspend fun runtimeConfig(origin: HttpUrl): RuntimeConfig? {
        val request = Request.Builder().url(origin.newBuilder().addPathSegment("config.json").build())
            .header("Accept", "application/json").build()
        return try {
            fetch(request, 10)?.let { ApiJson.decodeFromString(RuntimeConfig.serializer(), it) }
        } catch (_: kotlinx.serialization.SerializationException) {
            null
        }
    }

    suspend fun authConfig(apiUrl: HttpUrl): AuthConfig {
        val request = Request.Builder().url(apiUrl.newBuilder().addPathSegments("v1/auth/config").build())
            .header("Accept", "application/json")
            .header("OD-Client", app.clientHeader).build()
        val text = try {
            fetch(request, 12)
        } catch (_: IOException) {
            throw InstanceException.Unreachable()
        } ?: throw InstanceException.NotFound()
        return try {
            ApiJson.decodeFromString(AuthConfig.serializer(), text)
        } catch (_: kotlinx.serialization.SerializationException) {
            throw InstanceException.NotFound()
        }
    }

    /** The body of a 200 answer, null for any other status. */
    private suspend fun fetch(request: Request, seconds: Long): String? = withContext(Dispatchers.IO) {
        val call = http.newBuilder().callTimeout(seconds, TimeUnit.SECONDS).build().newCall(request)
        val response = try {
            call.await()
        } catch (error: IOException) {
            if (request.url.encodedPath.endsWith("config.json")) return@withContext null
            throw error
        }
        response.use { if (it.code == 200) it.body.string() else null }
    }

    private fun trimmed(url: HttpUrl): HttpUrl =
        if (url.encodedPath.length > 1 && url.encodedPath.endsWith("/")) url.newBuilder().encodedPath(url.encodedPath.trimEnd('/')).build() else url
}
