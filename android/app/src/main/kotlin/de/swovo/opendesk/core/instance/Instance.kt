package de.swovo.opendesk.core.instance

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

object HttpUrlSerializer : KSerializer<HttpUrl> {
    override val descriptor = PrimitiveSerialDescriptor("okhttp3.HttpUrl", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: HttpUrl) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): HttpUrl = decoder.decodeString().toHttpUrl()
}

/**
 * One opendesk server: Cloud or a self-hosted instance, chosen at runtime (contracts/native.md
 * "Finding an instance"). Built from [InstanceUrl]-validated addresses only.
 */
@Serializable
data class Instance(
    /** Where the web app lives (`https://app.opendesk.sh`, or the self-host's one domain). */
    @Serializable(HttpUrlSerializer::class) val appOrigin: HttpUrl,
    @Serializable(HttpUrlSerializer::class) val apiUrl: HttpUrl,
    /** `wss://…/socket`, or null for `/socket` on the app origin. */
    val gatewayUrl: String? = null,
    val selfHosted: Boolean = true,
) {
    /** Cloud only by its exact host, so a look-alike never counts. */
    val isCloud: Boolean get() = appOrigin.host == CLOUD_HOST && !selfHosted

    /** Passkeys need the app associated with the RP host: only Cloud's (Digital Asset Links). */
    val passkeysSupported: Boolean get() = isCloud

    /** The address as people type it. */
    val displayHost: String
        get() {
            if (isCloud) return "opendesk.sh"
            return if (appOrigin.port == HttpUrl.defaultPort(appOrigin.scheme)) appOrigin.host else "${appOrigin.host}:${appOrigin.port}"
        }

    /** Whether a stored instance still meets the rules a typed one must (https, or a debug build's dev host), so a changed file cannot point the app at plain http. */
    fun isAcceptable(allowDevHosts: Boolean): Boolean {
        fun ok(url: HttpUrl) = url.isHttps || (allowDevHosts && InstanceUrl.isDevHost(url.host))
        return ok(appOrigin) && ok(apiUrl) && (gatewayUrl == null || InstanceUrl.isSecureGateway(gatewayUrl, allowDevHosts))
    }

    /** The name the vault and preferences use for this server: the API origin, lower case, no trailing slash. */
    val storageKey: String get() = apiUrl.toString().trimEnd('/').lowercase()

    /** The gateway the web app would use: the configured one, or `/socket` on the app origin. */
    val resolvedGatewayUrl: String
        get() = gatewayUrl ?: (if (appOrigin.isHttps) "wss" else "ws") + "://" + appOrigin.host +
            (if (appOrigin.port == HttpUrl.defaultPort(appOrigin.scheme)) "" else ":${appOrigin.port}") + "/socket"

    companion object {
        const val CLOUD_HOST = "app.opendesk.sh"
        val CLOUD_APP_ORIGIN: HttpUrl = "https://app.opendesk.sh".toHttpUrl()
        val CLOUD = Instance(CLOUD_APP_ORIGIN, "https://api.opendesk.sh".toHttpUrl(), "wss://gateway.opendesk.sh/socket", selfHosted = false)
    }
}
