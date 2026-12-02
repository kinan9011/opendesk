package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.channels.Destination
import de.swovo.opendesk.core.settings.channels.DestinationDraft
import de.swovo.opendesk.core.settings.channels.DestinationEdit
import de.swovo.opendesk.core.settings.channels.DestinationRules
import de.swovo.opendesk.core.settings.channels.DestinationRules.Who
import de.swovo.opendesk.core.settings.channels.FoundChannel
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.AgentRig
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The destinations store on its model server (`DestinationsServer`, from `internal/supportchannels/api.go`, `routing.go`, `access.go` and `ollie.go`). */
class SupportDestinationsStoreTest : AgentRig() {
    private val server = DestinationsServer(desk)
    private fun store() = SupportDestinationsStore(desk.client, bound, gate(), scope)
    private fun loaded(): SupportDestinationsStore = store().also { runBlocking { it.load(); it.loadPeople() } }
    private fun draft(channel: FoundChannel? = FoundChannel("C100", "general"), team: String? = null, priority: String? = null, notes: Boolean = false, connection: String = "c1") = DestinationDraft(connection, channel, team, priority, notes)
    private fun dest(s: SupportDestinationsStore, id: String): Destination = s.state.value.items.first { it.id == id }
    private fun edit(s: SupportDestinationsStore, id: String, f: (DestinationEdit) -> DestinationEdit) = f(DestinationEdit.of(dest(s, id)))
    private fun listOf(a: kotlinx.serialization.json.JsonElement?) = a!!.jsonArray.map { it.jsonPrimitive.content }

    @Test fun theListIsAnErrorRowWhenItFailsNotNoDestinations() = runBlocking {
        desk.on("GET /v1/support-channels/destinations") { json(500, """{"code":"internal","detail":"boom"}""") }
        val s = store(); s.load()
        assertTrue(s.state.value.loaded); assertNotNull(s.state.value.error); assertTrue(s.state.value.items.isEmpty())
    }

    @Test fun discoveryFailureIs502AndAFixedLineNotNone() = runBlocking {
        server.discoveryFails = true
        val s = loaded(); s.discover("c1")
        val d = s.state.value.discovery.getValue("c1")
        assertTrue(d.loaded); assertEquals(DestinationText.DISCOVERY, d.error); assertTrue(d.items.isEmpty())
    }

    @Test fun aProviderRowThatIsNotAvailableOrHasNoIdIsNeverOffered() = runBlocking {
        server.hostileDiscovery = true
        val s = loaded(); s.discover("c1")
        assertEquals(listOf("C100", "C200"), s.state.value.discovery.getValue("c1").items.map { it.id })
    }

    @Test fun aLateDiscoveryForAnEarlierAskIsDropped() = runBlocking {
        val arrived = CountDownLatch(1); val go = CountDownLatch(1); var calls = 0
        desk.on("GET /v1/support-channels/connections/c1/destinations") {
            if (++calls == 1) { arrived.countDown(); go.await(5, TimeUnit.SECONDS); json(body = """{"data":[{"id":"OLD","name":"old","available":true}]}""") }
            else json(body = """{"data":[{"id":"NEW","name":"new","available":true}]}""")
        }
        val s = loaded()
        val first = io.async { s.discover("c1") }
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        s.discover("c1")
        go.countDown(); first.await()
        assertEquals(listOf("NEW"), s.state.value.discovery.getValue("c1").items.map { it.id })
    }

    @Test fun createSendsOnlyWhatWasChosenGolden() = runBlocking {
        val s = loaded()
        assertNull(s.create(draft(team = "t1", priority = "high", notes = true)))
        assertEquals("""{"connection_id":"c1","external_channel_id":"C100","external_channel_name":"general","team_id":"t1","priority":"high","include_notes":true}""", server.bodyOf("POST destinations").toString())
        val made = s.state.value.items.single()
        assertEquals("t1", made.teamId); assertEquals("high", made.priority); assertTrue(made.includeNotes)
    }

