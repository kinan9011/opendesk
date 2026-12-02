package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.support.SecretSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** `POST /v1/auth/totp/setup`: a new secret, not active until a code confirms it. */
@Serializable
data class TotpSetup(
    @Serializable(SecretSerializer::class) val secret: de.swovo.opendesk.core.support.Secret,
    @SerialName("otpauth_url") @Serializable(SecretSerializer::class) val otpauthUrl: de.swovo.opendesk.core.support.Secret,
)

@Serializable
data class RecoveryCodes(
    @SerialName("recovery_codes") val recoveryCodes: List<@Serializable(SecretSerializer::class) de.swovo.opendesk.core.support.Secret> = emptyList(),
)

@Serializable
data class Passkey(
    val id: String,
    val name: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
    @SerialName("backed_up") val backedUp: Boolean = false,
)

@Serializable
data class SessionInfo(
    val id: String,
    @SerialName("user_agent") val userAgent: String? = null,
    val ip: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("last_used_at") val lastUsedAt: String? = null,
    val current: Boolean? = null,
    val client: String? = null,
)

/** A push device record on the server (contracts/native.md "Devices"). */
@Serializable
data class PushDevice(
    val id: String,
    val platform: String? = null,
    val name: String? = null,
    @SerialName("app_version") val appVersion: String? = null,
    val environment: String? = null,
    @SerialName("muted_types") val mutedTypes: List<String> = emptyList(),
    val current: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("last_push_at") val lastPushAt: String? = null,
)
