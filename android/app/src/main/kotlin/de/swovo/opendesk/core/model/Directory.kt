package de.swovo.opendesk.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

// Contacts and companies (contracts/api.md). Names and notes are customer data: memory only, never in saved state or logs.

@Serializable
data class Contact(
    val id: String,
    val email: String? = null,
    val name: String = "",
    val phone: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val company: CompanyRef? = null,
    @SerialName("external_id") val externalId: String? = null,
    val notes: String = "",
    val tags: List<TagRef> = emptyList(),
    val fields: JsonObject = JsonObject(emptyMap()),
    /** The contact's other addresses ("Contact emails"). */
    val emails: List<String> = emptyList(),
    val blocked: Boolean = false,
    @SerialName("ticket_count") val ticketCount: Int = 0,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String? = null,
) {
    val displayName: String get() = name.ifEmpty { email ?: "Unknown" }
}

@Serializable
data class Company(
    val id: String,
    val name: String = "",
    val domain: String = "",
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val notes: String = "",
    val tags: List<TagRef> = emptyList(),
    val fields: JsonObject = JsonObject(emptyMap()),
    @SerialName("contact_count") val contactCount: Int = 0,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String? = null,
) {
    val ref: CompanyRef get() = CompanyRef(id, name, domain)
}

enum class DirectoryEntity(val path: String, val fieldEntity: String, val tagScope: String) {
    Contact("v1/contacts", "contact", "contacts"), Company("v1/companies", "company", "companies")
}

enum class ContactSort(val wire: String) { Recent("-created"), Name("name") }
enum class CompanySort(val wire: String) { Name("name"), Contacts("-contacts"), Updated("-updated") }

/** What a create or an edit sends: only the members set, `null` clears. Text is trimmed. */
class DirectoryPatch {
    private val values = linkedMapOf<String, JsonElement>()
    val isEmpty: Boolean get() = values.isEmpty()
    fun text(key: String, value: String, clearsWhenEmpty: Boolean = false): DirectoryPatch = apply {
        val trimmed = value.trim()
        values[key] = if (trimmed.isEmpty() && clearsWhenEmpty) JsonNull else JsonPrimitive(trimmed)
    }
    fun flag(key: String, value: Boolean): DirectoryPatch = apply { values[key] = JsonPrimitive(value) }
    fun tags(names: List<String>): DirectoryPatch = apply { values["tags"] = buildJsonArray { names.forEach { add(JsonPrimitive(it)) } } }
    fun company(id: String?): DirectoryPatch = apply { values["company_id"] = id?.let { JsonPrimitive(it) } ?: JsonNull }
    /** One custom field's value (`null` clears it); several calls merge into one `fields` object. */
    fun field(key: String, value: JsonElement?): DirectoryPatch = apply {
        val old = (values["fields"] as? JsonObject)?.toMap().orEmpty()
        values["fields"] = JsonObject(old + (key to (value ?: JsonNull)))
    }
    fun json(): JsonObject = JsonObject(values.toMap())
}
