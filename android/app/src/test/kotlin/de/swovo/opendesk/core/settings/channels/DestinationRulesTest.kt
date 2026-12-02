package de.swovo.opendesk.core.settings.channels

import de.swovo.opendesk.core.settings.channels.DestinationRules.Who
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The destination rules, mirrored from `internal/supportchannels/{routing,access,ollie}.go` (the model server has its own port of the same rules). */
class DestinationRulesTest {
    private fun dest(id: String = "d1", team: String? = null, priority: String? = null, mode: String = "route", conditions: Int = 0, minRole: String = "agent", allowed: List<String> = emptyList(), mirror: List<String> = listOf("customer_replies", "agent_replies"), channel: String = "C1", connection: String = "c1") =
        Destination(id, connection, team, priority, channel, "general", false, mode, conditions, mirror, true, true, "", "standard", minRole, allowed)

    @Test fun mirrorOrderIsTheServersAndRepeatsAreDropped() {
        assertEquals(listOf("customer_replies", "agent_replies", "priority_changes"), DestinationRules.cleanMirror(listOf("priority_changes", "agent_replies", "agent_replies", "customer_replies")))
        assertEquals("an unknown name never reaches the list", listOf("agent_replies"), DestinationRules.cleanMirror(listOf("agent_replies", "nonsense")))
    }

    @Test fun personalityCountsCharactersAndRefusesAngleBrackets() {
        assertNull(DestinationRules.personalityProblem("a".repeat(500)))
        assertNotNull(DestinationRules.personalityProblem("a".repeat(501)))
        assertNull("500 emoji are 500 characters, not 2000 bytes", DestinationRules.personalityProblem("😀".repeat(500)))
        assertNotNull(DestinationRules.personalityProblem("<b>loud</b>")); assertNotNull(DestinationRules.personalityProblem("a > b"))
        assertEquals("controls but a newline are dropped, the ends trimmed", "a\nb", DestinationRules.cleaned("  a\u0007\nb \t"))
    }

    @Test fun peopleLimitIs100() {
        val d = dest()
        val edit = DestinationEdit.of(d).copy(who = Who.Chosen)
        assertNull(DestinationRules.problem(d, edit.copy(allowed = (1..100).map { "u$it" })))
        assertNotNull(DestinationRules.problem(d, edit.copy(allowed = (1..101).map { "u$it" })))
    }

    @Test fun adminsOnlyClearsThePeopleInTheSameBody() {
        val d = dest(allowed = listOf("u2", "u3"))
        assertEquals("""{"min_role":"admin","allowed_user_ids":[]}""", DestinationRules.body(d, DestinationEdit.of(d).copy(who = Who.AdminsOnly)).toString())
        assertEquals("""{"min_role":"admin"}""", DestinationRules.body(dest(), DestinationEdit.of(dest()).copy(who = Who.AdminsOnly)).toString())
        val admins = dest(minRole = "admin")
        assertEquals("a stale list on the form is not sent with admins only", "{}", DestinationRules.body(admins, DestinationEdit.of(admins).copy(allowed = listOf("u9"))).toString())
    }

    @Test fun chosenPeopleNeedSomeone() {
        val d = dest()
        assertNotNull(DestinationRules.problem(d, DestinationEdit.of(d).copy(who = Who.Chosen, allowed = emptyList())))
        assertNull(DestinationRules.problem(d, DestinationEdit.of(d).copy(who = Who.Chosen, allowed = listOf("u3"))))
    }

    @Test fun duplicateRouteMirrorsCheckRouteUnique() {
        val others = listOf(dest("d1", team = "t1", priority = "high"), dest("d2", team = "t1", conditions = 2), dest("d3", mode = "copy", team = "t9"))
        assertTrue(DestinationRules.routeTaken(others, "c1", "t1", "high", "route", null))
        assertFalse("another priority is another route", DestinationRules.routeTaken(others, "c1", "t1", "low", "route", null))
        assertFalse("a route with conditions is not known to be the same", DestinationRules.routeTaken(others, "c1", "t1", null, "route", null))
        assertFalse("a copy is never a duplicate", DestinationRules.routeTaken(others, "c1", "t9", null, "copy", null))
        assertFalse("another connection is another route", DestinationRules.routeTaken(others, "c2", "t1", "high", "route", null))
        assertFalse("a destination is not a duplicate of itself", DestinationRules.routeTaken(others, "c1", "t1", "high", "route", "d1"))
    }

