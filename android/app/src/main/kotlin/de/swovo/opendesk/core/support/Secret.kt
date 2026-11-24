package de.swovo.opendesk.core.support

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * A credential held in memory: a token, a one-time code or a verifier. Printing it, logging it
 * or putting it in an exception shows `Secret(***)`; the value leaves only through [reveal],
 * where a request body, the sealed store or a comparison needs it.
 */
class Secret(private val value: String) {
    fun reveal(): String = value
    val isEmpty: Boolean get() = value.isEmpty()
    override fun toString(): String = "Secret(***)"
    override fun equals(other: Any?): Boolean = other is Secret && other.value == value
    override fun hashCode(): Int = value.hashCode()
}

/** Reads and writes a [Secret] as a plain JSON string (request bodies and server answers). */
object SecretSerializer : KSerializer<Secret> {
    override val descriptor = PrimitiveSerialDescriptor("de.swovo.opendesk.Secret", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Secret) = encoder.encodeString(value.reveal())
    override fun deserialize(decoder: Decoder): Secret = Secret(decoder.decodeString())
}
