package de.swovo.opendesk.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.Json
import java.time.Instant

/** `GET /v1/tickets/{id}/whatsapp`: the number the ticket's answers go out from, and the 24 hour window (contracts/whatsapp.md). */
@Serializable
data class WhatsAppTicketState(
    @SerialName("connection_id") val connectionId: String? = null,
    @SerialName("connection_name") val connectionName: String = "",
    @SerialName("display_phone_number") val displayPhoneNumber: String = "",
    @SerialName("window_open") val windowOpen: Boolean = false,
    @SerialName("window_closes_at") val windowClosesAt: String? = null,
)

@Serializable
data class WhatsAppButton(val type: String? = null, val text: String? = null, val url: String? = null)

/** A synced template: the synced row holds its buttons as an array, an older one as JSON text, a template with none as null. */
object WhatsAppButtonsSerializer : JsonTransformingSerializer<List<WhatsAppButton>>(ListSerializer(WhatsAppButton.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when {
        element is JsonNull -> JsonArray(emptyList())
        element is JsonPrimitive && element.isString -> runCatching { Json.parseToJsonElement(element.content) }.getOrNull()?.takeIf { it is JsonArray } ?: JsonArray(emptyList())
        else -> element
    }
}

@Serializable
data class WhatsAppTemplate(
    val id: String,
    @SerialName("connection_id") val connectionId: String = "",
    val name: String = "",
    val language: String = "",
    val category: String = "",
    /** Meta's: APPROVED, PENDING, REJECTED, PAUSED. */
    val status: String = "",
    /** "", TEXT, IMAGE, VIDEO, DOCUMENT or a kind this app cannot fill (LOCATION). */
    @SerialName("header_type") val headerType: String = "",
    @SerialName("header_content") val headerContent: String = "",
    @SerialName("body_content") val bodyContent: String = "",
    @SerialName("footer_content") val footerContent: String = "",
    @Serializable(with = WhatsAppButtonsSerializer::class) val buttons: List<WhatsAppButton> = emptyList(),
) {
    fun buttonList(): List<WhatsAppButton> = buttons
}

/** The ticket's WhatsApp window: a free-form reply goes out only while it is open; a template may go out any time. */
object WhatsAppWindow {
    enum class Mode { Open, Closed, Disconnected }

    fun closesAtMs(state: WhatsAppTicketState): Long? = state.windowClosesAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    /** A free-form reply may go out now: a number is connected, the server says open, and the phone's clock has not passed the end. */
    fun open(state: WhatsAppTicketState, nowMs: Long): Boolean {
        val ends = closesAtMs(state) ?: return false
        return state.connectionId != null && state.windowOpen && nowMs < ends
    }

    fun mode(state: WhatsAppTicketState, nowMs: Long): Mode = when {
        state.connectionId == null -> Mode.Disconnected
        open(state, nowMs) -> Mode.Open
        else -> Mode.Closed
    }

    /** Milliseconds until the window closes, for the one wake the store sets; null when there is nothing to wait for. */
    fun wakeAtMs(state: WhatsAppTicketState, nowMs: Long): Long? {
        if (state.connectionId == null || !state.windowOpen) return null
        val ends = closesAtMs(state) ?: return null
        return (ends - nowMs).takeIf { it > 0 }
    }
}

/** The words for what the template and free-form WhatsApp routes refuse (contracts/whatsapp.md). */
object WhatsAppRefusal {
    fun words(code: String?): String? = when (code) {
        "whatsapp_no_conversation" -> "This ticket has no WhatsApp conversation to answer in."
        "whatsapp_disconnected" -> "This WhatsApp number is not connected. An admin can connect it again in Settings."
        "whatsapp_window_closed" -> "The 24 hour WhatsApp reply window has closed. Send a template, or wait for the customer to message again."
        "not_whatsapp_ticket" -> "This ticket is not a WhatsApp conversation."
        "whatsapp_template_not_approved" -> "This template is no longer approved at Meta, so it cannot be sent."
        "whatsapp_template_params_missing" -> "Fill in every placeholder of the template before sending."
        "whatsapp_template_header_unsupported" -> "This template has a header the app cannot send."
        "whatsapp_template_file_missing" -> "The header file is missing. Choose it again."
        "whatsapp_template_file_unsupported" -> "The header file does not fit this template. Check its type and size."
        "validation_failed" -> "The template could not be sent as filled in. Check the values and try again."
        else -> null
    }
}
