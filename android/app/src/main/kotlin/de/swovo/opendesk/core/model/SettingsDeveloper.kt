package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.core.support.SecretSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

@Serializable
data class ApiKey(
    val id: String,
    val name: String = "",
    val prefix: String = "",
    val scopes: List<String> = emptyList(),
    @SerialName("last_used_at") val lastUsedAt: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("record_requests") val recordRequests: Boolean = false,
    @SerialName("error_count_24h") val errorCount24h: Int? = null,
)

/** `POST /v1/api-keys`: the key and its secret, shown once. Decode-only; the secret prints as `Secret(***)` and the type is never encoded. */
@Serializable
data class ApiKeyCreated(
    val id: String,
    val name: String = "",
    val prefix: String = "",
    val scopes: List<String> = emptyList(),
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("record_requests") val recordRequests: Boolean = false,
    @Serializable(SecretSerializer::class) val secret: Secret,
) {
    fun meta() = ApiKey(id, name, prefix, scopes, null, expiresAt, createdAt, recordRequests)
}

@Serializable
data class ApiKeyRequest(
    val id: String,
    @SerialName("created_at") val createdAt: String = "",
    val method: String = "",
    val path: String = "",
    val query: String = "",
    val status: Int = 0,
    @SerialName("duration_ms") val durationMs: Int = 0,
    val replayed: Boolean = false,
)

@Serializable
data class Webhook(
    val id: String,
    val url: String = "",
    val description: String = "",
    val events: List<String> = emptyList(),
    @SerialName("header_names") val headerNames: List<String> = emptyList(),
    val enabled: Boolean = true,
    val verified: Boolean = true,
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
data class WebhookCreated(
    val id: String,
    val url: String = "",
    val description: String = "",
    val events: List<String> = emptyList(),
    @SerialName("header_names") val headerNames: List<String> = emptyList(),
    val enabled: Boolean = true,
    val verified: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @Serializable(SecretSerializer::class) val secret: Secret,
) {
    fun meta() = Webhook(id, url, description, events, headerNames, enabled, verified, createdAt)
}

@Serializable
data class WebhookDelivery(
    val id: String,
    @SerialName("event_type") val eventType: String = "",
    val status: String = "",
    val attempts: Int = 0,
    @SerialName("response_code") val responseCode: Int? = null,
    @SerialName("duration_ms") val durationMs: Int? = null,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class AuditActor(val type: String = "", val user: UserRef? = null)

@Serializable
data class AuditEntry(
    val id: String,
    val actor: AuditActor = AuditActor(),
    val action: String = "",
    @SerialName("entity_type") val entityType: String = "",
    @SerialName("entity_id") val entityId: String? = null,
    val data: JsonElement = JsonNull,
    val ip: String = "",
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class AiClientConnection(
    val id: String,
    val name: String = "",
    @SerialName("client_name") val clientName: String = "",
    @SerialName("user_name") val userName: String = "",
    val scopes: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("last_used_at") val lastUsedAt: String? = null,
)

@Serializable
data class AiClientConnections(val data: List<AiClientConnection> = emptyList())

@Serializable
data class AiClientServer(val url: String = "")

object ApiKeyScopes {
    val ALL = listOf("tickets:read", "tickets:write", "contacts:read", "contacts:write", "kb:read", "kb:write", "changelog:read", "changelog:write", "wiki:read", "wiki:write", "settings:read", "settings:write", "realtime", "collab:draft")
}
