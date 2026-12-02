package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.agent.PeerPerson
import de.swovo.opendesk.core.settings.agent.PeerRules
import de.swovo.opendesk.core.settings.agent.PeerTeam
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The member's own agent-to-agent store on its model server (`PeerServer`, from `internal/ai/assistant/peer_settings.go`). */
class PeerStoreTest : AgentRig() {
    private val server = PeerServer(desk)
    private fun store() = PeerStore(desk.client, bound, gate(), scope)
    private fun loaded(): PeerStore = store().also { runBlocking { it.load() } }
    private fun members() = desk.on("GET /v1/members") { json(body = """{"data":[{"user":{"id":"u1","name":"Ada","email":"ada@example.test"},"role":"agent"},{"user":{"id":"u2","name":"Leo","email":"leo@example.test"},"role":"viewer"}],"next_cursor":null}""") }
    private fun teams() = desk.on("GET /v1/teams") { json(body = """{"data":[{"id":"tm1","name":"Support","private":false},{"id":"tm2","name":"Sales","private":true}],"next_cursor":null}""") }

    @Test fun fourStatesFourLines() = runBlocking {
        val ok = loaded().state.value
        assertTrue(ok.loaded && ok.settings!!.available && !ok.mailOff && ok.error == null)
        server.available = false
        assertFalse(loaded().state.value.settings!!.available)
        server.mail = false
        val off = loaded().state.value
        assertTrue(off.mailOff); assertNull(off.error); assertNull(off.settings)
        server.mail = true; server.failNext = 500 to "internal"
        val failed = loaded().state.value
        assertNotNull(failed.error); assertFalse(failed.mailOff)
    }

    @Test fun aFailedReadIsAnErrorNotOff() = runBlocking {
        server.failNext = 500 to "internal"
        val s = loaded().state.value
        assertNotNull(s.error); assertNull(s.settings); assertFalse(s.mailOff)
    }

    @Test fun theDefaultsAreTheServers() = runBlocking {
        server.ownAccount("a1", "me@example.test")
        val s = loaded().state.value.settings!!
        assertFalse(s.enabled); assertEquals("everyone", s.shareWith); assertTrue(s.allAccounts); assertEquals("summary", s.defaultMode)
        assertEquals("summary", s.accounts.single().mode); assertFalse(s.accounts.single().chosen)
    }

