package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

// What the ticket view reads beyond `Ticket` and `Message` (contracts/api.md "Threads", "Drafts", "Links",
// "Ticket panels", "Mailboxes", "Search"). Every member the app can live without has a default.

@Serializable
enum class ThreadStatus {
    @SerialName("open") Open,
    @SerialName("closed") Closed,
}

/** A side conversation: an email thread with someone outside the customer's, kept on the ticket. */
@Serializable
data class SideThread(
    val id: String,
    @SerialName("ticket_id") val ticketId: String = "",
    val subject: String = "",
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    @SerialName("mailbox_id") val mailboxId: String? = null,
    val status: ThreadStatus = ThreadStatus.Open,
    @SerialName("include_history") val includeHistory: Boolean = false,
    @SerialName("created_by") val createdBy: UserRef? = null,
    @SerialName("message_count") val messageCount: Int = 0,
    @SerialName("last_message_at") val lastMessageAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
) {
    val displaySubject: String get() = subject.ifEmpty { "(no subject)" }
}

@Serializable
data class SideThreadCreated(val thread: SideThread, val message: Message? = null)

@Serializable
data class SharedDraftBy(val type: String = "", val name: String = "", val user: UserRef? = null)

/** The ticket's shared draft: what a teammate or the AI staged for the next reply. */
@Serializable
data class SharedDraft(
    @SerialName("ticket_id") val ticketId: String = "",
    @SerialName("body_html") val bodyHtml: String = "",
    @SerialName("body_text") val bodyText: String = "",
    val by: SharedDraftBy = SharedDraftBy(),
    @SerialName("updated_at") val updatedAt: String? = null,
) {
    val text: String get() = bodyText.ifEmpty { de.swovo.opendesk.core.support.HtmlText.toPlain(bodyHtml) }
}

@Serializable
data class SharedDraftEnvelope(val draft: SharedDraft? = null)

@Serializable
data class TicketLink(
    val id: String,
    @SerialName("ticket_id") val ticketId: String = "",
    @SerialName("integration_id") val integrationId: String? = null,
    val provider: String = "",
    val url: String = "",
    val title: String = "",
    @SerialName("actor_type") val actorType: String = "",
    @SerialName("created_by") val createdBy: UserRef? = null,
    @SerialName("created_at") val createdAt: String? = null,
)

/** `{html}`, `{body_html}` or `{full_html}`: the answer of the render and original routes. */
@Serializable
data class HtmlResult(
    val html: String? = null,
    @SerialName("body_html") val bodyHtml: String? = null,
    @SerialName("full_html") val fullHtml: String? = null,
) {
    val value: String get() = html ?: fullHtml ?: bodyHtml ?: ""
}

@Serializable
data class PersonalReplies(val enabled: Boolean? = null, @SerialName("reply_to") val replyTo: String? = null, val accounts: String = "")

/** What a mailbox keeps per alias: its From name, brand, and whether replies go out From it (`verified`, `unverified`, `unknown`). */
@Serializable
data class AliasSettings(
    @SerialName("display_name") val displayName: String = "",
    @SerialName("brand_id") val brandId: String? = null,
    @SerialName("send_as") val sendAs: String = "unknown",
)

/** An address a reply can go out from: a ticket inbox (`GET /v1/mailboxes`). */
@Serializable
data class ReplyAddress(
    val id: String,
    val name: String = "",
    val email: String = "",
    @SerialName("display_name") val displayName: String = "",
    val aliases: List<String> = emptyList(),
    val sending: String = "",
    val status: String = "active",
    @SerialName("team_id") val teamId: String? = null,
    @SerialName("private") val isPrivate: Boolean = false,
    @SerialName("personal_replies") val personalReplies: PersonalReplies? = null,
    @SerialName("outbound_kind") val outboundKind: String = "",
    @SerialName("from_name_format") val fromNameFormat: String = "",
    @SerialName("brand_id") val brandId: String? = null,
    @SerialName("alias_settings") val aliasSettings: Map<String, AliasSettings> = emptyMap(),
    /** The address our mail is forwarded in at; reply all never copies it. */
    @SerialName("forwarding_address") val forwardingAddress: String? = null,
) {
    val label: String get() = displayName.ifEmpty { name.ifEmpty { email } }
    val canSend: Boolean get() = sending != "system_off"
}

@Serializable
data class TemplatePreview(val subject: String = "", val html: String = "", val problems: List<String> = emptyList())

@Serializable
data class TicketVariables(val values: Map<String, String> = emptyMap(), @SerialName("signature_html") val signatureHtml: String = "")

