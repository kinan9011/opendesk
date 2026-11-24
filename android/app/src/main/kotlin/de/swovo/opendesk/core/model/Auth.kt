package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.core.support.SecretSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** `GET <app origin>/config.json`: the values the web app reads from `/config.js`. */
@Serializable
data class RuntimeConfig(
    val apiUrl: String = "",
    val gatewayUrl: String? = null,
    val selfHosted: Boolean? = null,
    val turnstileSiteKey: String? = null,
)

@Serializable
data class AuthProvider(val id: String, val name: String = "")

@Serializable
enum class PushMode {
    @SerialName("direct") Direct,
    @SerialName("relay") Relay,
    @SerialName("off") Off,
}

@Serializable
data class NativeAuthConfig(
    @SerialName("app_attest") val appAttest: Boolean = false,
    val push: PushMode = PushMode.Off,
    /** How this instance reaches Android phones (contracts/native.md "Push (Android)"). */
    @SerialName("android_push") val androidPush: PushMode = PushMode.Off,
    @SerialName("relay_url") val relayUrl: String? = null,
)

/** `GET /v1/auth/config`. An instance from before native apps has no `native` member: no push. */
@Serializable
data class AuthConfig(
    val providers: List<AuthProvider> = emptyList(),
    @SerialName("password_login") val passwordLogin: Boolean = true,
    @SerialName("signup_enabled") val signupEnabled: Boolean = false,
    val passkeys: Boolean = false,
    @SerialName("turnstile_site_key") val turnstileSiteKey: String? = null,
    val native: NativeAuthConfig = NativeAuthConfig(),
) {
    /** The instance puts sign-in behind a human check (Turnstile in a WebView on Android). */
    val humanCheckRequired: Boolean get() = !turnstileSiteKey.isNullOrEmpty()
}

/** Every answer of the session-issuing endpoints (login, register, mfa, oauth exchange and link, passkey finish, refresh). */
@Serializable
data class AuthResult(
    @SerialName("access_token") @Serializable(SecretSerializer::class) val accessToken: Secret? = null,
    @SerialName("expires_in") val expiresIn: Int? = null,
    @SerialName("refresh_token") @Serializable(SecretSerializer::class) val refreshToken: Secret? = null,
    val user: User? = null,
    @SerialName("mfa_required") val mfaRequired: Boolean = false,
    @SerialName("mfa_token") @Serializable(SecretSerializer::class) val mfaToken: Secret? = null,
    @SerialName("link_required") val linkRequired: Boolean = false,
    @SerialName("link_token") @Serializable(SecretSerializer::class) val linkToken: Secret? = null,
    val email: String? = null,
    @SerialName("redirect_to") val redirectTo: String? = null,
    @SerialName("change_password") val changePassword: Boolean = false,
)

@Serializable
data class PasskeyBegin(
    val options: JsonElement,
    @SerialName("passkey_token") @Serializable(SecretSerializer::class) val passkeyToken: Secret,
)