    @Test fun saveSendsTheWholeSettingsGolden() = runBlocking {
        server.ownAccount("a1", "me@example.test"); server.ownAccount("a2", "two@example.test")
        val s = loaded()
        s.edit { it.copy(enabled = true, shareWith = "chosen", users = listOf(PeerPerson("u2", "Leo", "l")), teams = listOf(PeerTeam("tm1", "Support")), rules = "  Never share prices.\r\nOk  ") }
        s.setAccountMode("a2", "verbatim")
        assertNull(s.save())
        val b = bodyOf("PUT /v1/me/assistant-peer")
        assertEquals(setOf("enabled", "share_with", "audience", "all_accounts", "default_mode", "accounts", "rules"), b.keys)
        assertEquals("chosen", b["share_with"]!!.jsonPrimitive.content)
        assertEquals(listOf("u2"), b["audience"]!!.jsonObject["user_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("tm1"), b["audience"]!!.jsonObject["team_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("only the account with its own choice is named", 1, b["accounts"]!!.jsonArray.size)
        assertEquals("Never share prices.\nOk", b["rules"]!!.jsonPrimitive.content)
        assertTrue(server.enabled)
        assertFalse(s.state.value.dirty)
    }

    @Test fun theAnswerReplacesTheDraftAndDiscardRestoresTheLastAnswer() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "A rule") }
        assertTrue(s.state.value.dirty)
        s.discard()
        assertFalse(s.state.value.dirty); assertEquals("", s.state.value.draft!!.rules)
        s.edit { it.copy(rules = "Kept") }
        assertNull(s.save())
        assertEquals("Kept", s.state.value.settings!!.rules); assertEquals("Kept", s.state.value.draft!!.rules)
    }

    @Test fun anUneditedSaveSendsTheStoredTextBackUnchanged() = runBlocking {
        server.rules = "Line one\n\n\nLine\ttwo"
        val s = loaded()
        s.edit { it.copy(enabled = true) }
        assertNull(s.save())
        assertEquals("Line one\n\n\nLine\ttwo", bodyOf("PUT /v1/me/assistant-peer")["rules"]!!.jsonPrimitive.content)
    }

    @Test fun aSaveRefusedKeepsTheDraftAndSaysWhy() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "Mine") }
        server.failNext = 422 to "validation_failed"
        assertEquals(PeerText.INVALID, s.save())
        assertEquals("Mine", s.state.value.draft!!.rules); assertTrue(s.state.value.dirty); assertEquals(PeerText.INVALID, s.state.value.saveError)
    }

    @Test fun anOffWorkspaceAnswerIsMappedAndTheStoreReads() = runBlocking {
        val s = loaded()
        s.edit { it.copy(enabled = true) }
        server.available = false
        assertEquals(PeerText.OFF_NOW, s.save())
        desk.await { s.state.value.settings?.available == false }
        assertTrue("the draft is kept", s.state.value.draft!!.enabled)
    }

    @Test fun aSecondSaveWhileItRunsSendsNothing() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "A") }
        val hold = java.util.concurrent.CountDownLatch(1)
        desk.on("PUT /v1/me/assistant-peer") { hold.await(10, java.util.concurrent.TimeUnit.SECONDS); Answers.one(200, server.view()) }
        val first = async(kotlinx.coroutines.Dispatchers.IO) { s.save() }
        desk.await { desk.requests("PUT /v1/me/assistant-peer").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.save())
        hold.countDown(); first.await()
        assertEquals(1, desk.requests("PUT /v1/me/assistant-peer").size)
    }

    @Test fun limitsRefuseBeforeSending() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "x".repeat(2001)) }
        assertNotNull(s.save())
        assertTrue(desk.requests("PUT /v1/me/assistant-peer").isEmpty())
        s.edit { it.copy(rules = "é".repeat(2000)) }
        assertNull(s.save())
    }

    @Test fun selfIsNeverInTheAudience() = runBlocking {
        val s = loaded()
        s.edit { it.copy(shareWith = "chosen", users = listOf(PeerPerson("u1", "Me", ""), PeerPerson("u2", "Leo", ""))) }
        assertNull(s.save())
        assertEquals(listOf("u2"), bodyOf("PUT /v1/me/assistant-peer")["audience"]!!.jsonObject["user_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun unchosenAccountsFollowTheScopeAndTheDefault() = runBlocking {
        server.ownAccount("a1", "me@example.test"); server.ownAccount("a2", "two@example.test")
        val s = loaded()
        s.setAccountMode("a2", "none")
        s.edit { it.copy(defaultMode = "verbatim") }
        assertEquals(listOf("verbatim", "none"), s.state.value.draft!!.accounts.map { it.mode })
        s.edit { it.copy(allAccounts = false) }
        assertEquals(listOf("none", "none"), s.state.value.draft!!.accounts.map { it.mode })
        assertNull(s.save())
        assertEquals(listOf("a2"), bodyOf("PUT /v1/me/assistant-peer")["accounts"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
    }

    @Test fun aRefreshKeepsTheDraftThePersonIsEditing() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "Typing") }
        s.load()
        assertEquals("Typing", s.state.value.draft!!.rules); assertTrue(s.state.value.dirty)
    }

    @Test fun asksArePagedAndAFailedPageKeepsEarlierRows() = runBlocking {
        for (i in 1..25) server.ask("k$i")
        val s = loaded()
        assertEquals(20, s.state.value.asks.size); assertTrue(s.state.value.asksMore)
        server.failNext = 500 to "internal"
        s.loadAsks(true)
        assertEquals(20, s.state.value.asks.size); assertNotNull(s.state.value.asksError); assertFalse(s.state.value.loadingMore)
        s.loadAsks(true)
        assertEquals(25, s.state.value.asks.size); assertFalse(s.state.value.asksMore)
    }

    @Test fun aFailedPickerListIsAnErrorNotNoPeople() = runBlocking {
        desk.on("GET /v1/members") { json(500, """{"code":"internal","detail":"boom"}""") }; teams()
        val s = loaded(); s.loadPeople()
        val p = s.state.value.people
        assertNotNull(p.peopleError); assertTrue(p.people.isEmpty()); assertNull(p.teamsError); assertEquals(2, p.teams.size)
    }

    @Test fun thePickerOffersWhatTheWorkspaceHas() = runBlocking {
        members(); teams()
        val s = loaded(); s.loadPeople()
        assertEquals(listOf("u1", "u2"), s.state.value.people.people.map { it.id })
        assertEquals(listOf("tm2", "tm1"), s.state.value.people.teams.map { it.id })
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "A") }
        workspace = null
        assertEquals(SettingsText.ENDED, s.save())
        assertTrue(desk.requests("PUT /v1/me/assistant-peer").isEmpty())
    }

    @Test fun anotherWorkspacesAnswerIsNeverShown() = runBlocking {
        val s = store(); workspace = null
        s.load()
        assertNull(s.state.value.settings)
    }

    @Test fun asksOfAnotherWorkspaceAreDropped() = runBlocking {
        server.ask("k1")
        val s = store(); workspace = null
        s.loadAsks(false)
        assertTrue(s.state.value.asks.isEmpty()); assertFalse(s.state.value.asksLoaded)
    }

    @Test fun aRefusedWriteTakesTheControlsAway() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "A") }
        server.failNext = 403 to "forbidden"
        assertNotNull(s.save())
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.save())
    }

    @Test fun neverReadsAnotherMembersSettings() = runBlocking {
        members(); teams()
        for (i in 1..3) server.ask("k$i")
        val s = loaded(); s.loadPeople(); s.edit { it.copy(enabled = true) }; s.save(); s.loadAsks(true)
        val paths = desk.requests.map { it.url.encodedPath }.toSet()
        assertTrue(paths.all { it == "/v1/me/assistant-peer" || it == "/v1/me/assistant-peer/asks" || it == "/v1/members" || it == "/v1/teams" })
    }

    @Test fun askTextsAreCleanedBoundedAndGoneWhenTheStoreStops() = runBlocking {
        server.ask("k1", question = "Hi\u0000 ‮boss " + "x".repeat(3000), answer = "ok")
        val s = loaded()
        val ask = s.state.value.asks.single()
        assertFalse(ask.question.contains('\u0000')); assertFalse(ask.question.contains('‮')); assertTrue(ask.question.length <= 1001)
        s.stop()
        assertTrue(s.state.value.asks.isEmpty()); assertNull(s.state.value.settings)
    }

    @Test fun anIdTheServerSendsThatIsNotAnIdIsDropped() = runBlocking {
        server.users += listOf("u2")
        desk.on("GET /v1/me/assistant-peer") { json(body = """{"available":true,"enabled":true,"share_with":"chosen","audience":{"users":[{"id":"../x","name":"X"},{"id":"u2","name":"Leo"}],"teams":[]},"all_accounts":true,"default_mode":"bogus","accounts":[],"rules":""}""") }
        val s = loaded().state.value.settings!!
        assertEquals(listOf("u2"), s.users.map { it.id }); assertEquals("summary", s.defaultMode)
        assertTrue(PeerRules.problem(s, "u1") == null)
    }

    @Test fun aReadThatStartedBeforeASaveNeverPutsTheOldSettingsBack() = runBlocking {
        val s = loaded()
        val release = java.util.concurrent.CountDownLatch(1); server.holdNextRead = release
        val old = async(kotlinx.coroutines.Dispatchers.IO) { s.load() }
        desk.await { desk.requests("GET /v1/me/assistant-peer").size >= 2 }
        s.edit { it.copy(rules = "Saved rule") }
        assertNull(s.save())
        release.countDown(); old.await()
        assertEquals("Saved rule", s.state.value.settings!!.rules); assertFalse("the draft does not look edited again", s.state.value.dirty)
    }

    @Test fun aDirtyDraftThatMeetsDifferentStoredSettingsSaysTheyChangedElsewhere() = runBlocking {
        val s = loaded()
        s.edit { it.copy(rules = "Mine") }
        assertFalse(s.state.value.changedElsewhere)
        s.load(); assertFalse("a read of the same settings says nothing", s.state.value.changedElsewhere)
        server.rules = "Changed on the web"
        s.load()
        assertTrue(s.state.value.changedElsewhere); assertEquals("Mine", s.state.value.draft!!.rules)
        s.discard(); assertFalse(s.state.value.changedElsewhere); assertEquals("Changed on the web", s.state.value.draft!!.rules)
    }
}
