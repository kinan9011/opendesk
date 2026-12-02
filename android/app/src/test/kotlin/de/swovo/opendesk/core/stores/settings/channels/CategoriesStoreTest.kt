package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.collab.Category
import de.swovo.opendesk.core.settings.collab.CategorySet
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.AgentRig
import de.swovo.opendesk.core.net.json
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

/** The categories store on its model server (`CategoriesServer`, from `internal/collab/api_categories.go` and `category_sets.go`). */
class CategoriesStoreTest : AgentRig() {
    private val server = CategoriesServer(desk)
    private fun store() = CategoriesStore(desk.client, bound, gate(), scope)
    private fun loaded(): CategoriesStore = store().also { runBlocking { it.load() } }
    private fun c(name: String, key: String? = null, color: String = "gray", desc: String = "") = Category(key, name, desc, color)
    private fun asMember() { role = Role.Agent; server.role = "agent" }

    @Test fun theWorkspaceSetIsSentWholeWithKeysKept() = runBlocking {
        server.seedWorkspace(); val s = loaded()
        val set = s.state.value.settings!!.workspace!!
        assertNull(s.saveWorkspace(set.copy(categories = set.categories + c("Social", "social", "teal")), null))
        val b = server.writes.last().second
        assertEquals(setOf("enabled", "categories"), b.keys)
        assertEquals(listOf("primary", "updates", "newsletters", "promotions", "social"), b["categories"]!!.jsonArray.map { it.jsonObject["key"]!!.jsonPrimitive.content })
        assertEquals(5, s.state.value.settings!!.workspace!!.categories.size)
    }

    @Test fun newCategoriesOmitTheirKeyAndTheServerMakesIt() = runBlocking {
        val s = loaded()
        assertNull(s.saveWorkspace(CategorySet(true, listOf(c("Main"), c("Receipts"))), null))
        val sent = server.writes.last().second["categories"]!!.jsonArray
        assertTrue(sent.none { "key" in it.jsonObject.keys })
        assertEquals(listOf("primary", "receipts"), s.state.value.settings!!.workspace!!.categories.map { it.key })
    }

    @Test fun lockedIsSentOnlyWhenChanged() = runBlocking {
        server.seedWorkspace(lock = true); val s = loaded()
        val set = s.state.value.settings!!.workspace!!
        assertNull(s.saveWorkspace(set, null)); assertFalse("locked" in server.writes.last().second.keys); assertTrue(s.state.value.settings!!.locked)
        assertNull(s.saveWorkspace(set, false)); assertEquals("false", server.writes.last().second["locked"]!!.jsonPrimitive.content); assertFalse(s.state.value.settings!!.locked)
    }

    @Test fun removeDefaultDeletesAndTheAnswerHasNoWorkspaceSet() = runBlocking {
        server.seedWorkspace(); val s = loaded()
        assertNull(s.removeWorkspace())
        assertNull(s.state.value.settings!!.workspace); assertEquals("workspace-delete", server.writes.last().first)
    }

    @Test fun aTeamSetIsPutAndAnUnknownTeamIsGone() = runBlocking {
        val s = loaded()
        assertNull(s.saveTeam("tm1", CategorySet(true, listOf(c("Main"), c("Billing")))))
        assertEquals(listOf("tm1"), s.state.value.settings!!.teams.map { it.teamId })
        assertEquals(CategoriesText.TEAM_GONE, s.saveTeam("tm9", CategorySet(true, listOf(c("Main"), c("Billing")))))
    }

    @Test fun followTheWorkspaceDeletesTheTeamSet() = runBlocking {
        server.seedTeam("tm1", "Support"); val s = loaded()
        assertNull(s.removeTeam("tm1")); assertTrue(s.state.value.settings!!.teams.isEmpty())
    }

