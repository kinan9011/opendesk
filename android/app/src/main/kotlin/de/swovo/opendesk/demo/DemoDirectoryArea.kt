package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.CompanyRef
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.ContactDetail
import de.swovo.opendesk.core.model.Tag
import de.swovo.opendesk.core.model.TagRef
import de.swovo.opendesk.core.model.Ticket
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicInteger

/** Contacts and companies: lists with search and sort, one record, edits, new records, deletes and a contact's tickets. */
internal class DemoDirectoryArea(private val world: DemoWorld, private val ticketsOf: (String) -> List<Ticket>) : DemoBackend.Area {
    private val serial = AtomicInteger(100)
    private val contactTags = listOf(Tag("tag-vip", "VIP", "#7048e8", appliesTo = listOf("contacts")), Tag("tag-partner", "Partner", "#2563eb", appliesTo = listOf("contacts")))
    private val companyTags = listOf(Tag("tag-customer", "Customer", "#16a34a", appliesTo = listOf("companies")), Tag("tag-prospect", "Prospect", "#d97706", appliesTo = listOf("companies")))

    private val companies = mutableListOf(
        company("co-1", "Orchard Studios", "orchard.example", 2), company("co-2", "Lantern Works", "lanternworks.example", 3), company("co-3", "Quayside Foods", "quayside.example", 5),
        company("co-4", "Birch Lane Books", "birchlane.example", 9), company("co-5", "Tidepool Labs", "tidepool.example", 12), company("co-6", "Harborview Dental", "harborview.example", 20),
    )
    private fun company(id: String, name: String, domain: String, daysAgo: Int) = Company(id, name, domain, notes = "", tags = if (id <= "co-3") listOf(companyTags[0].ref) else listOf(companyTags[1].ref), contactCount = 0, createdAt = world.iso(daysAgo * 24.0), updatedAt = world.iso(daysAgo * 12.0))

    private val contacts = world.people.mapIndexed { i, p ->
        val domain = p.email.orEmpty().substringAfter('@')
        val co = companies.firstOrNull { it.domain == domain }
        Contact(
            id = p.id, email = p.email, name = p.name, phone = if (i % 3 == 0) "+49 30 5550 01%02d".format(i) else "", company = co?.let { CompanyRef(it.id, it.name, it.domain) },
            notes = if (i == 0) "Prefers email. Billing contact for Orchard Studios." else "", tags = if (i % 4 == 0) listOf(contactTags[0].ref) else emptyList(), emails = emptyList(), createdAt = world.iso((i + 1) * 30.0),
            updatedAt = world.iso((i + 1) * 20.0),
        )
    }.toMutableList()

    private fun withCounts(c: Contact) = c.copy(ticketCount = ticketsOf(c.id).size)
    private fun withContacts(c: Company) = c.copy(contactCount = contacts.count { it.company?.id == c.id })

