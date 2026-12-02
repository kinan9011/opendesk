package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.net.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoDirectoryAreaTest {
    private val rig = DemoRig(DemoBackend.create(strict = true))
    private fun get(path: String) = rig.raw("GET", path).use { it.body.string() }
    private fun contacts(query: String = "") = ApiJson.decodeFromString(Page.serializer(Contact.serializer()), get("contacts$query")).data

    @Test fun contactsAreSearchedByNameEmailAndCompanyAndSortedAsAsked() {
        assertEquals(listOf("Ana Ferreira"), contacts("?q=ferreira").map { it.name })
        assertTrue(contacts("?q=lantern").all { it.company?.name == "Lantern Works" })
        assertEquals(contacts().map { it.name }.sortedBy { it.lowercase() }, contacts("?sort=name").map { it.name })
    }

    @Test fun aContactCountsItsTicketsAndSpamIsNotOne() {
        // Kai Sorensen has one real ticket and one spam one.
        assertEquals(1, contacts().first { it.id == "con-4" }.ticketCount)
        assertEquals(1, ApiJson.decodeFromString(Page.serializer(de.swovo.opendesk.core.model.Ticket.serializer()), get("contacts/con-4/tickets")).data.let { it.size })
    }

    @Test fun anEditIsKeptAndADeleteRemovesTheContactEverywhere() {
        rig.raw("PATCH", "contacts/con-3", """{"name":"Inés Moreno","phone":"+49 30 5550 0000"}""").use { assertEquals(200, it.code) }
        assertEquals("Inés Moreno", contacts("?q=moreno").single().name)
        rig.raw("DELETE", "contacts/con-3").use { assertEquals(204, it.code) }
        assertFalse(contacts().any { it.id == "con-3" })
        rig.raw("GET", "contacts/con-3").use { assertEquals(404, it.code) }
    }

    @Test fun aNewContactNeedsANameOrAnEmailAndASecondWithTheSameEmailIsRefused() {
        rig.raw("POST", "contacts", """{"name":"","email":""}""").use { assertEquals(422, it.code) }
        rig.raw("POST", "contacts", """{"name":"Pat Lee","email":"pat.lee@somewhere.example"}""").use { assertEquals(201, it.code) }
        rig.raw("POST", "contacts", """{"name":"Pat Again","email":"PAT.LEE@somewhere.example"}""").use {
            assertEquals(409, it.code)
        }
    }

    @Test fun companiesCountTheirContactsAndSortByThem() {
        val rows = ApiJson.decodeFromString(Page.serializer(Company.serializer()), get("companies?sort=-contacts")).data
        assertEquals(rows.sortedByDescending { it.contactCount }.map { it.id }, rows.map { it.id })
        assertEquals(2, rows.first { it.id == "co-1" }.contactCount)
    }

    @Test fun tagsAreTheEntitysOwn() {
        assertTrue(get("tags?applies_to=contacts").contains("VIP"))
        assertFalse(get("tags?applies_to=contacts").contains("Billing"))
        assertTrue(get("tags?applies_to=companies").contains("Prospect"))
        assertTrue(get("tags?archived=false&applies_to=tickets").contains("Billing"))
    }

    @Test fun aTicketsCompanyIsTheOneTheDirectoryGivesItsContact() {
        val world = DemoWorld()
        for (c in contacts()) assertEquals("${c.id}'s company in the directory and in the ticket filters", c.company?.id, world.companyIdOf(c.email))
    }
}
