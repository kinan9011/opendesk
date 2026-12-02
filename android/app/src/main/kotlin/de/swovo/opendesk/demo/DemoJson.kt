package de.swovo.opendesk.demo

import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Answers in the shapes of contracts/api.md, built from the app's own models so what the demo says is what the app decodes. */
internal fun <T> one(serializer: KSerializer<T>, value: T, status: Int = 200) = DemoBackend.Reply(status, ApiJson.encodeToJsonElement(serializer, value))

internal fun <T> many(serializer: KSerializer<T>, items: List<T>, next: String? = null) = DemoBackend.Reply(
    200, JsonObject(buildMap {
        put("data", ApiJson.encodeToJsonElement(ListSerializer(serializer), items))
        if (next != null) put("next_cursor", JsonPrimitive(next))
    }),
)

internal fun obj(vararg pairs: Pair<String, JsonElement>) = DemoBackend.Reply(200, JsonObject(mapOf(*pairs)))
internal val noContent = DemoBackend.Reply(204, null)

/** The top-level keys of the request body (empty when it has none). */
internal val DemoBackend.Call.fields: JsonObject get() = body as? JsonObject ?: JsonObject(emptyMap())
internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
internal fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.texts(key: String): List<String>? = (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
internal fun problem(status: Int, code: String, detail: String): Nothing = throw DemoBackend.Failure(status, code, detail)
