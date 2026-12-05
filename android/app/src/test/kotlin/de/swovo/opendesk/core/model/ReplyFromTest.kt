package de.swovo.opendesk.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyFromTest {
    private fun box(kind: String = "smtp", sendAs: String = "unknown", format: String = "{agent} at {mailbox}") = ReplyAddress(
        id = "mb", name = "Help", email = "help@acme.com", displayName = "Acme Help", aliases = listOf("reem.salloum@elektron.email"),
        outboundKind = kind, fromNameFormat = format,
        aliasSettings = mapOf("reem.salloum@elektron.email" to AliasSettings(displayName = "Reem Salloum", sendAs = sendAs)),
    )

    @Test fun theAliasTheCustomerWroteToIsTheDefault() {
        assertEquals("reem.salloum@elektron.email", ReplyFrom.alias(box(), null, "Reem.Salloum@elektron.email"))
    }

    @Test fun anAgentsPickWinsAndTheOwnAddressIsNotAnAlias() {
        assertNull("a chosen own address does not fall through to received_at", ReplyFrom.alias(box(), "", "reem.salloum@elektron.email"))
        assertNull(ReplyFrom.alias(box(), "help@acme.com", "reem.salloum@elektron.email"))
        assertNull("an address that is not one of its aliases", ReplyFrom.alias(box(), null, "other@elsewhere.io"))
    }

    @Test fun theLineUsesTheAliasAndItsOwnName() {
        val line = ReplyFrom.line(box(), "reem.salloum@elektron.email", "", "")
        assertEquals(FromLine("Reem Salloum", "reem.salloum@elektron.email"), line)
    }

    @Test fun theLineNamesTheAgentWhenThereIsOne() {
        assertEquals("Ada Lovelace at Reem Salloum", ReplyFrom.line(box(), "reem.salloum@elektron.email", "Ada Lovelace", "").name)
        assertEquals(FromLine("Ada at Acme Help", "help@acme.com"), ReplyFrom.line(box(format = "{agent_first} at {mailbox}"), null, "Ada Lovelace", ""))
    }

    @Test fun anAliasTheProviderCannotSendAsAnswersFromTheMailboxWithReplyTo() {
        val line = ReplyFrom.line(box(kind = "google", sendAs = "unverified"), "reem.salloum@elektron.email", "", "")
        assertEquals("help@acme.com", line.email); assertEquals("reem.salloum@elektron.email", line.replyTo)
        assertNull(ReplyFrom.line(box(kind = "google", sendAs = "verified"), "reem.salloum@elektron.email", "", "").replyTo)
        assertNull(ReplyFrom.line(box(kind = "microsoft", sendAs = "unknown"), "reem.salloum@elektron.email", "", "").replyTo)
        assertTrue(ReplyFrom.line(box(kind = "microsoft", sendAs = "unverified"), "reem.salloum@elektron.email", "", "").replyTo != null)
    }

    @Test fun aFormatWithoutAnAgentDropsTheAgentAndItsWords() {
        assertEquals("Acme Help", ReplyFrom.fillName("{agent} at {mailbox}", "", "", "", "Acme Help"))
        assertEquals("Support Acme Help", ReplyFrom.fillName("{agent} from {team} {mailbox}", "", "Support", "", "Acme Help"))
        assertEquals("Acme Help", ReplyFrom.fillName("{agent}", "", "", "", "Acme Help"))
        assertEquals("Acme Help", ReplyFrom.fillName("  ", "", "", "", "Acme Help"))
    }

    @Test fun teamFallsBackToBrandAndSeparatorsAreTrimmed() {
        assertEquals("Acme", ReplyFrom.fillName("{team} - ", "Ada", "", "Acme", "Help"))
    }

    @Test fun onlyAddressesTheMemberMaySendFromAreOffered() {
        val open = box(); val off = box().copy(id = "off", sending = "system_off"); val gone = box().copy(id = "gone", status = "disabled")
        val secret = box().copy(id = "secret", isPrivate = true, teamId = "t9"); val mine = box().copy(id = "mine", isPrivate = true, teamId = "t1")
        val all = listOf(open, off, gone, secret, mine)
        assertEquals(listOf("mb", "mine"), ReplyFrom.addresses(all, null, setOf("t1")).map { it.id })
        assertEquals(listOf("mb"), ReplyFrom.addresses(all, null, emptySet()).map { it.id })
        val other = box().copy(id = "other", brandId = "b2")
        assertEquals("a brand's own addresses come first", listOf("other"), ReplyFrom.addresses(listOf(open, other), "b2", emptySet()).map { it.id })
        assertEquals("a brand with none falls back to all", listOf("mb", "other"), ReplyFrom.addresses(listOf(open, other), "b9", emptySet()).map { it.id })
        assertFalse(ReplyFrom.addresses(all, null, emptySet()).any { it.id == "off" })
    }

    @Test fun answersGoToTheAddressItselfThenTheTicketsAddressOrWhatWasTyped() {
        assertEquals("me@acme.com", ReplyFrom.answersGoTo("", "address", "me@acme.com", "help@acme.com"))
        assertEquals("help@acme.com", ReplyFrom.answersGoTo("", "mailbox", "me@acme.com", "help@acme.com"))
        assertEquals("a ticket without an address of its own falls back to the personal one", "me@acme.com", ReplyFrom.answersGoTo("", "mailbox", "me@acme.com", null))
        assertEquals("a typed address wins over the rule", "boss@x.com", ReplyFrom.answersGoTo("boss@x.com", "address", "me@acme.com", "help@acme.com"))
        assertEquals("a chosen mode wins over the rule", "me@acme.com", ReplyFrom.answersGoTo("address", "mailbox", "me@acme.com", "help@acme.com"))
        assertEquals("help@acme.com", ReplyFrom.answersGoTo("mailbox", "address", "me@acme.com", "help@acme.com"))
    }

    @Test fun anAliasOfTheBrandMakesTheAddressTheBrands() {
        val m = box().copy(aliasSettings = mapOf("reem.salloum@elektron.email" to AliasSettings(brandId = "b2")))
        assertEquals(listOf("mb"), ReplyFrom.addresses(listOf(m, box().copy(id = "x", brandId = "b1")), "b2", emptySet()).map { it.id })
    }
}