    @Test fun createOmitsEveryServerDefault() = runBlocking {
        val s = loaded()
        assertNull(s.create(draft()))
        assertEquals(setOf("connection_id", "external_channel_id", "external_channel_name"), server.bodyOf("POST destinations").keys)
        val made = s.state.value.items.single()
        assertEquals(listOf("customer_replies", "agent_replies"), made.mirror); assertEquals("route", made.mode); assertTrue(made.ollieSummary); assertEquals("agent", made.minRole); assertEquals("standard", made.length)
    }

    @Test fun aPrivateTeamIsNeverOfferedAndRefusedBeforeSending() = runBlocking {
        val s = loaded()
        assertTrue("the private team is not among the offered ones", s.state.value.people.teams.filter { !it.private }.none { it.id == "t3" })
        assertNotNull(s.create(draft(team = "t3")))
        assertTrue(desk.requests("POST /v1/support-channels/destinations").isEmpty())
    }

    @Test fun aDuplicateChannelIsRefusedLocallyAndA409IsMapped() = runBlocking {
        // Another priority, so it is another route: the channel rule is the one that fires (the server checks the route first, `api.go` 602).
        server.seed("d1", priority = "low")
        val s = loaded()
        assertEquals("That channel already has a destination.", s.create(draft()))
        assertTrue(desk.requests("POST /v1/support-channels/destinations").isEmpty())
        // The list this store read is older than the server's (somebody added it meanwhile): the server's 409 is said in the app's words.
        server.destinations.clear(); val stale = loaded()
        server.seed("d1", priority = "low")
        assertEquals(DestinationText.CHANNEL_USED, stale.create(draft()))
        assertEquals(1, desk.requests("POST /v1/support-channels/destinations").size)
    }

    @Test fun aDuplicateRouteIsRefusedLocallyAndA409IsMapped() = runBlocking {
        server.seed("d1", team = "t1")
        val s = loaded()
        assertEquals(DestinationText.ROUTE_USED, s.create(draft(channel = FoundChannel("C200", "escalations"), team = "t1")))
        assertTrue(desk.requests("POST /v1/support-channels/destinations").isEmpty())
        server.destinations.clear(); val stale = loaded()
        server.seed("d1", team = "t1")
        assertEquals(DestinationText.ROUTE_USED, stale.create(draft(channel = FoundChannel("C200", "escalations"), team = "t1")))
        assertEquals(1, desk.requests("POST /v1/support-channels/destinations").size)
    }

    @Test fun aCreateRetryAfterARefusalRunsAgain() = runBlocking {
        server.destinations.clear(); val stale = loaded()
        server.seed("d1", priority = "low")
        assertEquals(DestinationText.CHANNEL_USED, stale.create(draft()))
        server.destinations.clear()
        assertNull("the same body, after the conflict is gone, runs again under a new key", stale.create(draft()))
        assertEquals(2, desk.requests("POST /v1/support-channels/destinations").size); assertEquals(1, server.destinations.size)
    }

    @Test fun aLostAnswerCreateIsReplayedNotRunTwice() = runBlocking {
        val s = loaded()
        desk.loseAnswers.set(1)
        assertNull("the answer was lost, the keyed retry is replayed and the create worked", s.create(draft()))
        assertEquals("the destination was made once", 1, server.destinations.size)
        assertTrue(desk.replayed.get() >= 1)
        assertEquals(1, s.state.value.items.size)
    }

    @Test fun aRetryOfTheSameBodyAfterAServerErrorKeepsItsKey() = runBlocking {
        val s = loaded()
        server.failNext = 500 to "internal"
        assertNotNull(s.create(draft()))
        assertNull(s.create(draft()))
        val keys = desk.requests("POST /v1/support-channels/destinations").map { it.headers["Idempotency-Key"] }
        assertEquals("one attempt: the same key for the same body", 1, keys.toSet().size); assertTrue(keys.size >= 2)
        assertEquals(1, server.destinations.size)
        assertNull(s.create(draft(channel = FoundChannel("C200", "escalations"), priority = "low")))
        assertTrue("another body is another attempt", desk.requests("POST /v1/support-channels/destinations").map { it.headers["Idempotency-Key"] }.toSet().size == 2)
    }

