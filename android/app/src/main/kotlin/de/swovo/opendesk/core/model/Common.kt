package de.swovo.opendesk.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A list answer: `{data, next_cursor}`, or a bare array (contracts/api.md). */
@Serializable(PageSerializer::class)
data class Page<T>(val data: List<T>, val nextCursor: String? = null)

class PageSerializer<T>(item: KSerializer<T>) : KSerializer<Page<T>> {
    private val body = PageBody.serializer(item)
    override val descriptor = body.descriptor
    override fun serialize(encoder: Encoder, value: Page<T>) =
        encoder.encodeSerializableValue(body, PageBody(value.data, value.nextCursor))

    override fun deserialize(decoder: Decoder): Page<T> {
        val input = decoder as JsonDecoder
        val element = input.decodeJsonElement()
        val object_ = if (element is JsonArray) buildJsonObject { put("data", element) } else element
        val parsed = input.json.decodeFromJsonElement(body, object_)
        return Page(parsed.data, parsed.nextCursor)
    }
}

@Serializable
internal data class PageBody<T>(val data: List<T> = emptyList(), @SerialName("next_cursor") val nextCursor: String? = null)

/** A 204 or any body the caller ignores. */
@Serializable
class EmptyBody

@Serializable
enum class Role {
    @SerialName("owner") Owner,
    @SerialName("admin") Admin,
    @SerialName("agent") Agent,
    @SerialName("viewer") Viewer;

    val canWrite: Boolean get() = this != Viewer
    val isAdmin: Boolean get() = this == Owner || this == Admin
}

@Serializable
enum class Availability {
    @SerialName("online") Online,
    @SerialName("away") Away,
    @SerialName("offline") Offline,
}

/** Builds a JSON object body from pairs; null values are left out. */
fun jsonBody(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
    for ((key, value) in pairs) when (value) {
        null -> Unit
        is String -> put(key, value)
        is Boolean -> put(key, value)
        is Number -> put(key, value)
        is JsonElement -> put(key, value)
        else -> error("unsupported body value")
    }
}
