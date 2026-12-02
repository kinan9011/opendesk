package de.swovo.opendesk.core.settings.collab

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailAccountRulesTest {
    private fun row(owner: String? = "me", visibility: String = "private", audience: AccountAudience = AccountAudience(), name: String = "Work", handling: Boolean = false, status: String = "active", reconnect: Boolean = false) =
        MailAccountRow("a1", "google", "me@x.test", name, "gray", owner, "Me", visibility, audience, status, reconnect, null, true, handling, false)

    @Test fun colourListMirrorsGo() { assertEquals(listOf("gray", "red", "orange", "amber", "green", "teal", "blue", "indigo", "violet", "pink"), MailAccountRules.COLORS) }

    @Test fun nameRuleMirrorsWorkspaceNames() {
        assertNull(MailAccountRules.problem(row(), AccountEdit(name = ""), "me"))
        assertNull(MailAccountRules.problem(row(), AccountEdit(name = "Sales"), "me"))
        assertNotNull(MailAccountRules.problem(row(), AccountEdit(name = "see https://evil.test"), "me"))
        assertNotNull(MailAccountRules.problem(row(), AccountEdit(name = "x".repeat(65)), "me"))
    }

    @Test fun ownerLeftCannotBePrivate() {
        val orphan = row(owner = null, visibility = "shared")
        assertNotNull(MailAccountRules.problem(orphan, AccountEdit(visibility = "private"), "me"))
        assertFalse(MailAccountRules.canMakePrivate(orphan, "me"))
    }

    @Test fun onlyTheOwnerMakesItPrivate() {
        val others = row(owner = "u2", visibility = "shared")
        assertNotNull(MailAccountRules.problem(others, AccountEdit(visibility = "private"), "me"))
        assertNull(MailAccountRules.problem(row(visibility = "shared"), AccountEdit(visibility = "private"), "me"))
    }

    @Test fun handlingOnlyWhileShared() {
        assertNotNull(MailAccountRules.problem(row(), AccountEdit(handling = true), "me"))
        assertNull(MailAccountRules.problem(row(visibility = "shared"), AccountEdit(handling = true), "me"))
        assertNull("a private account may keep handling off", MailAccountRules.problem(row(), AccountEdit(handling = null), "me"))
    }

    @Test fun audienceLimitsAre50And200() {
        val r = row(visibility = "shared")
        assertNull(MailAccountRules.problem(r, AccountEdit(audience = AccountAudience(teamIds = (1..50).map { "t$it" }, userIds = (1..200).map { "u$it" })), "me"))
        assertNotNull(MailAccountRules.problem(r, AccountEdit(audience = AccountAudience(teamIds = (1..51).map { "t$it" })), "me"))
        assertNotNull(MailAccountRules.problem(r, AccountEdit(audience = AccountAudience(userIds = (1..201).map { "u$it" })), "me"))
    }

    @Test fun everyStatusHasLocalWords() {
        assertTrue(MailAccountRules.statusLine(row(reconnect = true)).startsWith("Reconnect needed"))
        assertEquals("Error", MailAccountRules.statusTitle(row(status = "error"))); assertEquals("Paused", MailAccountRules.statusTitle(row(status = "paused")))
        assertEquals("Syncing", MailAccountRules.statusTitle(row(status = "syncing"))); assertEquals("Active", MailAccountRules.statusTitle(row()))
        assertFalse("the provider's text is never part of it", MailAccountRules.statusLine(row(status = "error")).contains("token"))
    }

    @Test fun bodyHoldsOnlyWhatChanged() {
        val r = row(visibility = "shared", audience = AccountAudience(teamIds = listOf("t1")), name = "Work")
        assertTrue(MailAccountRules.body(r, AccountEdit(name = "Work", color = "gray", replyAll = false, handling = false, visibility = "shared", audience = r.audience)).isEmpty())
        assertEquals(setOf("name"), MailAccountRules.body(r, AccountEdit(name = " Sales ")).keys)
        assertEquals(setOf("color", "reply_all"), MailAccountRules.body(r, AccountEdit(color = "red", replyAll = true)).keys)
        assertEquals("an empty name resets to the address", setOf("name"), MailAccountRules.body(row(name = "Work"), AccountEdit(name = "")).keys)
        assertTrue(MailAccountRules.body(row(name = "me@x.test"), AccountEdit(name = "ME@x.test")).isEmpty())
    }

    @Test fun anAudienceChangeSendsTheWholeAudienceAndThePendingInvitations() {
        val r = row(visibility = "shared", audience = AccountAudience(false, listOf("t1"), listOf("u2"), listOf("inv1", "inv2")))
        val b = MailAccountRules.body(r, AccountEdit(visibility = "shared", audience = r.audience.copy(userIds = listOf("u2", "u3"))))
        assertEquals(setOf("shared_with"), b.keys)
        val w = b["shared_with"]!!.jsonObject
        assertEquals(listOf("inv1", "inv2"), w["invited"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertEquals(listOf("u2", "u3"), w["user_ids"]!!.jsonArray.map { it.jsonPrimitive.content }); assertEquals(listOf("t1"), w["team_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun makingSharedSendsTheVisibilityAndAnAudience() {
        val b = MailAccountRules.body(row(), AccountEdit(visibility = "shared", audience = AccountAudience(everyone = true)))
        assertEquals(setOf("visibility", "shared_with"), b.keys)
        assertEquals("true", b["shared_with"]!!.jsonObject["everyone"]!!.jsonPrimitive.content)
    }

    @Test fun makingPrivateSendsOnlyTheVisibility() { assertEquals(setOf("visibility"), MailAccountRules.body(row(visibility = "shared"), AccountEdit(visibility = "private", audience = null)).keys) }

    @Test fun aPrivateAccountOfAnotherMemberIsNotVisible() {
        assertFalse(MailAccountRules.visibleTo(row(owner = "u2"), "me")); assertTrue(MailAccountRules.visibleTo(row(owner = "me"), "me")); assertTrue(MailAccountRules.visibleTo(row(owner = "u2", visibility = "shared"), "me"))
        assertFalse("no owner and private is never the person's", MailAccountRules.visibleTo(row(owner = null), "me"))
    }

    @Test fun anAnswerIsFilteredToIdsAndKnownWords() {
        val o = kotlinx.serialization.json.Json.parseToJsonElement("""{"id":"a1","provider":"x","email":"e","color":"zzz","visibility":"weird","status":"boom","owner":{"id":"../x"},"shared_with":{"team_ids":["../y","t1"],"invited":[{"id":"inv1","email":"secret@x"}]}}""").jsonObject
        val r = MailAccountRow.parse(o)!!
        assertEquals("imap", r.provider); assertEquals("gray", r.color); assertEquals("private", r.visibility); assertEquals("active", r.status); assertNull(r.ownerId)
        assertEquals(listOf("t1"), r.audience.teamIds); assertEquals(listOf("inv1"), r.audience.invitedIds)
        assertNull(MailAccountRow.parse(kotlinx.serialization.json.Json.parseToJsonElement("""{"id":"../x"}""").jsonObject))
    }

    @Test fun aNameEqualToTheAddressOrLeftAsItIsIsNotJudged() {
        val r = row(name = "me@x.test")
        assertNull("Go accepts the address as the name, whatever the case", MailAccountRules.problem(r, AccountEdit(name = "ME@x.test", color = "red"), "me"))
        assertNull(MailAccountRules.problem(r, AccountEdit(name = "me@x.test"), "me"))
        assertNotNull("another name that is an address is still refused", MailAccountRules.problem(r, AccountEdit(name = "other@x.test"), "me"))
        val old = row(name = "see me@x.test")
        assertNull("a stored name the form still holds is not re-judged", MailAccountRules.problem(old, AccountEdit(name = "see me@x.test", color = "red", base = old), "me"))
    }

    @Test fun aPartOfTheFormCountsAsChangedOnlyAgainstTheRowItOpenedFrom() {
        val base = row(visibility = "shared", audience = AccountAudience(everyone = true), name = "Work")
        val latest = base.copy(audience = AccountAudience(teamIds = listOf("t2")), name = "Ops", color = "blue")
        val b = MailAccountRules.body(latest, AccountEdit(name = "Work", color = "gray", visibility = "shared", audience = base.audience, replyAll = true, base = base))
        assertEquals("only the reply all the person changed", setOf("reply_all"), b.keys)
    }

    @Test fun anInvitationIsTakenFromTheLatestRow() {
        val base = row(visibility = "shared", audience = AccountAudience(invitedIds = listOf("old")))
        val latest = base.copy(audience = AccountAudience(invitedIds = listOf("new")))
        val b = MailAccountRules.body(latest, AccountEdit(visibility = "shared", audience = AccountAudience(teamIds = listOf("t")), base = base))
        assertEquals(listOf("new"), b["shared_with"]!!.jsonObject["invited"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test fun syncIsOfferedOnlyWhereTheServerWouldAllowIt() {
        assertTrue(MailAccountRules.canSync(row(owner = "u2", visibility = "shared"), "me"))
        assertFalse(MailAccountRules.canSync(row(owner = null, visibility = "shared", audience = AccountAudience(teamIds = listOf("t"))), "me"))
        assertTrue(MailAccountRules.canSync(row(owner = null, visibility = "shared", audience = AccountAudience(everyone = true)), "me"))
        assertTrue(MailAccountRules.canSync(row(owner = null, visibility = "shared", audience = AccountAudience(userIds = listOf("me"))), "me"))
    }
}