    @Test fun patchSendsOnlyChangedKeys() = runBlocking {
        server.seed("d1"); val s = loaded()
        assertNull(s.save("d1", edit(s, "d1") { it.copy(includeNotes = true) }))
        assertEquals("""{"include_notes":true}""", server.bodyOf("PATCH destinations/d1").toString())
        assertNull(s.save("d1", edit(s, "d1") { it }))
        assertEquals("nothing changed, nothing sent", 1, server.writes.size)
        assertNull(s.save("d1", edit(s, "d1") { it.copy(ollieSummary = false, ollieWarnings = false, personality = "warm\u0007 ", length = "brief", mode = "copy") }))
        assertEquals("""{"mode":"copy","ollie_summary":false,"ollie_warnings":false,"ollie_personality":"warm","ollie_length":"brief"}""", server.bodyOf("PATCH destinations/d1").toString())
    }

    @Test fun mirrorIsSentWholeInServerOrder() = runBlocking {
        server.seed("d1"); val s = loaded()
        assertNull(s.save("d1", edit(s, "d1") { it.copy(mirror = setOf("priority_changes", "agent_replies", "customer_replies")) }))
        assertEquals(listOf("customer_replies", "agent_replies", "priority_changes"), listOf(server.bodyOf("PATCH destinations/d1")["mirror"]))
        assertNull(s.save("d1", edit(s, "d1") { it.copy(mirror = emptySet()) }))
        assertEquals("an empty list is legal and is sent whole", """{"mirror":[]}""", server.bodyOf("PATCH destinations/d1").toString())
    }

    @Test fun adminsOnlyWithStoredPeopleSendsEmptyList() = runBlocking {
        server.seed("d1", allowed = listOf("u2", "u3")); val s = loaded()
        assertNull(s.save("d1", edit(s, "d1") { it.copy(who = Who.AdminsOnly) }))
        assertEquals("""{"min_role":"admin","allowed_user_ids":[]}""", server.bodyOf("PATCH destinations/d1").toString())
        assertEquals("admin", dest(s, "d1").minRole); assertTrue(dest(s, "d1").allowed.isEmpty())
    }

    @Test fun adminsOnlyWithNoStoredPeopleSendsOnlyTheRole() = runBlocking {
        server.seed("d1"); val s = loaded()
        assertNull(s.save("d1", edit(s, "d1") { it.copy(who = Who.AdminsOnly) }))
        assertEquals("""{"min_role":"admin"}""", server.bodyOf("PATCH destinations/d1").toString())
    }

    @Test fun chosenPeopleFromAdminsSendsMinRoleAgentToo() = runBlocking {
        server.seed("d1", minRole = "admin"); val s = loaded()
        assertNull(s.save("d1", edit(s, "d1") { it.copy(who = Who.Chosen, allowed = listOf("u2", "u3")) }))
        assertEquals("""{"min_role":"agent","allowed_user_ids":["u2","u3"]}""", server.bodyOf("PATCH destinations/d1").toString())
    }

    @Test fun chosenPeopleNeedSomeoneAndAViewerIsNeverOffered() = runBlocking {
        server.seed("d1"); val s = loaded()
        assertNotNull(s.save("d1", edit(s, "d1") { it.copy(who = Who.Chosen, allowed = emptyList()) }))
        assertTrue(server.writes.isEmpty())
        assertEquals("a viewer cannot act from a thread, so the server refuses one as a NEW name", "Everyone chosen must be an agent or admin of this workspace.", s.save("d1", edit(s, "d1") { it.copy(who = Who.Chosen, allowed = listOf("u3", "u4")) }))
    }

