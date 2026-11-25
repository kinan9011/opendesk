package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.support.Secret
import de.swovo.opendesk.core.support.SecretSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// Shapes from contracts/ai.md. Everything the AI does is shown as Ollie. Whatever the model wrote is untrusted text:
// it is rendered as plain or safe-markdown text only (core/support/SafeMarkdown.kt), never as HTML.

@Serializable
data class AIFeatures(
    val enabled: Boolean? = null,
    val assistant: Boolean? = null,
    @SerialName("widget_answers") val widgetAnswers: Boolean? = null,
    @SerialName("auto_triage") val autoTriage: Boolean? = null,
)

@Serializable
data class AIConfig(
    val enabled: Boolean = false,
    @SerialName("assistant_name") val assistantName: String? = null,
    val features: AIFeatures? = null,
) {
    val assistantOn: Boolean get() = enabled && (features?.enabled ?: true) && (features?.assistant ?: true)
    companion object { val Off = AIConfig() }
}

@Serializable
data class AISummary(
    val text: String = "",
    val summary: String = "",
    @SerialName("key_points") val keyPoints: List<String> = emptyList(),
    val sentiment: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
) {
    val body: String get() = text.ifEmpty { summary }
}

enum class SuggestionField(val wire: String) { Priority("priority"), Severity("severity"), Labels("labels"), Team("team"), Spam("spam") }

/** What Ollie suggests for one field of a ticket (`ticket.custom.ai_suggestions`); the value is shown as text and applied through the ticket patch. */
data class AISuggestion(val field: SuggestionField, val value: JsonElement, val confidence: Double?) {
    /** The change that accepting this suggestion makes to the ticket, or null when it has no usable value. */
    fun toPatch(): TicketPatch? {
        val text = (value as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
        return when (field) {
            SuggestionField.Priority -> Priority.entries.firstOrNull { it.name.equals(text, true) }?.let { TicketPatch(priority = it) }
            SuggestionField.Severity -> Severity.entries.firstOrNull { it.name.equals(text, true) }?.let { TicketPatch(severity = Ref.Set(it)) }
            SuggestionField.Team -> text?.takeIf(de.swovo.opendesk.core.support.Ids::ok)?.let { TicketPatch(teamId = Ref.Set(it)) }
            SuggestionField.Spam -> if ((value as? kotlinx.serialization.json.JsonPrimitive)?.content == "true") TicketPatch(spam = true) else null
            SuggestionField.Labels -> {
                val names = when (value) {
                    is kotlinx.serialization.json.JsonArray -> value.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { n -> n.isNotBlank() } }
                    else -> listOfNotNull(text?.takeIf { it.isNotBlank() })
                }
                names.takeIf { it.isNotEmpty() }?.let { TicketPatch(addTags = it) }
            }
        }
    }

    companion object {
        fun all(custom: JsonObject?): List<AISuggestion> {
            val obj = custom?.get("ai_suggestions") as? JsonObject ?: return emptyList()
            return SuggestionField.entries.mapNotNull { f ->
                val entry = obj[f.wire] as? JsonObject ?: return@mapNotNull null
                val value = entry["value"] ?: return@mapNotNull null
                if (value is kotlinx.serialization.json.JsonNull) return@mapNotNull null
                if (f == SuggestionField.Spam && (value as? kotlinx.serialization.json.JsonPrimitive)?.content == "false") return@mapNotNull null
                AISuggestion(f, value, (entry["confidence"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull())
            }
        }
    }
}

@Serializable
data class KBSource(@SerialName("article_id") val articleId: String = "", val title: String = "", val url: String = "")

@Serializable
data class AIDraft(
    @SerialName("body_html") val bodyHtml: String = "",
    @SerialName("body_text") val bodyText: String = "",
    val sources: List<KBSource> = emptyList(),
)

@Serializable
data class AIAnswer(@SerialName("answer_html") val answerHtml: String = "", val sources: List<KBSource> = emptyList())

@Serializable
data class SuggestedReply(
    val id: String,
    @SerialName("ticket_id") val ticketId: String = "",
    @SerialName("message_id") val messageId: String? = null,
    @SerialName("body_html") val bodyHtml: String = "",
    val status: String = "pending",
) {
    val isPending: Boolean get() = status == "pending"
}

@Serializable
data class SuggestedReplyEnvelope(@SerialName("suggested_reply") val suggestedReply: SuggestedReply? = null)

// MARK: Ollie, the assistant

@Serializable
data class AssistantSession(
    val id: String,
    val title: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class AssistantRef(val kind: String = "", val id: String = "", val label: String = "", val number: Int? = null)

@Serializable
data class AssistantPeerUser(val id: String = "", val name: String = "", @SerialName("avatar_url") val avatarUrl: String? = null)

@Serializable
data class AssistantStepPeer(val user: AssistantPeerUser = AssistantPeerUser(), val result: String = "", val sources: Int? = null)

@Serializable
data class PreviewChange(val field: String = "", val from: String? = null, val to: String? = null)

/** What an approval would do, all of it: the card shows every member ([arguments] included), so nothing runs that was not on it. */
@Serializable
data class ApprovalPreview(
    val title: String = "",
    val summary: String? = null,
    val changes: List<PreviewChange>? = null,
    val body: String? = null,
    val targets: List<AssistantRef>? = null,
    val total: Int? = null,
    val external: Boolean? = null,
    val system: String? = null,
    val arguments: String? = null,
    val omitted: Int? = null,
    val clipped: Boolean? = null,
)

@Serializable
data class AssistantStep(
    val id: String,
    val tool: String? = null,
    val label: String? = null,
    val status: String = "running",
    val summary: String? = null,
    val refs: List<AssistantRef>? = null,
    @SerialName("action_id") val actionId: String? = null,
    val auto: Boolean? = null,
    val preview: ApprovalPreview? = null,
    val peer: AssistantStepPeer? = null,
)

/** A proposal waiting for a decision. The token is a [Secret] (it reaches only the decision request), so printing the approval never shows it. */
@Serializable
data class AssistantApproval(
    @SerialName("action_id") val actionId: String,
    @SerialName("call_id") val callId: String? = null,
    val tool: String? = null,
    val preview: ApprovalPreview = ApprovalPreview(),
    @Serializable(with = SecretSerializer::class) val token: Secret = Secret(""),
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class AssistantPageContext(
    val page: String = "other",
    val path: String? = null,
    @SerialName("ticket_id") val ticketId: String? = null,
    val folder: String? = null,
    @SerialName("view_id") val viewId: String? = null,
)

@Serializable
data class AssistantItem(
    val role: String = "assistant",
    val text: String = "",
    val steps: List<AssistantStep>? = null,
    val context: AssistantPageContext? = null,
)

@Serializable
data class AssistantTip(val key: String, val text: String = "", val prompt: String = "", val severity: String = "low", val count: Int? = null)

@Serializable
data class AssistantTips(val tips: List<AssistantTip> = emptyList())

@Serializable
data class AssistantTranscript(val session: AssistantSession, val items: List<AssistantItem> = emptyList(), val approval: AssistantApproval? = null)

@Serializable
data class AssistantRunResult(
    val session: AssistantSession? = null,
    val text: String? = null,
    val steps: List<AssistantStep>? = null,
    val approval: AssistantApproval? = null,
    val status: String? = null,
)

@Serializable
data class AITranslation(val html: String? = null, val text: String? = null, @SerialName("source_language") val sourceLanguage: String? = null)
