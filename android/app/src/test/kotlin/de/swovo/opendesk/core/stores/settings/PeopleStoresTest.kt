package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MemberUser
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.TeamFull
import de.swovo.opendesk.core.model.TeamMemberRole
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.FakeClipboard
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.MemberRules
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SecretPresenter
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AccountStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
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

class MemberRulesTest {
    private fun m(id: String, role: Role) = Member(MemberUser(id, id), role)

    @Test fun table() {
        assertEquals(listOf(Role.Admin, Role.Viewer), MemberRules.assignable(Role.Owner, "me", m("a", Role.Agent)))
        assertEquals(listOf(Role.Agent, Role.Viewer), MemberRules.assignable(Role.Owner, "me", m("a", Role.Admin)).filter { it != Role.Admin })
        assertEquals("an admin never grants admin", listOf(Role.Viewer), MemberRules.assignable(Role.Admin, "me", m("a", Role.Agent)).filter { it != Role.Agent })
        assertTrue(Role.Admin !in MemberRules.assignable(Role.Admin, "me", m("a", Role.Agent)))
        assertEquals("an admin does not manage another admin", emptyList<Role>(), MemberRules.assignable(Role.Admin, "me", m("a", Role.Admin)))
        assertEquals("nobody changes the owner or themselves", emptyList<Role>(), MemberRules.assignable(Role.Owner, "me", m("o", Role.Owner)))
        assertEquals(emptyList<Role>(), MemberRules.assignable(Role.Owner, "me", m("me", Role.Agent)))
        assertEquals(emptyList<Role>(), MemberRules.assignable(Role.Agent, "me", m("a", Role.Viewer)))
        assertTrue(MemberRules.canRemove(Role.Owner, "me", m("a", Role.Admin)))
        assertFalse(MemberRules.canRemove(Role.Admin, "me", m("a", Role.Admin)))
        assertTrue(MemberRules.canRemove(Role.Admin, "me", m("a", Role.Agent)))
        assertFalse(MemberRules.canRemove(Role.Owner, "me", m("me", Role.Owner)))
        assertFalse(MemberRules.canRemove(Role.Agent, "me", m("a", Role.Viewer)))
        assertFalse(MemberRules.canLeave(Role.Owner)); assertTrue(MemberRules.canLeave(Role.Agent))
        assertTrue(MemberRules.canSetDeleteRule(Role.Admin, m("a", Role.Agent))); assertFalse(MemberRules.canSetDeleteRule(Role.Admin, m("a", Role.Viewer))); assertFalse(MemberRules.canSetDeleteRule(Role.Agent, m("a", Role.Agent)))
        assertEquals(listOf(Role.Agent, Role.Viewer), MemberRules.inviteRoles(Role.Admin)); assertTrue(Role.Admin in MemberRules.inviteRoles(Role.Owner)); assertEquals(emptyList<Role>(), MemberRules.inviteRoles(Role.Agent))
    }

    @Test fun emailShape() {
        for (ok in listOf("a@b.co", "first.last+tag@sub.example.com")) assertTrue(ok, MemberRules.emailOk(ok))
        for (bad in listOf("", "a", "a@b", "a b@c.co", "<a>@b.co", "a@b.c", "a@@b.co")) assertFalse(bad, MemberRules.emailOk(bad))
    }
}

class MembersStoreTest : StoreTestBase() {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var f: SessionFixture
    private lateinit var accounts: AccountStore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val presenter = SecretPresenter(scope, FakeClipboard())
    private var role = Role.Owner
    private val list = """{"data":[{"user":{"id":"me","name":"Me","email":"me@a.co"},"role":"owner"},{"user":{"id":"u2","name":"Bea","email":"b@a.co"},"role":"agent"},{"user":{"id":"../x","name":"Bad"},"role":"agent"},{"user":{"id":"u3","name":"Cy","email":"c@a.co"},"role":"admin"}],"next_cursor":null}"""