    @Test fun aFormerMemberChipCanBeRemovedAndTheRestIsSent() = runBlocking {
        server.seed("d1", allowed = listOf("u3", "ux")); val s = loaded()
        assertEquals(listOf("u3", "ux"), dest(s, "d1").allowed)
        assertNull(s.save("d1", edit(s, "d1") { it.copy(allowed = listOf("u3")) }))
        assertEquals("""{"allowed_user_ids":["u3"]}""", server.bodyOf("PATCH destinations/d1").toString())
    }

    @Test fun conditionsAreNeverInAnyBody() = runBlocking {
        server.seed("d1", conditions = 2); val s = loaded()
        assertEquals(2, dest(s, "d1").conditions)
        assertNull(s.save("d1", edit(s, "d1") { it.copy(includeNotes = true, mode = "copy", mirror = setOf("status_changes")) }))
        assertNull(s.save("d1", edit(s, "d1") { it.copy(mode = "route", who = Who.AdminsOnly, personality = "x") }))
        assertTrue("no body carried the conditions", server.writes.none { "conditions" in it })
        assertEquals("the server still holds both", 2, (server.destinations.getValue("d1")["conditions"] as JsonArray).size)
    }

    @Test fun deleteIs204And404BothRemove() = runBlocking {
        server.seed("d1"); server.seed("d2", channel = "C200"); val s = loaded()
        assertNull(s.delete("d1")); assertEquals(listOf("d2"), s.state.value.items.map { it.id })
        server.destinations.remove("d2")
        assertNull("a destination somebody else already removed is gone, not an error", s.delete("d2")); assertTrue(s.state.value.items.isEmpty())
    }

    @Test fun aFailedDeleteLeavesTheRowAndSaysSo() = runBlocking {
        server.seed("d1"); val s = loaded()
        server.failNext = 500 to "internal"
        assertNotNull(s.delete("d1")); assertEquals(listOf("d1"), s.state.value.items.map { it.id })
    }

