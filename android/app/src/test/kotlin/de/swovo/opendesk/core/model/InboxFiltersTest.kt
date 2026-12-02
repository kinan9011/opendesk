package de.swovo.opendesk.core.model

import de.swovo.opendesk.core.stores.Desk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxFiltersTest {
    @Test fun queryTable() {
        val f = InboxFilters(
            priorities = setOf(Priority.Low, Priority.Urgent), severities = setOf("none", "sev1"), channel = Channel.Chat,
            teams = setOf("b", "a"), teamsNot = setOf("z"), tags = setOf("vip", "billing"), tagsNot = setOf("spamish"), untagged = false,
            mailboxId = "m1", mailboxesNot = setOf("m3", "m2"), receivedAt = "help@acme.com", channelsNot = setOf(Channel.Api, Channel.Email),
            fields = listOf(FieldFilter("plan", "any", "pro,team")),
        )
        assertEquals(
            listOf(
                "priority" to "urgent,low", "severity" to "sev1,none", "channel" to "chat", "channel_not" to "email,api",
                "team_id" to "a,b", "team_not" to "z", "tag" to "billing,vip", "tag_not" to "spamish", "mailbox_id" to "m1",
                "mailbox_not" to "m2,m3", "received_at" to "help@acme.com", "field.plan[any]" to "pro,team",
            ),
            f.query,
        )
        assertEquals(18, f.count)
    }

    @Test fun anEmptyFilterHasNoQuery() {
        assertTrue(InboxFilters().isEmpty)
        assertEquals(emptyList<Pair<String, String>>(), InboxFilters().query)
    }

    @Test fun untaggedIsAFlag() {
        assertEquals(listOf("untagged" to "true"), InboxFilters(untagged = true).query)
    }

    @Test fun operatorSwitchesCarryTheValuesOver() {
        val f = InboxFilters(tags = setOf("a")).withLabelOp(FilterOp.Not)
        assertEquals(setOf("a"), f.tagsNot); assertEquals(emptySet<String>(), f.tags); assertEquals(FilterOp.Not, f.labelOp)
        assertTrue(f.withLabelOp(FilterOp.Empty).untagged)
        assertEquals(setOf("a"), f.withLabelOp(FilterOp.Is).tags)
        val teams = InboxFilters(teams = setOf("x")).withTeamOp(FilterOp.Not)
        assertEquals(setOf("x"), teams.teamsNot); assertEquals(FilterOp.Not, teams.teamOp)
        val mail = InboxFilters(mailboxId = "m1").withMailboxOp(FilterOp.Not)
        assertNull(mail.mailboxId); assertEquals(setOf("m1"), mail.mailboxesNot)
        assertEquals("m1", mail.withMailboxOp(FilterOp.Is).mailboxId)
        val ch = InboxFilters(channel = Channel.Chat).withChannelOp(FilterOp.Not)
        assertEquals(setOf(Channel.Chat), ch.channelsNot)
    }

    @Test fun togglingATagUnderEmptyLeavesForAnyOf() {
        val f = InboxFilters(untagged = true).toggleTag("vip")
        assertFalse(f.untagged); assertEquals(setOf("vip"), f.tags)
        assertTrue(f.toggleTag("VIP").tags.isEmpty())
        assertTrue(f.hasTag("Vip"))
    }

    @Test fun matchesChecksWhatCanBeCheckedHere() {
        val t = Desk.parse(Desk.ticketJson("t1", priority = "high", team = "a", tags = listOf("VIP"), channel = "chat", mailbox = "m1"))
        assertTrue(InboxFilters().matches(t))
        assertFalse(InboxFilters(priorities = setOf(Priority.Low)).matches(t))
        assertTrue(InboxFilters(teams = setOf("mine")).matches(t, myTeams = setOf("a")))
        assertFalse(InboxFilters(teams = setOf("mine")).matches(t, myTeams = setOf("q")))
        assertFalse(InboxFilters(teamsNot = setOf("a")).matches(t))
        assertTrue(InboxFilters(tags = setOf("vip")).matches(t))
        assertFalse(InboxFilters(tagsNot = setOf("vip")).matches(t))
        assertFalse(InboxFilters(untagged = true).matches(t))
        assertFalse(InboxFilters(channelsNot = setOf(Channel.Chat)).matches(t))
        assertFalse(InboxFilters(mailboxesNot = setOf("m1")).matches(t))
        assertFalse(InboxFilters(severities = setOf("sev1")).matches(t))
        assertTrue(InboxFilters(severities = setOf("none")).matches(t))
    }

    @Test fun sortSavedRoundTripsAndQueries() {
        for (s in listOf(TicketSort.Latest, TicketSort.DueSoonest, TicketSort(TicketSortKey.Field("plan"), false))) assertEquals(s, TicketSort.parse(s.saved))
        assertEquals(mapOf("sort" to "due", "order" to "asc"), TicketSort.DueSoonest.query)
        assertNull(TicketSort.parse("nope desc")); assertNull(TicketSort.parse("created_at sideways")); assertNull(TicketSort.parse("created_at"))
        assertFalse(TicketSortKey.Due.defaultDescending)
        assertEquals("Soonest first", TicketSortKey.Due.directionTitle(false))
    }

    @Test fun teamTabsQueryAndContain() {
        assertEquals(mapOf("team_id" to "t", "status" to "open,pending", "assignee" to "none"), TeamTab.Unassigned.query("t"))
        assertEquals(mapOf("team_id" to "t"), TeamTab.All.query("t"))
        assertTrue(TeamTab.Pending.contains(Desk.parse(Desk.ticketJson("a", status = "on_hold"))))
        assertFalse(TeamTab.Open.contains(Desk.parse(Desk.ticketJson("a", spam = true))))
    }
}
