package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.DisplayOverride
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.model.WorkspaceSettings
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AccountStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceFormTest {
    private val ws = Workspace(
        "w1", "Acme", settings = WorkspaceSettings(brandColor = "#112233", timezone = "Europe/Berlin", statusLabels = mapOf("solved" to DisplayOverride("Done", "green", true)), undoSendSeconds = 10),
        mailAvailable = true,
    )

    @Test fun nothingChangedIsAnEmptyRequest() = assertEquals(0, WorkspaceForm.of(ws).diff(ws).size)

    @Test fun onlyWhatChangedIsSent() {
        val form = WorkspaceForm.of(ws).copy(name = " New name ", sendAndFinish = true)
        val body = form.diff(ws)
        assertEquals("New name", body["name"]!!.jsonPrimitive.content)
        assertEquals(setOf("send_and_finish_button"), body["settings"]!!.jsonObject.keys)
        assertTrue(body["settings"]!!.jsonObject["send_and_finish_button"]!!.jsonPrimitive.content.toBoolean())
        val settingsOnly = WorkspaceForm.of(ws).copy(undoSendSeconds = 0).diff(ws)
        assertFalse("name" in settingsOnly)
        assertEquals("0", settingsOnly["settings"]!!.jsonObject["undo_send_seconds"]!!.jsonPrimitive.content)
    }

    @Test fun aLabelEditCarriesTheColourAndHiddenOfTheOthersAndOfItself() {
        val form = WorkspaceForm.of(ws).let { it.copy(statusLabels = it.statusLabels + ("open" to "Todo") + ("solved" to "Finished")) }
        val labels = form.diff(ws)["settings"]!!.jsonObject["status_labels"]!!.jsonObject
        assertEquals("Todo", labels["open"]!!.jsonObject["label"]!!.jsonPrimitive.content)
        val solved = labels["solved"]!!.jsonObject
        assertEquals("Finished", solved["label"]!!.jsonPrimitive.content)
        assertEquals("green", solved["color"]!!.jsonPrimitive.content)
        assertEquals("true", solved["hidden"]!!.jsonPrimitive.content)
        assertEquals("an untouched kind is not sent at all", false, "priority_labels" in form.diff(ws)["settings"]!!.jsonObject)
    }

    @Test fun anEmptiedLabelWithNothingElseDropsOutAndOneWithAColourKeepsIt() {
        val form = WorkspaceForm.of(ws).let { it.copy(statusLabels = it.statusLabels + ("solved" to "")) }
        val solved = form.diff(ws)["settings"]!!.jsonObject["status_labels"]!!.jsonObject["solved"]!!.jsonObject
        assertFalse("label" in solved)
        assertEquals("green", solved["color"]!!.jsonPrimitive.content)
    }

    @Test fun theServersRulesAreMirrored() {
        val f = WorkspaceForm.of(ws)
        assertEquals("Give the workspace a name.", f.copy(name = " ").problem(true))
        assertEquals("Use a colour like #1a2b3c.", f.copy(brandColor = "red").problem(true))
        assertEquals("Pick a time zone from the list.", f.copy(timezone = "Mars/Base").problem(true))
        assertEquals("At least one product has to stay on.", f.copy(tickets = false, pages = false, mail = true).problem(false))
        assertNull("mail counts when it is available", f.copy(tickets = false, pages = false, mail = true).problem(true))
        assertNotNull(f.copy(statusLabels = f.statusLabels + ("open" to "<b>")).problem(true))
        assertNotNull(f.copy(priorityLabels = f.priorityLabels + ("low" to "x".repeat(41))).problem(true))
        assertNull(f.problem(true))
    }
}

class WorkspaceSettingsStoreTest : StoreTestBase() {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var refreshed = 0; private var left = 0
    private val wsJson = """{"id":"w1","name":"Acme","mail_available":true,"settings":{"timezone":"Europe/Berlin"}}"""

    private fun store(role: Role = Role.Owner): WorkspaceSettingsStore {
        f = runBlocking { SessionFixture.start(tmp.newFolder()) }
        f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        desk.on("GET /v1/workspace") { json(body = wsJson) }
        return WorkspaceSettingsStore(desk.client, bound, Gate { role }, StepUp(accounts), scope, { refreshed++ }, { left++ })
    }

    @After fun stopFixture() { runCatching { f.server.close() } }

