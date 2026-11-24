package de.swovo.opendesk.core.realtime

import de.swovo.opendesk.core.model.string
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.support.Secret
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

/** One Phoenix frame (JSON serializer v2: `[join_ref, ref, topic, event, payload]`). */
data class PhoenixFrame(val joinRef: String?, val ref: String?, val topic: String, val event: String, val payload: JsonElement) {
    val text: String
        get() = JsonArray(
            listOf(joinRef?.let(::JsonPrimitive) ?: JsonNull, ref?.let(::JsonPrimitive) ?: JsonNull, JsonPrimitive(topic), JsonPrimitive(event), payload),
        ).toString()

    companion object {
        fun parse(text: String): PhoenixFrame? {
            val array = try {
                ApiJson.parseToJsonElement(text) as? JsonArray
            } catch (_: Exception) {
                null
            } ?: return null
            if (array.size != 5) return null
            val topic = array[2].string ?: return null
            val event = array[3].string ?: return null
            return PhoenixFrame(array[0].string, array[1].string, topic, event, array[4])
        }
    }
}

/**
 * Where a socket connects and the token it presents. The token rides in `Sec-WebSocket-Protocol`
 * as the `phoenix` client's `authToken` does, never in the URL (contracts/realtime.md):
 * `phoenix, base64url.bearer.phx.<unpadded base64>`.
 */
class SocketEndpoint(val url: String, private val token: Secret) {
    /** The `Sec-WebSocket-Protocol` request header value. */
    val protocolHeader: String
        get() = "phoenix, base64url.bearer.phx." + Base64.getEncoder().withoutPadding().encodeToString(token.reveal().toByteArray())

    override fun toString(): String = "SocketEndpoint(***)"
}

/** What the socket tells its owner. */
sealed interface SocketSignal {
    data object Connecting : SocketSignal
    data object Open : SocketSignal
    data object Closed : SocketSignal
    data class Joined(val topic: String, val ok: Boolean, val response: JsonElement, val rejoin: Boolean) : SocketSignal
    data class Message(val frame: PhoenixFrame) : SocketSignal
}

