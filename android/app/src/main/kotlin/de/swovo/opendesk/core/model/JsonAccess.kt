package de.swovo.opendesk.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Reading opaque JSON the way the iOS `JSONValue` does: a missing or mistyped member is null, never a throw. */
operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)?.takeIf { it !is JsonNull }

val JsonElement?.string: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
val JsonElement?.bool: Boolean? get() = (this as? JsonPrimitive)?.booleanOrNull
val JsonElement?.int: Int? get() = (this as? JsonPrimitive)?.intOrNull
val JsonElement?.array: List<JsonElement>? get() = (this as? JsonArray)?.toList()
val JsonElement?.obj: Map<String, JsonElement>? get() = (this as? JsonObject)