    @Test fun anExternalNameIsCutAt100Runes() {
        val draft = DestinationDraft("c1", FoundChannel("C1", "n".repeat(150)), null, null, false)
        assertEquals(100, DestinationRules.createBody(draft)["external_channel_name"]!!.toString().trim('"').length)
        assertFalse("an empty name is not sent", "external_channel_name" in DestinationRules.createBody(DestinationDraft("c1", FoundChannel("C1", ""), null, null, false)))
    }

    @Test fun aCreateNeedsAChannelAPublicTeamAndAKnownPriority() {
        val ok = DestinationDraft("c1", FoundChannel("C1", "a"), null, null, false)
        assertNull(DestinationRules.createProblem(ok, emptyList(), emptySet()))
        assertNotNull(DestinationRules.createProblem(ok.copy(channel = null), emptyList(), emptySet()))
        assertNotNull(DestinationRules.createProblem(ok.copy(teamId = "t3"), emptyList(), setOf("t1")))
        assertNotNull(DestinationRules.createProblem(ok.copy(priority = "urgentest"), emptyList(), emptySet()))
        assertNotNull(DestinationRules.createProblem(ok, listOf(dest(channel = "C1")), emptySet()))
    }

    @Test fun theConditionsAreOnlyCountedNeverKept() {
        val o = buildJsonObject {
            put("id", "d1"); put("connection_id", "c1"); put("mode", "route"); put("conditions", JsonArray(listOf(buildJsonObject { put("field", "tag"); put("value", "secret-ish") }, buildJsonObject { put("field", "tag") })))
            put("mirror", JsonArray(listOf(JsonPrimitive("agent_replies")))); put("external_channel_id", "C1"); put("external_channel_name", "general")
        }
        val d = DestinationRules.parse(o)!!
        assertEquals(2, d.conditions)
        assertFalse("nothing of a condition is on the record", d.toString().contains("secret-ish"))
        assertNull("an id that is not an id is dropped", DestinationRules.parse(buildJsonObject { put("id", "../x"); put("connection_id", "c1") }))
    }

    @Test fun aFormKeepsTheBaseItOpenedFromAndNeverResendsWhatSomeoneElseChanged() {
        val base = dest(); val current = base.copy(includeNotes = true, minRole = "admin")
        val edit = DestinationEdit.of(base).copy(length = "brief")
        assertEquals("only the key the admin touched", """{"ollie_length":"brief"}""", DestinationRules.body(base, edit, current).toString())
        assertEquals("an untouched form is not a change", "{}", DestinationRules.body(base, DestinationEdit.of(base), current).toString())
    }

    @Test fun adminsOnlyClearsAListSomeoneAddedMeanwhile() {
        val base = dest(); val current = base.copy(allowed = listOf("u3"))
        assertEquals("""{"min_role":"admin","allowed_user_ids":[]}""", DestinationRules.body(base, DestinationEdit.of(base).copy(who = Who.AdminsOnly), current).toString())
    }

    @Test fun aRouteWithConditionsIsNotTakenByARouteWithNone() {
        val others = listOf(dest("d2", team = "t1"))
        assertTrue("two routes with no conditions are the same route", DestinationRules.routeTaken(others, "c1", "t1", null, "route", "d1", ownConditions = 0))
        assertFalse("a route with conditions of its own is another route (sameConditions, routing.go 147)", DestinationRules.routeTaken(others, "c1", "t1", null, "route", "d1", ownConditions = 2))
    }

    @Test fun aPersonalityKeepsItsLineBreaksAndRoundTripsUntouched() {
        val o = Json.parseToJsonElement("""{"id":"d1","connection_id":"c1","mode":"route","external_channel_id":"C1","external_channel_name":"g","ollie_personality":"friendly\nand brief","mirror":[]}""").jsonObject
        val d = DestinationRules.parse(o)!!
        assertEquals("friendly\nand brief", d.personality)
        assertEquals("{}", DestinationRules.body(d, DestinationEdit.of(d)).toString())
        assertEquals("""{"ollie_length":"brief"}""", DestinationRules.body(d, DestinationEdit.of(d).copy(length = "brief")).toString())
        val long = Json.parseToJsonElement("""{"id":"d1","connection_id":"c1","ollie_personality":"${"😀".repeat(600)}"}""").jsonObject
        assertEquals("cut by characters, not by code units", 500, DestinationRules.parse(long)!!.personality.let { it.codePointCount(0, it.length) })
    }
}
