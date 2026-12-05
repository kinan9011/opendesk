package de.swovo.opendesk.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyRecipientsTest {
    private fun inbound(
        id: String, from: String, to: List<String> = emptyList(), cc: List<String> = emptyList(), replyAddress: String = "",
        authFailed: Boolean = false, kind: MessageKind = MessageKind.Reply, threadId: String? = null, deletedAt: String? = null,
    ) = Message(id = id, kind = kind, direction = "inbound", fromEmail = from, to = to, cc = cc, replyAddress = replyAddress, authFailed = authFailed, threadId = threadId, deletedAt = deletedAt)

    // MARK: Typed addresses

    @Test fun anAddressIsKnownByItsShape() {
        assertTrue(ReplyRecipients.isEmail("ada@example.com"))
        assertTrue(ReplyRecipients.isEmail(" ada@example.com "))
        assertFalse(ReplyRecipients.isEmail("ada"))
        assertFalse(ReplyRecipients.isEmail("ada@example"))
        assertFalse(ReplyRecipients.isEmail("Ada <ada@example.com>"))
        assertFalse(ReplyRecipients.isEmail("a b@example.com"))
    }

    @Test fun typedTextIsSplitOnCommasSemicolonsSpacesAndNewlines() {
        val r = ReplyRecipients.add(emptyList(), "a@x.com, b@x.com; c@x.com d@x.com\ne@x.com")
        assertEquals(listOf("a@x.com", "b@x.com", "c@x.com", "d@x.com", "e@x.com"), r.values); assertEquals(emptyList<String>(), r.rejected)
    }

    @Test fun anAddressAlreadyThereIsNotAddedAgainWhateverItsCase() {
        val r = ReplyRecipients.add(listOf("Ada@X.com"), "ada@x.com, new@x.com, NEW@x.com")
        assertEquals(listOf("Ada@X.com", "new@x.com"), r.values); assertEquals(emptyList<String>(), r.rejected)
    }

    @Test fun whatIsNotAnAddressIsRefusedAndTheRestIsKept() {
        val r = ReplyRecipients.add(listOf("a@x.com"), "b@x.com, nope, c@x")
        assertEquals(listOf("a@x.com", "b@x.com"), r.values); assertEquals(listOf("nope", "c@x"), r.rejected)
    }

    @Test fun anAddressLongerThan254CharactersIsRefused() {
        val long = "a".repeat(250) + "@x.com"
        val r = ReplyRecipients.add(emptyList(), long)
        assertEquals(emptyList<String>(), r.values); assertEquals(listOf(long), r.rejected)
    }

    @Test fun aFieldHoldsAtMostTwentyAddresses() {
        val twenty = (1..20).map { "p$it@x.com" }
        val r = ReplyRecipients.add(twenty, "extra@x.com")
        assertEquals(twenty, r.values); assertEquals(listOf("extra@x.com"), r.rejected)
        val partial = ReplyRecipients.add(twenty.take(19), "one@x.com, two@x.com")
        assertEquals(20, partial.values.size); assertEquals(listOf("two@x.com"), partial.rejected)
    }

    @Test fun nothingTypedChangesNothing() {
        val r = ReplyRecipients.add(listOf("a@x.com"), "  , ; ")
        assertEquals(listOf("a@x.com"), r.values); assertEquals(emptyList<String>(), r.rejected)
    }

    // MARK: Default recipient

    @Test fun aReplyGoesToTheContactByDefault() {
        assertEquals("bo@x.com", ReplyRecipients.replyRecipient("bo@x.com", emptyList()))
        assertEquals("bo@x.com", ReplyRecipients.replyRecipient("bo@x.com", listOf(inbound("m1", "bo@x.com"))))
    }

    @Test fun theReplyAddressOfTheLatestEmailWinsWhenItIsTheContactsOwn() {
        val messages = listOf(inbound("m1", "bo@x.com"), inbound("m2", "BO@x.com", replyAddress = "bo@work.com"))
        assertEquals("bo@work.com", ReplyRecipients.replyRecipient("bo@x.com", messages))
    }

    @Test fun aReplyAddressOnMailFromSomeoneElseOrThatFailedAuthenticationIsIgnored() {
        assertEquals("bo@x.com", ReplyRecipients.replyRecipient("bo@x.com", listOf(inbound("m1", "cy@x.com", replyAddress = "cy@other.com"))))
        val forged = listOf(inbound("m1", "bo@x.com", replyAddress = "bo@work.com"), inbound("m2", "bo@x.com", replyAddress = "evil@x.com", authFailed = true))
        assertEquals("bo@work.com", ReplyRecipients.replyRecipient("bo@x.com", forged))
    }

    @Test fun theLatestEmailSkipsNotesThreadsDeletedLocalAndFailedMail() {
        val messages = listOf(
            inbound("m1", "bo@x.com"),
            inbound("note", "bo@x.com", kind = MessageKind.Note), inbound("side", "bo@x.com", threadId = "th1"),
            inbound("gone", "bo@x.com", deletedAt = "2026-01-01T00:00:00Z"), inbound("tmp-1", "bo@x.com"), inbound("bad", "bo@x.com", authFailed = true),
            Message(id = "out", kind = MessageKind.Reply, direction = "outbound"),
        )
        assertEquals("m1", ReplyRecipients.latestInbound(messages)?.id)
    }

    // MARK: Reply all

    private val mailboxes = listOf(
        ReplyAddress("mb1", email = "help@us.com", aliases = listOf("Sales@us.com"), forwardingAddress = "fwd@in.us.com"),
        ReplyAddress("mb2", email = "other@us.com"),
    )

    @Test fun ourOwnAddressesAreEveryMailboxItsAliasesItsForwardingAddressAndTheWriter() {
        val own = ReplyRecipients.ownAddresses(mailboxes, "Me@us.com")
        assertEquals(setOf("help@us.com", "sales@us.com", "fwd@in.us.com", "other@us.com", "me@us.com"), own)
    }

    @Test fun replyAllAddsTheOthersOnTheLatestEmailInItsOrderWithoutOurselves() {
        val m = inbound("m1", "bo@x.com", to = listOf("help@us.com", "cy@x.com"), cc = listOf("di@x.com", "sales@us.com", "CY@x.com"))
        val own = ReplyRecipients.ownAddresses(mailboxes, null)
        assertEquals(listOf("cy@x.com", "di@x.com"), ReplyRecipients.replyAllExtras(m, own, "bo@x.com", emptyList(), emptyList()))
    }

    @Test fun replyAllNamesTheSenderWhenTheContactIsSomeoneElse() {
        val m = inbound("m1", "cy@x.com", to = listOf("help@us.com"))
        assertEquals(listOf("cy@x.com"), ReplyRecipients.replyAllExtras(m, ReplyRecipients.ownAddresses(mailboxes, null), "bo@x.com", emptyList(), emptyList()))
    }

    @Test fun replyAllSkipsWhoTheReplyAlreadyReachesOrHides() {
        val m = inbound("m1", "bo@x.com", to = listOf("cy@x.com", "di@x.com", "ed@x.com"))
        assertEquals(listOf("ed@x.com"), ReplyRecipients.replyAllExtras(m, emptySet(), "bo@x.com", to = listOf("Cy@x.com"), bcc = listOf("di@x.com")))
    }

    @Test fun replyAllAddsNobodyForMailThatFailedAuthenticationOrWhenThereIsNoEmail() {
        assertEquals(emptyList<String>(), ReplyRecipients.replyAllExtras(inbound("m1", "bo@x.com", to = listOf("cy@x.com"), authFailed = true), emptySet(), "bo@x.com", emptyList(), emptyList()))
        assertEquals(emptyList<String>(), ReplyRecipients.replyAllExtras(null, emptySet(), "bo@x.com", emptyList(), emptyList()))
    }

    @Test fun replyAllKeepsWhatWasTypedAndOnlyTakesBackWhatItAdded() {
        val (cc, added) = ReplyRecipients.addReplyAll(listOf("typed@x.com", "cy@x.com"), listOf("cy@x.com", "di@x.com"))
        assertEquals(listOf("typed@x.com", "cy@x.com", "di@x.com"), cc); assertEquals(listOf("di@x.com"), added)
        assertTrue(ReplyRecipients.replyAllOn(cc, added))
        assertEquals(listOf("typed@x.com", "cy@x.com"), ReplyRecipients.removeReplyAll(cc, added))
        assertFalse(ReplyRecipients.replyAllOn(listOf("typed@x.com"), added))
        assertFalse(ReplyRecipients.replyAllOn(cc, emptyList()))
    }
}
