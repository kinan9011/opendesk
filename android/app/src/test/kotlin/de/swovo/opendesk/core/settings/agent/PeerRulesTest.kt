package de.swovo.opendesk.core.settings.agent

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PeerRulesTest {
    private fun base(accounts: List<PeerAccount> = emptyList()) = PeerSettings(true, false, "everyone", emptyList(), emptyList(), true, "summary", accounts, "")
    private fun acc(id: String, mode: String, chosen: Boolean) = PeerAccount(id, "$id@x", "", "google", mode, chosen)

    @Test fun remodeFollowsScopeAndDefault() {
        val s = base(listOf(acc("a", "summary", false), acc("b", "verbatim", true)))
        assertEquals(listOf("verbatim", "verbatim"), PeerRules.remode(s.copy(defaultMode = "verbatim")).accounts.map { it.mode })
        assertEquals(listOf("none", "verbatim"), PeerRules.remode(s.copy(allAccounts = false)).accounts.map { it.mode })
    }

    @Test fun onlyChosenAccountsAreSent() {
        val s = base(listOf(acc("a", "summary", false), acc("b", "none", true)))
        assertEquals(listOf("b"), PeerRules.input(s, "me")["accounts"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test fun rulesAreCleanedLikeGo() {
        assertEquals("a\tb\nc", PeerRules.cleanRules("  a\tb\r\nc\u0000\u0007  "))
        assertEquals("x", PeerRules.cleanRules("\n x \n"))
    }

    @Test fun rulesLimitIsCharactersNotBytes() {
        assertNull(PeerRules.rulesProblem("é".repeat(2000))); assertNull(PeerRules.rulesProblem("😀".repeat(2000))); assertNotNull(PeerRules.rulesProblem("é".repeat(2001)))
        assertNull("control characters are dropped before counting", PeerRules.rulesProblem("a".repeat(2000) + "\u0000\u0000"))
    }

    @Test fun selfIsNeverInTheAudience() {
        val s = base().copy(shareWith = "chosen", users = listOf(PeerPerson("me", "", ""), PeerPerson("u2", "", ""), PeerPerson("u2", "", "")))
        assertEquals(listOf("u2"), PeerRules.input(s, "me")["audience"]!!.jsonObject["user_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun limitsRefuseBeforeSending() {
        val many = base().copy(shareWith = "chosen", users = (1..201).map { PeerPerson("u$it", "", "") })
        assertNotNull(PeerRules.problem(many, "me"))
        assertNull("the caller is not counted", PeerRules.problem(many.copy(users = (1..200).map { PeerPerson("u$it", "", "") } + PeerPerson("me", "", "")), "me"))
        assertNotNull(PeerRules.problem(base().copy(teams = (1..101).map { PeerTeam("t$it", "") }), "me"))
        assertNotNull(PeerRules.problem(base().copy(defaultMode = "all"), "me")); assertNotNull(PeerRules.problem(base().copy(shareWith = "x"), "me"))
        assertFalse(PeerRules.MODES.isEmpty())
    }

    @Test fun anAnswerIsFilteredAndAnUnknownModeFallsBack() {
        val o = kotlinx.serialization.json.Json.parseToJsonElement("""{"available":true,"default_mode":"nope","accounts":[{"id":"../x","mode":"verbatim"},{"id":"a1","mode":"zzz","chosen":true}]}""").jsonObject
        val s = PeerRules.parse(o)
        assertEquals("summary", s.defaultMode); assertEquals(listOf("a1"), s.accounts.map { it.id }); assertEquals("none", s.accounts.single().mode)
    }
}