    @Test fun teamOrderIsWholeAndAStaleOrderRereads() = runBlocking {
        server.seedTeam("tm1", "A"); server.seedTeam("tm2", "B"); server.seedTeam("tm3", "C"); val s = loaded()
        assertNull(s.moveTeam("tm3", -1))
        assertEquals(listOf("tm1", "tm3", "tm2"), server.writes.last().second["team_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("tm1", "tm3", "tm2"), s.state.value.settings!!.teams.map { it.teamId })
        server.teams.remove("tm1")
        assertEquals(SettingsText.REORDER_STALE, s.moveTeam("tm2", -1))
        desk.await { s.state.value.settings!!.teams.map { it.teamId } == listOf("tm3", "tm2") }
    }

    @Test fun movingBeyondTheEndsSendsNothing() = runBlocking {
        server.seedTeam("tm1", "A"); server.seedTeam("tm2", "B"); val s = loaded()
        assertNull(s.moveTeam("tm1", -1)); assertNull(s.moveTeam("tm2", 1))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aMemberSeesWhatTheServerSendsAndGetsNoWriteControls() = runBlocking {
        server.seedWorkspace(); asMember(); val s = loaded()
        assertNotNull(s.state.value.settings!!.workspace); assertTrue(s.canWrite().not())
        assertEquals(RefusalText.Write, s.saveWorkspace(s.state.value.settings!!.workspace!!, null))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aFailedReadIsAnErrorNotNoCategories() = runBlocking {
        server.failNext = 500 to "internal"
        val st = loaded().state.value
        assertNotNull(st.error); assertNull(st.settings); assertFalse(st.mailOff)
        server.mail = false
        assertTrue(loaded().state.value.mailOff)
    }

    @Test fun anInvalidSetIsRefusedBeforeSending() = runBlocking {
        val s = loaded()
        assertNotNull(s.saveWorkspace(CategorySet(true, listOf(c("Only"))), null)); assertNotNull(s.saveTeam("tm1", CategorySet(true, listOf(c("A"), c("a")))))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun aSecondSaveWhileItRunsSendsNothing() = runBlocking {
        val s = loaded()
        val hold = java.util.concurrent.CountDownLatch(1)
        desk.on("PUT /v1/collab/categories/workspace") { hold.await(10, java.util.concurrent.TimeUnit.SECONDS); json(200, "{}") }
        val first = async(kotlinx.coroutines.Dispatchers.IO) { s.saveWorkspace(CategorySet(true, listOf(c("Main"), c("Two"))), null) }
        desk.await { desk.requests("PUT /v1/collab/categories/workspace").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.saveTeam("tm1", CategorySet(true, listOf(c("Main"), c("Two")))))
        hold.countDown(); first.await()
        assertTrue(desk.requests("PUT /v1/collab/categories/teams/tm1").isEmpty())
    }

    @Test fun aFailedSaveSaysSoAndKeepsTheStateAsItWas() = runBlocking {
        server.seedWorkspace(); val s = loaded()
        val before = s.state.value.settings
        server.failNext = 422 to "validation_failed"
        assertEquals(CategoriesText.INVALID, s.saveWorkspace(CategorySet(true, listOf(c("Main"), c("Two"))), null))
        assertEquals(before, s.state.value.settings)
    }

    @Test fun aRefusedWriteTakesTheControlsAway() = runBlocking {
        val s = loaded()
        server.failNext = 403 to "forbidden"
        assertNotNull(s.saveWorkspace(CategorySet(true, listOf(c("Main"), c("Two"))), null))
        assertFalse(s.canWrite())
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        val s = loaded(); workspace = null
        assertEquals(SettingsText.ENDED, s.saveWorkspace(CategorySet(true, listOf(c("Main"), c("Two"))), null))
        assertTrue(server.writes.isEmpty())
    }

    @Test fun presetsComeFromTheAnswer() = runBlocking {
        val s = loaded()
        assertEquals(listOf("primary", "updates", "newsletters", "promotions", "social"), s.state.value.settings!!.presets.map { it.key })
    }

    @Test fun theTeamsForThePickerAreReadByTheStoreAndAFailureIsAnError() = runBlocking {
        desk.on("GET /v1/members") { json(500, """{"code":"internal","detail":"x"}""") }
        desk.on("GET /v1/teams") { json(body = """{"data":[{"id":"tm1","name":"A"}],"next_cursor":null}""") }
        val s = loaded(); s.loadTeams()
        assertEquals(1, s.state.value.teams.teams.size); assertNotNull(s.state.value.teams.peopleError)
    }

    @Test fun aReadThatStartedBeforeAWriteNeverPutsTheOldSettingsBack() = runBlocking {
        server.seedWorkspace(); val s = loaded()
        val release = java.util.concurrent.CountDownLatch(1); server.holdNextRead = release
        val old = async(kotlinx.coroutines.Dispatchers.IO) { s.load() }
        desk.await { desk.requests("GET /v1/collab/categories").size >= 2 }
        assertNull(s.saveWorkspace(CategorySet(true, listOf(c("Primary", "primary"), c("Only two", "two"))), null))
        release.countDown(); old.await()
        assertEquals(listOf("Primary", "Only two"), s.state.value.settings!!.workspace!!.categories.map { it.name })
    }

    @Test fun lockedGoesBackToFalseAfterTheDefaultIsRemovedLikeGo() = runBlocking {
        server.seedWorkspace(lock = true); val s = loaded()
        assertNull(s.removeWorkspace()); assertFalse(s.state.value.settings!!.locked)
        assertNull(s.saveWorkspace(CategorySet(true, listOf(c("Primary", "primary"), c("Two"))), null))
        assertFalse("the new default starts unlocked", s.state.value.settings!!.locked)
    }
}
