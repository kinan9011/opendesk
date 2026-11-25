package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.stores.Desk
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TicketPatchTest {
    private val ticket = Desk.parse(Desk.ticketJson("t1", tags = listOf("vip", "billing")))
    private val ada = UserRef("u1", "Ada")
    private val members = listOf(Member(MemberUser("u2", "Bo", "bo@acme.com")))

    @Test fun absentMembersAreLeftOut() {
        assertEquals("{}", TicketPatch().toJson().toString())
        assertTrue(TicketPatch().isEmpty)
    }

    @Test fun clearIsAJsonNullAndSetIsTheValue() {
        val json = TicketPatch(assigneeId = Ref.Clear, teamId = Ref.Set("team-1"), severity = Ref.Clear, snoozedUntil = Ref.Set("2026-02-01T00:00:00Z")).toJson()
        assertEquals(JsonNull, json["assignee_id"])
        assertEquals(JsonPrimitive("team-1"), json["team_id"])
        assertEquals(JsonNull, json["severity"])
        assertEquals(JsonPrimitive("2026-02-01T00:00:00Z"), json["snoozed_until"])
    }

    @Test fun enumsAndListsUseTheWireNames() {
        val json = TicketPatch(status = TicketStatus.OnHold, priority = Priority.Urgent, severity = Ref.Set(Severity.Sev2), addTags = listOf("a"), removeTags = listOf("b"), spam = true, subject = "S").toJson()
        assertEquals("on_hold", (json["status"] as JsonPrimitive).content)
        assertEquals("urgent", (json["priority"] as JsonPrimitive).content)
        assertEquals("sev2", (json["severity"] as JsonPrimitive).content)
        assertEquals("""["a"]""", json["add_tags"].toString())
        assertEquals("""["b"]""", json["remove_tags"].toString())
        assertEquals(JsonPrimitive(true), json["spam"])
    }

    @Test fun appliedStatusClearsASnoozeUnlessOnHold() {
        val snoozed = ticket.copy(status = TicketStatus.OnHold, snoozedUntil = "2026-02-01T00:00:00Z")
        assertEquals(null, TicketPatch(status = TicketStatus.Open).applied(snoozed, ada, emptyList()).snoozedUntil)
        assertEquals("2026-02-01T00:00:00Z", TicketPatch(status = TicketStatus.OnHold).applied(snoozed, ada, emptyList()).snoozedUntil)
    }

    @Test fun appliedAssigneeComesFromMeOrAMember() {
        assertEquals("u1", TicketPatch.assign("u1").applied(ticket, ada, members).assignee?.id)
        assertEquals("Bo", TicketPatch.assign("u2").applied(ticket, ada, members).assignee?.name)
        assertEquals(null, TicketPatch.assign(null).applied(ticket.copy(assignee = ada), ada, members).assignee)
    }

    @Test fun appliedSnoozePutsTheTicketOnHold() {
        val next = TicketPatch(snoozedUntil = Ref.Set("2026-02-01T00:00:00Z")).applied(ticket, ada, members)
        assertEquals(TicketStatus.OnHold, next.status)
    }

    @Test fun appliedTagsAddAndRemoveIgnoreCase() {
        val next = TicketPatch(addTags = listOf("VIP", "new"), removeTags = listOf("BILLING")).applied(ticket, ada, members)
        assertEquals(listOf("vip", "new"), next.tags.map { it.name })
    }

    @Test fun appliedFieldsMergeAndANullClears() {
        val start = ticket.copy(fields = JsonObject(mapOf("a" to JsonPrimitive("1"), "b" to JsonPrimitive("2"))))
        val next = TicketPatch(fields = JsonObject(mapOf("a" to JsonPrimitive("9"), "b" to JsonNull, "c" to JsonPrimitive(true)))).applied(start, ada, members)
        assertEquals(setOf("a", "c"), next.fields.keys)
        assertEquals(JsonPrimitive("9"), next.fields["a"])
        assertFalse("b" in next.fields)
    }
}