    private fun store(gate: Gate = Gate { role }, secrets: SecretPresenter = presenter): MembersStore {
        f = runBlocking { SessionFixture.start(tmp.newFolder()) }
        f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        desk.on("GET /v1/members") { json(body = list) }
        desk.on("GET /v1/invitations") { json(body = """{"data":[{"id":"i1","email":"new@a.co","role":"agent"}],"next_cursor":null}""") }
        return MembersStore(desk.client, bound, gate, StepUp(accounts), secrets, scope, { "me" }, { role })
    }

    @After fun stopFixture() { runCatching { f.server.close() } }
    private fun asked() = runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }

    @Test fun theListDropsMalformedIdsAndInvitationsLoadForAdmins() = runBlocking {
        val s = store(); s.load()
        assertEquals(setOf("me", "u2", "u3"), s.state.value.members.map { it.user.id }.toSet())
        assertEquals(listOf("i1"), s.state.value.invitations.map { it.id })
    }

    @Test fun anAgentDoesNotEvenAskForInvitations() = runBlocking {
        role = Role.Agent
        val s = store(); s.load()
        assertTrue(desk.requests("GET /v1/invitations").isEmpty())
    }

    @Test fun aRoleChangeWaitsForTheServerAndAdoptsItsAnswer() = runBlocking {
        desk.on("PATCH /v1/members/u2") { json(body = """{"user":{"id":"u2","name":"Bea"},"role":"viewer"}""") }
        val s = store(); s.load()
        val bea = s.state.value.members.first { it.user.id == "u2" }
        assertNull(s.setRole(bea, Role.Viewer))
        assertEquals("viewer", bodyOf("PATCH /v1/members/u2")["role"]!!.jsonPrimitive.content)
        assertEquals(Role.Viewer, s.state.value.members.first { it.user.id == "u2" }.role)
    }

    @Test fun aRoleTheRulesDoNotAllowIsNeverSent() = runBlocking {
        role = Role.Admin
        val s = store(); s.load()
        val bea = s.state.value.members.first { it.user.id == "u2" }
        assertEquals(RefusalText.Write, s.setRole(bea, Role.Admin))
        assertEquals(RefusalText.Write, s.setRole(s.state.value.members.first { it.user.id == "u3" }, Role.Viewer))
        assertEquals(RefusalText.Write, s.setRole(s.state.value.members.first { it.user.id == "me" }, Role.Viewer))
        assertTrue(desk.requests("PATCH /v1/members/u2").isEmpty())
    }

    @Test fun aDeniedStepUpLeavesTheOldRole() = runBlocking {
        desk.on("PATCH /v1/members/u2") { json(403, """{"code":"reauth_required"}""") }
        val s = store(); s.load()
        val bea = s.state.value.members.first { it.user.id == "u2" }
        val job = CoroutineScope(Dispatchers.IO).async { s.setRole(bea, Role.Admin) }
        asked(); accounts.dismissReauth()
        assertEquals("Cancelled. Nothing was changed.", job.await())
        assertEquals(Role.Agent, s.state.value.members.first { it.user.id == "u2" }.role)
    }

    @Test fun aForbiddenWriteRemovesTheControlButAReauth403DoesNot() = runBlocking {
        val gate = Gate { Role.Owner }
        desk.on("PATCH /v1/members/u2") { json(403, """{"code":"forbidden"}""") }
        val s = store(gate); s.load()
        val bea = s.state.value.members.first { it.user.id == "u2" }
        s.setRole(bea, Role.Viewer)
        assertFalse(gate.offers(s.change))
        assertTrue(s.assignable(bea).isEmpty())
        val g2 = Gate { Role.Owner }
        desk.on("PATCH /v1/members/u2") { json(403, """{"code":"reauth_required"}""") }
        val s2 = store(g2); s2.load()
        val job = CoroutineScope(Dispatchers.IO).async { s2.setRole(s2.state.value.members.first { it.user.id == "u2" }, Role.Viewer) }
        asked(); accounts.dismissReauth(); job.await()
        assertTrue("a sign-in check is not a refusal", g2.offers(s2.change))
    }

    @Test fun removeSendsOnceAndANotFoundIsSuccess() = runBlocking {
        desk.on("DELETE /v1/members/u2") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertNull(s.removeMember(s.state.value.members.first { it.user.id == "u2" }))
        assertFalse(s.state.value.members.any { it.user.id == "u2" })
        assertEquals(RefusalText.Write, s.removeMember(s.state.value.members.first { it.user.id == "me" }))
    }

    @Test fun anOwnerCannotLeaveAndAnAgentLeavesWithAHook() = runBlocking {
        val s = store(); s.load()
        assertEquals("Transfer ownership before you leave.", s.leave {})
        role = Role.Agent
        desk.on("DELETE /v1/members/me") { json(204, "") }
        var left = 0
        assertNull(s.leave { left++ })
        assertEquals(1, left)
    }

    @Test fun anInviteNeedsAnAddressAndARoleAndCarriesOneKey() = runBlocking {
        var n = 0
        desk.on("POST /v1/invitations") { if (n++ == 0) json(500, """{"detail":"down"}""") else json(201, """{"id":"i2","email":"x@a.co","role":"agent"}""") }
        val s = store(); s.load()
        assertEquals("Enter a full email address.", s.invite("nope", Role.Agent))
        assertEquals(RefusalText.Write, store(Gate { Role.Agent }).invite("x@a.co", Role.Agent))
        assertEquals("down", s.invite(" x@a.co ", Role.Agent))
        assertNull(s.invite("x@a.co", Role.Agent))
        val keys = desk.requests("POST /v1/invitations").map { it.headers["Idempotency-Key"] }
        assertNotNull(keys[0]); assertEquals(keys[0], keys[1])
        assertNull(s.invite("y@a.co", Role.Agent))
        assertNotEquals(keys[1], desk.requests("POST /v1/invitations").last().headers["Idempotency-Key"])
    }

    @Test fun theInvitationLinkGoesToTheOverlayAndNowhereElse() = runBlocking {
        desk.on("POST /v1/invitations/i1/link") { json(body = """{"url":"https://app.opendesk.sh/invite?token=SECRETTOKEN","expires_at":"2027-01-01T00:00:00Z"}""") }
        val s = store(); s.load()
        assertNull(s.showLink("i1"))
        assertEquals(SecretPresenter.Kind.InviteLink, presenter.shown.value!!.kind)
        assertEquals("https://app.opendesk.sh/invite?token=SECRETTOKEN", presenter.shown.value!!.items.single().value.reveal())
        assertFalse(s.state.value.toString().contains("SECRETTOKEN"))
        presenter.dismiss()
    }

    @Test fun anInvitationLinkAnsweredAfterAWorkspaceSwitchShowsNothing() = runBlocking {
        val latch = java.util.concurrent.CountDownLatch(1)
        desk.on("POST /v1/invitations/i1/link") { latch.await(); json(body = """{"url":"https://app.opendesk.sh/invite?token=SECRETTOKEN","expires_at":"2027-01-01T00:00:00Z"}""") }
        val p = SecretPresenter(scope, FakeClipboard(), open = { SecretPresenter.Owner(owner.id, workspace) })
        val s = store(secrets = p); s.load()
        val job = CoroutineScope(Dispatchers.IO).async { s.showLink("i1") }
        desk.await { desk.requests("POST /v1/invitations/i1/link").isNotEmpty() }
        workspace = "w2"
        latch.countDown()
        assertEquals(SettingsText.ENDED, job.await())
        assertNull(p.shown.value)
    }

    @Test fun aRevokeOfAGoneInvitationIsSuccess() = runBlocking {
        desk.on("DELETE /v1/invitations/i1") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertNull(s.revoke("i1"))
        assertTrue(s.state.value.invitations.isEmpty())
    }

    @Test fun aMalformedIdFromTheServerIsDroppedAndAnAdminRuleNeedsAnAgent() = runBlocking {
        val s = store(); s.load()
        assertEquals(RefusalText.Write, s.setDeleteRule(s.state.value.members.first { it.user.id == "u3" }, "all"))
        assertEquals(RefusalText.Write, s.setDeleteRule(s.state.value.members.first { it.user.id == "u2" }, "everything"))
        desk.on("PATCH /v1/members/u2/permissions") { json(body = """{"user":{"id":"u2","name":"Bea"},"role":"agent","message_delete":"all"}""") }
        assertNull(s.setDeleteRule(s.state.value.members.first { it.user.id == "u2" }, "all"))
        assertEquals("all", s.state.value.members.first { it.user.id == "u2" }.messageDelete)
    }

    @Test fun resyncReplacesTheListWhole() = runBlocking {
        val s = store(); s.load()
        desk.on("GET /v1/members") { json(body = """{"data":[{"user":{"id":"me","name":"Me"},"role":"owner"}],"next_cursor":null}""") }
        s.handle(de.swovo.opendesk.core.realtime.RealtimeUpdate.Resync)
        desk.await { s.state.value.members.size == 1 }
        assertEquals(listOf("me"), s.state.value.members.map { it.user.id })
    }
}