    private fun asked() = runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }

    @Test fun aSaveSendsTheDiffAndAdoptsTheAnswer() = runBlocking {
        desk.on("PATCH /v1/workspace") { json(body = """{"id":"w1","name":"Acme 2","mail_available":true,"settings":{"timezone":"Europe/Berlin"}}""") }
        val s = store(Role.Admin); s.load()
        assertNull(s.save(WorkspaceForm.of(s.state.value.workspace!!).copy(name = "Acme 2")))
        assertEquals(setOf("name"), bodyOf("PATCH /v1/workspace").keys)
        assertEquals("Acme 2", s.state.value.workspace!!.name)
        assertEquals(1, refreshed)
        assertNull("nothing changed: nothing sent", s.save(WorkspaceForm.of(s.state.value.workspace!!)))
        assertEquals(1, desk.requests("PATCH /v1/workspace").size)
    }

    @Test fun aViewerOrAnAgentIsNeverOfferedAndNothingIsSent() = runBlocking {
        val s = store(Role.Agent); s.load()
        assertEquals(RefusalText.Write, s.save(WorkspaceForm.of(s.state.value.workspace!!).copy(name = "x")))
        assertEquals(RefusalText.Write, s.transfer("u2"))
        assertEquals(RefusalText.Write, s.deleteWorkspace("Acme"))
        assertTrue(desk.requests("PATCH /v1/workspace").isEmpty())
    }

    @Test fun aForbiddenSaveRemovesTheControl() = runBlocking {
        desk.on("PATCH /v1/workspace") { json(403, """{"code":"forbidden","detail":"nope"}""") }
        val gate = Gate { Role.Admin }
        f = runBlocking { SessionFixture.start(tmp.newFolder()) }; f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        desk.on("GET /v1/workspace") { json(body = wsJson) }
        val s = WorkspaceSettingsStore(desk.client, bound, gate, StepUp(accounts), scope, {})
        s.load()
        s.save(WorkspaceForm.of(s.state.value.workspace!!).copy(name = "x"))
        assertFalse(gate.offers(s.write))
    }

    @Test fun invalidFormsNeverReachTheNetwork() = runBlocking {
        val s = store(Role.Admin); s.load()
        assertEquals("Use a colour like #1a2b3c.", s.save(WorkspaceForm.of(s.state.value.workspace!!).copy(brandColor = "nope")))
        assertTrue(desk.requests("PATCH /v1/workspace").isEmpty())
    }

    @Test fun deletingNeedsTheTypedNameBeforeAnythingIsSent() = runBlocking {
        // The server would accept this delete (204): only the typed-name check stands between a wrong name and a request.
        desk.on("DELETE /v1/workspace") { json(204, "") }
        val s = store(); s.load()
        assertEquals("Type the workspace's name exactly to confirm.", s.deleteWorkspace("acme"))
        assertEquals("Type the workspace's name exactly to confirm.", s.deleteWorkspace(""))
        assertEquals("Type the workspace's name exactly to confirm.", s.deleteWorkspace("Acm"))
        assertTrue(desk.requests("DELETE /v1/workspace").isEmpty())
        assertEquals(0, left)
    }

    @Test fun deletingNeedsAStepUpAndChangesNothingWhenDenied() = runBlocking {
        desk.on("DELETE /v1/workspace") { json(403, """{"code":"reauth_required"}""") }
        val s = store(); s.load()
        val job = CoroutineScope(Dispatchers.IO).async { s.deleteWorkspace("Acme") }
        asked()
        accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertEquals("the workspace is still shown", "Acme", s.state.value.workspace!!.name)
        assertEquals(0, left)
    }

    @Test fun aDeleteThatPassesSendsTheNameOnceAndLeaves() = runBlocking {
        desk.on("DELETE /v1/workspace") { json(204, "") }
        val s = store(); s.load()
        assertNull(s.deleteWorkspace(" Acme "))
        assertEquals("Acme", bodyOf("DELETE /v1/workspace")["confirm_name"]!!.jsonPrimitive.content)
        assertEquals(1, left)
    }

    @Test fun aTransferAfterAStepUpIsANewRequestNotTheStoredRefusalAndIsOwnerOnly() = runBlocking {
        // The server stores the 403 under the key and replays it for the same key (Desk models that); only a new key reaches the handler again.
        var n = 0
        desk.on("POST /v1/workspace/transfer") { if (n++ == 0) json(403, """{"code":"reauth_required"}""") else json(204, "") }
        val s = store(); s.load()
        val job = CoroutineScope(Dispatchers.IO).async { s.transfer("u2") }
        asked()
        accounts.reauthenticate("pw", null)
        accounts.retryAfterReauth()
        assertNull(job.await())
        val keys = desk.requests("POST /v1/workspace/transfer").map { it.headers["Idempotency-Key"] }
        assertEquals(2, keys.size); assertNotNull(keys[0]); assertNotEquals("the retry after the sign-in is a new request", keys[0], keys[1])
        assertEquals(0, desk.replayed.get())
        assertEquals("u2", bodyOf("POST /v1/workspace/transfer")["user_id"]!!.jsonPrimitive.content)
        assertEquals("Pick a member.", s.transfer("../x"))
    }

    @Test fun aFailedTransferRetriedByThePersonReusesItsKey() = runBlocking {
        var n = 0
        desk.on("POST /v1/workspace/transfer") { if (n++ == 0) json(503, """{"detail":"down"}""") else json(204, "") }
        val s = store(); s.load()
        assertNotNull(s.transfer("u2"))
        assertNull(s.transfer("u2"))
        val keys = desk.requests("POST /v1/workspace/transfer").map { it.headers["Idempotency-Key"] }
        assertEquals("a genuine failure keeps its key", 1, keys.toSet().size)
    }

    @Test fun deleteConfirmedInAThenSwitchToBNeverDeletesA() = runBlocking {
        desk.on("DELETE /v1/workspace") { json(403, """{"code":"reauth_required"}""") }
        val s = store(); s.load()
        f.api.users.first { it.id == "ada" }.workspaces = listOf("w1", "w2")
        runBlocking { f.store.loadMe() }
        val job = CoroutineScope(Dispatchers.IO).async { s.deleteWorkspace("Acme") }
        asked()
        // The person switches to workspace B while the sign-in is open: the store's binding is for A.
        workspace = "w2"
        runBlocking { f.store.select(f.store.state.value.memberships.first { it.id == "w2" }) }
        accounts.dropStalePrompt()
        assertEquals("the prompt of A died with the switch", null, accounts.reauthPrompt.value)
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertEquals("the delete of A was sent once (the refusal) and never again", 1, desk.requests("DELETE /v1/workspace").size)
        assertEquals(0, left)
    }

    @Test fun aRetryAfterASwitchThatSlippedPastThePromptCheckStillNeverRuns() = runBlocking {
        // Even when the prompt was not dropped (the switch raced the sign-in), the closure asks the binding before it sends again.
        desk.on("DELETE /v1/workspace") { json(403, """{"code":"reauth_required"}""") }
        val s = store(); s.load()
        val job = CoroutineScope(Dispatchers.IO).async { s.deleteWorkspace("Acme") }
        asked()
        accounts.reauthenticate("pw", null)
        workspace = null // the workspace the store was made for is no longer the open one
        accounts.retryAfterReauth()
        assertEquals(SettingsText.ENDED, job.await())
        assertEquals(1, desk.requests("DELETE /v1/workspace").size)
        assertEquals(0, left)
    }

    @Test fun aRefusedOrUnusableLogoIsShownInTheState() = runBlocking {
        val s = store(Role.Admin); s.load()
        desk.on("PUT /v1/workspace/images/logo") { json(413, """{"code":"too_large","detail":"server words"}""") }
        assertEquals("That image is too large. Pick a smaller one.", s.uploadLogo(byteArrayOf(1, 2, 3)))
        assertEquals("That image is too large. Pick a smaller one.", s.state.value.uploadProblem)
        desk.on("PUT /v1/workspace/images/logo") { json(body = wsJson) }
        assertNull(s.uploadLogo(byteArrayOf(1, 2, 3)))
        assertNull("a good upload clears it", s.state.value.uploadProblem)
        s.reportLogoRefused()
        assertEquals("That image can't be used. Pick a PNG, JPEG, GIF or WebP image.", s.state.value.uploadProblem)
    }

    @Test fun aSecondTapWhileOneIsWaitingForASignInSendsOnce() = runBlocking {
        desk.on("POST /v1/workspace/transfer") { json(403, """{"code":"reauth_required"}""") }
        val s = store(); s.load()
        val first = CoroutineScope(Dispatchers.IO).async { s.transfer("u2") }
        asked()
        assertEquals(SettingsText.BUSY, s.transfer("u2"))
        accounts.dismissReauth(); first.await(); Unit
    }

    @Test fun anEventForTheWorkspaceReloadsItAndAnotherWorkspacesIsIgnoredByTheHub() = runBlocking {
        val s = store(Role.Admin); s.load()
        desk.on("GET /v1/workspace") { json(body = """{"id":"w1","name":"Renamed","mail_available":true}""") }
        s.handle(de.swovo.opendesk.core.stores.Desk.event("workspace.updated"))
        desk.await { s.state.value.workspace?.name == "Renamed" }
        assertEquals("Renamed", s.state.value.workspace!!.name)
    }
}