    private fun <T> page(items: List<T>, call: DemoBackend.Call, serializer: kotlinx.serialization.KSerializer<T>): DemoBackend.Reply {
        val offset = call.query["cursor"]?.toIntOrNull() ?: 0
        val limit = (call.query["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 100)
        val slice = items.drop(offset).take(limit)
        return many(serializer, slice, if (offset + slice.size < items.size) (offset + slice.size).toString() else null)
    }

    private fun tagsOf(f: JsonObject, all: List<Tag>): List<TagRef>? = f.texts("tags")?.mapNotNull { id -> all.firstOrNull { it.id == id }?.ref }

    @Synchronized
    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        if (call.match("GET", "tags") != null) {
            when (call.query["applies_to"]) { "contacts" -> return many(Tag.serializer(), contactTags); "companies" -> return many(Tag.serializer(), companyTags) }
        }
        if (call.match("GET", "custom-fields") != null && call.query["entity"] in setOf("contact", "company")) return many(de.swovo.opendesk.core.model.CustomFieldDef.serializer(), emptyList())
        // Contacts.
        if (call.match("GET", "contacts") != null) {
            val q = call.query["q"].orEmpty().trim()
            var rows = contacts.filter { q.isEmpty() || it.name.contains(q, true) || it.email.orEmpty().contains(q, true) || it.company?.name.orEmpty().contains(q, true) }
            call.query["company_id"]?.let { id -> rows = rows.filter { it.company?.id == id } }
            rows = if (call.query["sort"] == "name") rows.sortedBy { it.name.lowercase() } else rows.sortedByDescending { it.createdAt }
            return page(rows.map(::withCounts), call, Contact.serializer())
        }
        if (call.match("POST", "contacts") != null) {
            val f = call.fields
            val email = f.text("email")?.trim().orEmpty()
            val name = f.text("name")?.trim().orEmpty()
            if (name.isEmpty() && email.isEmpty()) problem(422, "validation_failed", "A contact needs a name or an email.")
            if (email.isNotEmpty() && contacts.any { it.email.equals(email, true) }) problem(409, "conflict", "A contact with this email already exists.")
            val created = Contact(id = "con-${serial.incrementAndGet()}", email = email.ifEmpty { null }, name = name, phone = f.text("phone").orEmpty(), notes = f.text("notes").orEmpty(), createdAt = world.nowIso(), updatedAt = world.nowIso())
            contacts += created
            return one(Contact.serializer(), created, 201)
        }
        call.match("GET", "contacts/*/tickets")?.let { id -> find(id[0]); return page(ticketsOf(id[0]), call, Ticket.serializer()) }
        call.match("GET", "contacts/*")?.let { id -> return one(ContactDetail.serializer(), contactDetail(contacts[find(id[0])])) }
        call.match("PATCH", "contacts/*")?.let { id ->
            val i = find(id[0]); val f = call.fields; var c = contacts[i]
            if ("name" in f) c = c.copy(name = f.text("name").orEmpty().trim())
            if ("email" in f) c = c.copy(email = f.text("email")?.trim()?.ifEmpty { null })
            if ("phone" in f) c = c.copy(phone = f.text("phone").orEmpty().trim())
            if ("notes" in f) c = c.copy(notes = f.text("notes").orEmpty())
            if ("company_id" in f) c = c.copy(company = f.text("company_id")?.let { cid -> companies.firstOrNull { it.id == cid }?.let { CompanyRef(it.id, it.name, it.domain) } })
            tagsOf(f, contactTags)?.let { c = c.copy(tags = it) }
            contacts[i] = c.copy(updatedAt = world.nowIso())
            return one(Contact.serializer(), withCounts(contacts[i]))
        }
        call.match("DELETE", "contacts/*")?.let { id -> contacts.removeAt(find(id[0])); return noContent }
        // Companies.
        if (call.match("GET", "companies") != null) {
            val q = call.query["q"].orEmpty().trim()
            var rows = companies.filter { q.isEmpty() || it.name.contains(q, true) || it.domain.contains(q, true) }.map(::withContacts)
            rows = when (call.query["sort"]) { "-contacts" -> rows.sortedByDescending { it.contactCount }; "-updated" -> rows.sortedByDescending { it.updatedAt }; else -> rows.sortedBy { it.name.lowercase() } }
            return page(rows, call, Company.serializer())
        }
        if (call.match("POST", "companies") != null) {
            val name = call.fields.text("name")?.trim().orEmpty()
            if (name.isEmpty()) problem(422, "validation_failed", "A company needs a name.")
            val created = Company("co-${serial.incrementAndGet()}", name, call.fields.text("domain").orEmpty().trim(), createdAt = world.nowIso(), updatedAt = world.nowIso())
            companies += created
            return one(Company.serializer(), created, 201)
        }
        call.match("GET", "companies/*")?.let { id -> return one(Company.serializer(), withContacts(companies[findCompany(id[0])])) }
        call.match("PATCH", "companies/*")?.let { id ->
            val i = findCompany(id[0]); val f = call.fields; var c = companies[i]
            if ("name" in f) c = c.copy(name = f.text("name").orEmpty().trim())
            if ("domain" in f) c = c.copy(domain = f.text("domain").orEmpty().trim())
            if ("notes" in f) c = c.copy(notes = f.text("notes").orEmpty())
            tagsOf(f, companyTags)?.let { c = c.copy(tags = it) }
            companies[i] = c.copy(updatedAt = world.nowIso())
            return one(Company.serializer(), withContacts(companies[i]))
        }
        call.match("DELETE", "companies/*")?.let { id -> companies.removeAt(findCompany(id[0])); return noContent }
        return null
    }

    private fun contactDetail(c: Contact) = ContactDetail(c.id, c.email, c.name, c.avatarUrl, c.phone.ifEmpty { null }, c.company, c.notes.ifEmpty { null }, c.tags, c.createdAt)
    private fun find(id: String) = contacts.indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That contact does not exist.") }
    private fun findCompany(id: String) = companies.indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That company does not exist.") }
}