    @Test fun aSecondActionWhileItRunsSendsNothing() = runBlocking {
        server.seed("d1"); val s = loaded()
        val arrived = CountDownLatch(1); val go = CountDownLatch(1)
        val inner = server
        desk.on("PATCH /v1/support-channels/destinations/d1") { arrived.countDown(); go.await(5, TimeUnit.SECONDS); json(200, kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), inner.destinations.getValue("d1"))) }
        val first = io.async { s.save("d1", edit(s, "d1") { it.copy(includeNotes = true) }) }
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        assertEquals(SettingsText.BUSY, s.save("d1", edit(s, "d1") { it.copy(ollieSummary = false) }))
        assertEquals(SettingsText.BUSY, s.delete("d1"))
        go.countDown(); first.await()
        assertEquals(1, desk.requests("PATCH /v1/support-channels/destinations/d1").size); assertTrue(desk.requests("DELETE /v1/support-channels/destinations/d1").isEmpty())
    }

    @Test fun anAdminApiKeyIs403AndTheControlsGo() = runBlocking {
        val s = loaded()
        assertTrue(s.canWrite())
        server.asKey = true
        assertEquals(DestinationText.NOT_ALLOWED, s.create(draft()))
        assertFalse("the 403 took the controls away", s.canWrite())
        assertEquals(RefusalText.Write, s.create(draft()))
    }

    @Test fun aViewerIsRefusedAndShownAsAnError() = runBlocking {
        role = Role.Agent; server.role = "agent"
        server.seed("d1")
        val s = loaded()
        assertEquals("a viewer or agent may read the list", listOf("d1"), s.state.value.items.map { it.id })
        assertEquals(RefusalText.Write, s.create(draft())); assertEquals(RefusalText.Write, s.delete("d1"))
        assertTrue(desk.requests("POST /v1/support-channels/destinations").isEmpty() && desk.requests("DELETE /v1/support-channels/destinations/d1").isEmpty())
    }

    @Test fun aRealtimeEventReloadsAndAGoneConnectionDropsItsDestinations() = runBlocking {
        server.seed("d1"); val s = loaded()
        assertEquals(1, s.state.value.items.size)
        server.destinations.clear()
        s.handle(Desk.event("support_channel_connection.deleted"))
        desk.await { s.state.value.items.isEmpty() }
        server.seed("d2", channel = "C200")
        s.handle(Desk.event("support_channel_destination.created", seq = 2))
        desk.await { s.state.value.items.map { it.id } == listOf("d2") }
    }

    @Test fun aGoneDestinationOn404LeavesEveryList() = runBlocking {
        server.seed("d1"); val s = loaded()
        server.destinations.remove("d1")
        assertEquals(SettingsText.GONE, s.save("d1", edit(s, "d1") { it.copy(includeNotes = true) }))
        assertTrue(s.state.value.items.isEmpty())
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        server.seed("d1"); val s = loaded()
        workspace = null
        assertEquals(SettingsText.ENDED, s.create(draft(channel = FoundChannel("C300", "ops"))))
        assertEquals(SettingsText.ENDED, s.save("d1", edit(s, "d1") { it.copy(includeNotes = true) }))
        assertEquals(SettingsText.ENDED, s.delete("d1"))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun nothingIsAskedBeyondTheListedRoutes() = runBlocking {
        server.seed("d1"); val s = loaded(); s.discover("c1")
        assertNull(s.save("d1", edit(s, "d1") { it.copy(includeNotes = true) }))
        val paths = desk.requests.map { it.url.encodedPath.replace(Regex("/(d|c)[0-9]+"), "/{id}") }.toSet()
        assertEquals(setOf("/v1/support-channels/destinations", "/v1/members", "/v1/teams", "/v1/support-channels/connections/{id}/destinations", "/v1/support-channels/destinations/{id}"), paths)
    }

    @Test fun aReloadUnderAnOpenFormNeverResendsTheOldValuesOfKeysTheAdminDidNotTouch() = runBlocking {
        server.seed("d1", minRole = "agent"); val s = loaded()
        val base = dest(s, "d1")
        // Somebody else, on the web: notes on, admins only.
        server.destinations["d1"] = JsonObject(server.destinations.getValue("d1") + ("include_notes" to JsonPrimitive(true)) + ("min_role" to JsonPrimitive("admin")))
        s.handle(Desk.event("support_channel_destination.updated"))
        desk.await { dest(s, "d1").minRole == "admin" }
        assertNull(s.save("d1", DestinationEdit.of(base).copy(length = "brief"), base))
        assertEquals("only the key the admin touched", """{"ollie_length":"brief"}""", server.bodyOf("PATCH destinations/d1").toString())
        assertEquals("what the other admin set is still there", "admin", server.destinations.getValue("d1")["min_role"]!!.jsonPrimitive.content)
    }

    @Test fun aRouteWithConditionsCanBecomeARouteNextToOneWithNone() = runBlocking {
        server.seed("d1", channel = "C100", team = "t1", conditions = 2).let { server.destinations["d1"] = JsonObject(it + ("mode" to JsonPrimitive("copy"))) }
        server.seed("d2", channel = "C200", team = "t1")
        val s = loaded()
        assertNull("sameConditions([2], []) is false: the server takes it and so does the app", s.save("d1", edit(s, "d1") { it.copy(mode = "route") }))
        assertEquals("route", dest(s, "d1").mode)
    }

    @Test fun aSecondActionKeepsTheFirstOnesRunningMarkAndTheBusyLineIsSaid() = runBlocking {
        server.seed("d1"); val s = loaded()
        val held = desk.hold("PATCH /v1/support-channels/destinations/d1") { de.swovo.opendesk.core.net.json(200, kotlinx.serialization.json.Json.encodeToString(JsonObject.serializer(), server.destinations.getValue("d1"))) }
        val first = io.async { s.save("d1", edit(s, "d1") { it.copy(includeNotes = true) }) }
        held.awaitArrived()
        assertEquals(SettingsText.BUSY, s.delete("d1")); assertTrue("d1 is still shown as running", "d1" in s.state.value.busy)
        held.release(); first.await(); Unit
    }
}