class TeamsStoreTest : StoreTestBase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var changed = 0
    private val list = """{"data":[{"id":"t1","name":"Support","description":"d","private":false,"members":[{"user_id":"u1","role":"lead"},{"user_id":"u2","role":"member"}]},{"id":"../x","name":"Bad"}],"next_cursor":null}"""
    private fun store(role: Role = Role.Admin, gate: Gate = Gate { role }): TeamsStore { desk.on("GET /v1/teams") { json(body = list) }; return TeamsStore(desk.client, bound, gate, scope, { role }) { changed++ } }

    @Test fun listDropsBadIdsAndJoinLeaveFollowTheRole() = runBlocking {
        val s = store(); s.load()
        assertEquals(listOf("t1"), s.state.value.teams.map { it.id })
        val t = s.state.value.teams.single()
        assertTrue(s.canLeave(t, "u1")); assertFalse(s.canLeave(t, "u9"))
        assertTrue("an admin outside the team may join", s.canJoin(t, "u9")); assertFalse(s.canJoin(t, "u1"))
        assertFalse(store(Role.Agent).canJoin(t, "u9"))
    }

    @Test fun leaveAnswers204WithNoBodyAndTheListsReload() = runBlocking {
        // The server answers 204 with an empty body: that is success, not a decoding failure.
        desk.on("POST /v1/teams/t1/leave") { json(204, "") }
        val s = store(); s.load()
        val before = desk.requests("GET /v1/teams").size
        assertNull(s.leave(s.state.value.teams.single()))
        desk.await { changed > 0 && desk.requests("GET /v1/teams").size > before }
        assertEquals(1, desk.requests("POST /v1/teams/t1/leave").size)
    }

    @Test fun joinReadsTheTeamItAnswersAndTheListsReload() = runBlocking {
        desk.on("POST /v1/teams/t1/join") { json(body = """{"id":"t1","name":"Support","private":false,"members":[{"user_id":"u1","role":"lead"},{"user_id":"u9","role":"observer"}]}""") }
        val s = store(); s.load()
        val before = desk.requests("GET /v1/teams").size
        assertNull(s.join(s.state.value.teams.single()))
        desk.await { changed > 0 && desk.requests("GET /v1/teams").size > before }
    }

    @Test fun aRenameSendsTheNameAloneAndKeepsRolesWhenMembersChange() = runBlocking {
        desk.on("PATCH /v1/teams/t1") { json(body = """{"id":"t1","name":"Help","members":[{"user_id":"u1","role":"lead"},{"user_id":"u2","role":"member"}]}""") }
        val s = store(); s.load(); val t = s.state.value.teams.single()
        assertNull(s.update(t, "Help", "d", setOf("u1", "u2")))
        assertEquals(setOf("name"), bodyOf("PATCH /v1/teams/t1").keys)
        assertNull(s.update(t, "Support", "d", setOf("u1", "u3")))
        val members = bodyOf("PATCH /v1/teams/t1")["members"]!!.jsonArray.map { it.jsonObject }
        assertEquals(setOf("u1" to "lead", "u3" to "member"), members.map { it["user_id"]!!.jsonPrimitive.content to it["role"]!!.jsonPrimitive.content }.toSet())
        assertNull("nothing changed: nothing sent", s.update(t, "Support", "d", setOf("u1", "u2")))
        assertEquals(2, desk.requests("PATCH /v1/teams/t1").size)
    }

    @Test fun aCreateCarriesAKeyAndAValidName() = runBlocking {
        desk.on("POST /v1/teams") { json(201, """{"id":"t9","name":"New","members":[]}""") }
        val s = store(); s.load()
        assertEquals("Give the team a name.", s.create(" ", "", emptySet(), false))
        assertNull(s.create("New", "", setOf("u1", "../x"), true))
        val body = bodyOf("POST /v1/teams")
        assertEquals("true", body["private"]!!.jsonPrimitive.content)
        assertEquals(listOf("u1"), body["member_ids"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNotNull(desk.requests("POST /v1/teams").single().headers["Idempotency-Key"])
        assertTrue(s.state.value.teams.any { it.id == "t9" })
    }

    @Test fun aGoneTeamLeavesEveryList() = runBlocking {
        desk.on("PATCH /v1/teams/t1") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertEquals(SettingsText.GONE, s.update(s.state.value.teams.single(), "x", "d", setOf("u1", "u2")))
        assertTrue(s.state.value.teams.isEmpty())
        assertTrue("the lookups reload too", changed > 0)
    }

    @Test fun aDeleteOf404IsSuccessAndAViewerNeverSends() = runBlocking {
        desk.on("DELETE /v1/teams/t1") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertNull(s.delete(s.state.value.teams.single()))
        assertTrue(s.state.value.teams.isEmpty())
        val v = store(Role.Viewer)
        assertEquals(RefusalText.Write, v.create("x", "", emptySet(), false))
        assertEquals(RefusalText.Write, v.delete(TeamFull("t1")))
    }

    @Test fun aForbiddenWriteRemovesTheControl() = runBlocking {
        val gate = Gate { Role.Admin }
        desk.on("POST /v1/teams") { json(403, """{"code":"forbidden"}""") }
        val s = store(gate = gate); s.load()
        s.create("x", "", emptySet(), false)
        assertFalse(s.canWrite())
    }
}

class BillingStoreTest : StoreTestBase() {
    @Test fun figuresAreTheApiValues() = runBlocking {
        desk.on("GET /v1/billing") { json(body = """{"plan":"self_hosted","billing_enabled":true,"status":"active","interval":"year","seats":3,"billed_seats":4,"limits":{"max_members":10,"max_mailboxes":2},"usage":{"members":4,"mailboxes":1},"ai":{"unlimited":false,"monthly_usd":10.5,"used_usd":2.25,"remaining_usd":8.25},"payment_method":{"brand":"visa","last4":"4242"}}""") }
        desk.on("GET /v1/billing/invoices") { json(body = """{"data":[{"id":"in_1","number":"A-1","created":"2026-01-02T00:00:00Z","total":1999,"currency":"usd","status":"paid","url":"https://stripe.example/x"},{"id":"../x"}]}""") }
        val s = BillingStore(desk.client, bound); s.load()
        val b = s.state.value.billing!!
        assertEquals(3, b.seats); assertEquals(4, b.billedSeats); assertEquals(8.25, b.ai.remainingUsd, 0.0)
        assertEquals("4242", b.paymentMethod!!.last4)
        assertEquals(listOf("in_1"), s.state.value.invoices.map { it.id })
        assertEquals("w1", desk.requests("GET /v1/billing").single().headers["OD-Workspace"])
    }

    @Test fun billingDisabledIsSaidAndNothingElseIsRequested() = runBlocking {
        desk.on("GET /v1/billing") { json(404, """{"code":"billing_disabled"}""") }
        val s = BillingStore(desk.client, bound); s.load()
        assertTrue(s.state.value.disabled)
        assertTrue(desk.requests("GET /v1/billing/invoices").isEmpty())
    }

    @Test fun otherErrorsKeepTheFixedText() = runBlocking {
        desk.on("GET /v1/billing") { json(500, """{"detail":"boom"}""") }
        val s = BillingStore(desk.client, bound); s.load()
        assertFalse(s.state.value.disabled)
        assertNotNull(s.state.value.error)
    }
}