@Serializable
data class SearchResults(
    val tickets: List<Ticket> = emptyList(),
    val contacts: List<ContactSummary> = emptyList(),
    /** Each kind only with its read scope; an older answer has neither. */
    val articles: List<KbArticle> = emptyList(),
    @SerialName("wiki_pages") val wikiPages: List<WikiSearchHit> = emptyList(),
)

@Serializable
data class ContactSummary(
    val id: String,
    val email: String? = null,
    val name: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
) {
    val displayName: String get() = name.ifEmpty { email ?: "Unknown" }
}

/** A contact as the ticket's details show it (`GET /v1/contacts/{id}`). */
@Serializable
data class ContactDetail(
    val id: String,
    val email: String? = null,
    val name: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val phone: String? = null,
    val company: CompanyRef? = null,
    val notes: String? = null,
    val tags: List<TagRef> = emptyList(),
    @SerialName("created_at") val createdAt: String? = null,
) {
    val displayName: String get() = name.ifEmpty { email ?: "Unknown" }
}

@Serializable
data class CompanyRef(val id: String = "", val name: String = "", val domain: String = "", @SerialName("avatar_url") val avatarUrl: String? = null)

/** One custom field's definition (`GET /v1/fields`): how the details pane edits a ticket's value. */
@Serializable
data class CustomFieldDef(
    val id: String = "",
    val key: String,
    val name: String = "",
    val type: String = "text",
    val options: List<FieldOption> = emptyList(),
    @SerialName("applies_to") val appliesTo: List<String>? = null,
    val archived: Boolean? = null,
    val position: Int? = null,
) {
    val isCheckbox: Boolean get() = type == "checkbox"
    val isSelect: Boolean get() = type == "select" || type == "multiselect"
}

@Serializable
data class FieldOption(val id: String = "", val label: String = "", val color: String? = null)

// MARK: Ticket panels (contracts/integrations.md "The http panel"), read-only.

@Serializable
data class TicketPanel(
    val id: String,
    val kind: String = "",
    val name: String = "",
    val host: String = "",
    val enabled: Boolean = true,
    val position: Int = 0,
)

@Serializable
data class PanelSectionItem(val label: String = "", val value: String = "", val url: String? = null)

@Serializable
data class PanelSection(val title: String = "", val items: List<PanelSectionItem> = emptyList())

/** A panel's answer. `blocks` are read generically (see [PanelCard]); the shapes a provider adds later never fail the card. */
@Serializable
data class TicketPanelData(
    @SerialName("panel_id") val panelId: String = "",
    val state: String = "",
    val message: String = "",
    val sections: List<PanelSection> = emptyList(),
    val blocks: List<JsonElement> = emptyList(),
    @SerialName("fetched_at") val fetchedAt: String? = null,
) {
    val cards: List<PanelCard> get() = blocks.mapNotNull(PanelCard::from)
}

/** One readable block of a panel: a title, a subtitle and label/value rows. The https link a card carries is [url]. */
data class PanelCard(val id: String?, val title: String, val subtitle: String?, val url: String?, val collapsed: Boolean, val rows: List<Pair<String, String>>) {
    val key: String get() = id ?: title
    val hasBody: Boolean get() = rows.isNotEmpty()

    companion object {
        fun from(block: JsonElement): PanelCard? {
            if (block is JsonNull) return null
            val type = block["type"].string
            val title = block["title"].string ?: block["text"].string ?: return null
            val rows = buildList {
                for (list in listOf("fields", "footer")) block[list].array.orEmpty().forEach { f ->
                    val label = f["label"].string ?: return@forEach
                    add(label to (readValue(f["value"]) ?: ""))
                }
                block["lines"].array.orEmpty().forEach { l -> l["title"].string?.let { add(it to (readValue(l["value"]) ?: l["subtitle"].string ?: "")) } }
            }
            if (type != null && type !in setOf("card", "fields", "list", "note")) return null
            return PanelCard(block["id"].string, title, block["subtitle"].string, block["url"].string, block["collapsed"].bool ?: false, rows)
        }

        private fun readValue(value: JsonElement?): String? = value.string
            ?: value["text"].string ?: value["value"].string
            ?: value["amount"].string?.let { amount -> amount + (value["currency"].string?.let { " $it" } ?: "") }
            ?: (value as? kotlinx.serialization.json.JsonPrimitive)?.content
    }
}

/** The whole list counted by the server (`GET /v1/tickets/summary`); `complete` is false, with every count 0, when it did not count it. */
@Serializable
data class TicketListSummary(
    val complete: Boolean = false,
    val total: Int = 0,
    val awaiting: Int = 0,
    val urgent: Int = 0,
    val overdue: Int = 0,
    @SerialName("due_soon") val dueSoon: Int = 0,
)

/** What a bulk change answers: how many tickets changed or went. */
@Serializable
data class BulkResult(val updated: Int = 0, val deleted: Int = 0)
