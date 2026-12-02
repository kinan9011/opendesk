package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.collab.AccountAudience
import de.swovo.opendesk.core.settings.collab.AccountEdit
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.AgentRig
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

/** The mail accounts store on its model server (`CollabAccountsServer`, from `internal/collab/access.go` and `api_accounts.go`). The model carries the privacy rule: a private account is its owner's alone, admins included. */
class MailAccountsStoreTest : AgentRig() {
    private val server = CollabAccountsServer(desk)
    private fun asRole(r: Role, name: String) { role = r; server.role = name }
    private fun store() = MailAccountsStore(desk.client, bound, gate(), scope)
    private fun loaded(): MailAccountsStore = store().also { runBlocking { it.load() } }
    private fun ids(s: MailAccountsStore) = s.state.value.items.map { it.id }
    private fun seed() {
        server.seed("mine", "u1", name = "Work"); server.seed("team", "u2", "shared", teams = listOf("tm1"), name = "Support"); server.seed("theirs", "u2", "private", name = "Leo private")
    }

    @Test fun theListIsAskedWithManageOnlyForAnAdmin() = runBlocking {
        seed()
        asRole(Role.Agent, "agent"); loaded()
        asRole(Role.Admin, "admin"); loaded()
        assertEquals(listOf(null, "manage=true"), server.listQueries)
    }

    @Test fun aMemberSeesTheirOwnAndWhatIsSharedWithThemOnly() = runBlocking {
        seed()
        assertEquals(listOf("mine", "team"), ids(loaded()))
    }

    @Test fun anAdminSeesOrphanedSharedAccountsButNeverAnotherMembersPrivateOne() = runBlocking {
        seed(); server.seed("orphan", null, "shared", everyone = false)
        asRole(Role.Admin, "admin")
        assertEquals(listOf("mine", "team", "orphan"), ids(loaded()))
        asRole(Role.Agent, "agent")
        assertEquals("a member does not get the orphan", listOf("mine", "team"), ids(loaded()))
    }

    @Test fun aPrivateAccountOfAnotherMemberIsNeverShownEvenIfTheServerSendsIt() = runBlocking {
        seed(); server.hostile = true
        asRole(Role.Admin, "admin")
        val s = loaded()
        assertFalse("theirs" in ids(s)); assertEquals(listOf("mine", "team"), ids(s))
        assertNull(s.state.value.items.firstOrNull { it.id == "theirs" })
    }

    @Test fun anAdminCannotActOnAnotherMembersPrivateAccount() = runBlocking {
        seed(); server.hostile = true
        asRole(Role.Admin, "admin")
        val s = loaded()
        s.open("theirs"); assertNull(s.state.value.open)
        assertEquals(SettingsText.GONE, s.save("theirs", AccountEdit(name = "Mine now")))
        assertEquals(SettingsText.GONE, s.sync("theirs")); assertEquals(SettingsText.GONE, s.disconnect("theirs"))
        assertTrue(server.patches.isEmpty() && server.synced.isEmpty() && server.deleted.isEmpty())
        assertTrue(desk.requests.none { it.url.encodedPath.contains("theirs") })
    }

    @Test fun anAdminMayManageASharedAccountOfAnotherMemberTheyCanSee() = runBlocking {
        server.seed("team", "u2", "shared", everyone = true, name = "Support")
        asRole(Role.Admin, "admin")
        val s = loaded()
        assertTrue(s.state.value.items.single().canManage)
        assertNull(s.save("team", AccountEdit(name = "Help desk")))
        assertEquals("Help desk", s.state.value.items.single().name)
    }

    @Test fun aMemberCannotManageASharedAccountOfSomeoneElse() = runBlocking {
        seed()
        val s = loaded()
        assertFalse(s.state.value.items.first { it.id == "team" }.canManage)
        assertEquals(MailAccountsText.NOT_YOURS, s.save("team", AccountEdit(name = "X"))); assertEquals(MailAccountsText.NOT_YOURS, s.disconnect("team"))
        assertTrue(server.patches.isEmpty() && server.deleted.isEmpty())
    }

    @Test fun noRouteBeyondTheListedOnesIsEverAsked() = runBlocking {
        seed()
        val s = loaded(); s.save("mine", AccountEdit(name = "Z")); s.sync("mine"); s.disconnect("mine")
        val ok = Regex("""^/v1/collab/accounts(/[A-Za-z0-9_-]+(/sync)?)?$""")
        assertTrue(desk.requests.map { it.url.encodedPath }.toString(), desk.requests.all { ok.matches(it.url.encodedPath) })
    }

    @Test fun noMailSignatureOrProviderErrorIsKept() = runBlocking {
        seed(); server.seed("bad", "u1", status = "error")
        val s = loaded()
        val text = s.state.value.toString()
        assertFalse(text.contains("Secret signature")); assertFalse(text.contains("token expired"))
    }

    @Test fun renameSendsOnlyName() = runBlocking {
        seed(); val s = loaded()
        assertNull(s.save("mine", AccountEdit(name = " Sales ", color = "gray", replyAll = false)))
        assertEquals(setOf("name"), server.patches.last().second.keys); assertEquals("Sales", server.patches.last().second["name"]!!.jsonPrimitive.content)
        assertEquals("Sales", s.state.value.items.first { it.id == "mine" }.name)
    }

    @Test fun anEmptyNameResetsToTheAddress() = runBlocking {
        seed(); val s = loaded()
        assertNull(s.save("mine", AccountEdit(name = "")))
        assertEquals("", server.patches.last().second["name"]!!.jsonPrimitive.content)
        assertEquals("mine@example.test", s.state.value.items.first { it.id == "mine" }.name)
    }

    @Test fun nothingChangedSendsNothing() = runBlocking {
        seed(); val s = loaded()
        assertNull(s.save("mine", AccountEdit(name = "Work", color = "gray", replyAll = false)))
        assertTrue(server.patches.isEmpty())
    }

    @Test fun makingSharedSendsVisibilityAndAudience() = runBlocking {
        seed(); val s = loaded()
        assertNull(s.save("mine", AccountEdit(visibility = "shared", audience = AccountAudience(teamIds = listOf("tm1"), userIds = listOf("u3")))))
        val b = server.patches.last().second
        assertEquals(setOf("visibility", "shared_with"), b.keys)
        assertEquals("shared", s.state.value.items.first { it.id == "mine" }.visibility)
        assertEquals(listOf("tm1"), s.state.value.items.first { it.id == "mine" }.audience.teamIds)
    }

    @Test fun anAudienceSendsBackThePendingInvitations() = runBlocking {
        server.seed("mine", "u1", "shared", teams = listOf("tm1"), invited = listOf("inv1", "inv2"))
        val s = loaded()
        assertNull(s.save("mine", AccountEdit(visibility = "shared", audience = s.state.value.items.single().audience.copy(userIds = listOf("u3")))))
        assertEquals(listOf("inv1", "inv2"), server.patches.last().second["shared_with"]!!.jsonObject["invited"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        assertEquals("the server kept them", listOf("inv1", "inv2"), s.state.value.items.single().audience.invitedIds)
    }

    @Test fun makingPrivateIsOfferedToTheOwnerOnlyAndSendsOnlyTheVisibility() = runBlocking {
        server.seed("mine", "u1", "shared", everyone = true); server.seed("team", "u2", "shared", everyone = true)
        asRole(Role.Admin, "admin")
        val s = loaded()
        assertNotNull("an admin cannot make another member's account private", s.save("team", AccountEdit(visibility = "private")))
        assertNull(s.save("mine", AccountEdit(visibility = "private")))
        assertEquals(setOf("visibility"), server.patches.last().second.keys)
        assertEquals("private", s.state.value.items.first { it.id == "mine" }.visibility)
    }

    @Test fun handlingIsSentOnlyForASharedAccount() = runBlocking {
        server.seed("mine", "u1", "shared", everyone = true)
        val s = loaded()
        assertNull(s.save("mine", AccountEdit(handling = true, visibility = "shared")))
        assertEquals(setOf("handling_enabled"), server.patches.last().second.keys); assertTrue(s.state.value.items.single().handling)
        assertNull(s.save("mine", AccountEdit(visibility = "private")))
        assertFalse("going private turns it off", s.state.value.items.single().handling)
        assertNotNull(s.save("mine", AccountEdit(handling = true)))
    }

    @Test fun replyAllSendsOnlyThatKey() = runBlocking {
        seed(); val s = loaded()
        assertNull(s.save("mine", AccountEdit(replyAll = true)))
        assertEquals(setOf("reply_all"), server.patches.last().second.keys)
    }

    @Test fun syncNowIs202AndSaysSyncing() = runBlocking {
        seed(); val s = loaded()
        assertNull(s.sync("mine"))
        assertEquals(listOf("mine"), server.synced); assertEquals(MailAccountsText.SYNC_STARTED, s.state.value.note)
        assertNull("any visible account may be synced", s.sync("team"))
    }

    @Test fun disconnectIs204And404BothRemove() = runBlocking {
        seed(); server.seed("m2", "u1"); val s = loaded()
        assertNull(s.disconnect("mine")); assertEquals(listOf("team", "m2"), ids(s)); assertEquals(listOf("mine"), server.deleted)
        server.accounts.remove("m2")
        assertNull("gone is gone", s.disconnect("m2")); assertEquals(listOf("team"), ids(s))
    }

    @Test fun aFailedDisconnectLeavesTheRowAndSaysSo() = runBlocking {
        seed(); val s = loaded()
        server.failNext = 500 to "internal"
        assertNotNull(s.disconnect("mine")); assertTrue("mine" in ids(s)); assertFalse("mine" in s.state.value.busy)
    }

    @Test fun aSecondDisconnectWhileItRunsSendsNothing() = runBlocking {
        seed(); server.seed("mine2", "u1"); val s = loaded()
        val hold = java.util.concurrent.CountDownLatch(1)
        desk.on("DELETE /v1/collab/accounts/mine") { hold.await(10, java.util.concurrent.TimeUnit.SECONDS); de.swovo.opendesk.core.stores.settings.agent.Answers.empty204() }
        val first = async(kotlinx.coroutines.Dispatchers.IO) { s.disconnect("mine") }
        desk.await { desk.requests("DELETE /v1/collab/accounts/mine").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.disconnect("mine2"))
        hold.countDown(); first.await()
        assertTrue(desk.requests("DELETE /v1/collab/accounts/mine2").isEmpty())
    }

    @Test fun featureDisabledIsMailOffAndNotAnError() = runBlocking {
        seed(); server.mail = false
        val st = loaded().state.value
        assertTrue(st.mailOff); assertNull(st.error); assertTrue(st.items.isEmpty())
    }

    @Test fun aFailedListIsAnErrorRowNotNoAccounts() = runBlocking {
        seed(); server.failNext = 500 to "internal"
        val st = loaded().state.value
        assertNotNull(st.error); assertFalse(st.mailOff); assertTrue(st.loaded)
    }

    @Test fun aGoneAccountLeavesEveryList() = runBlocking {
        seed(); val s = loaded(); s.open("mine")
        server.accounts.remove("mine")
        assertEquals(SettingsText.GONE, s.save("mine", AccountEdit(name = "X")))
        assertFalse("mine" in ids(s)); assertNull(s.state.value.open)
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        seed(); val s = loaded()
        workspace = null
        assertEquals(SettingsText.ENDED, s.save("mine", AccountEdit(name = "X"))); assertEquals(SettingsText.ENDED, s.sync("mine")); assertEquals(SettingsText.ENDED, s.disconnect("mine"))
        assertTrue(server.patches.isEmpty() && server.synced.isEmpty() && server.deleted.isEmpty())
    }

    @Test fun aListForAnotherWorkspaceIsDropped() = runBlocking {
        seed(); val s = store(); workspace = null
        s.load()
        assertTrue(s.state.value.items.isEmpty()); assertFalse(s.state.value.loaded)
    }

    @Test fun anAccountEventReloadsTheList() = runBlocking {
        seed(); val s = loaded()
        server.seed("new", "u1")
        s.handle(Desk.event("collab.accounts"))
        desk.await { "new" in ids(s) }
    }

    @Test fun aRefusedChangeIsMappedToFixedWordsAndRereads() = runBlocking {
        seed(); val s = loaded()
        server.failNext = 422 to "validation_failed"
        assertEquals(MailAccountsText.INVALID, s.save("mine", AccountEdit(name = "A name")))
        server.failNext = 502 to "provider_error"
        assertEquals(MailAccountsText.PROVIDER, s.save("mine", AccountEdit(color = "red")))
    }

    @Test fun theAccountIdIsFilteredBeforeItReachesAPath() = runBlocking {
        desk.on("GET /v1/collab/accounts") { de.swovo.opendesk.core.net.json(body = """[{"id":"../etc","visibility":"shared","owner":{"id":"u1"}},{"id":"ok1","visibility":"shared","owner":{"id":"u1"},"can_manage":true}]""") }
        val s = loaded()
        assertEquals(listOf("ok1"), ids(s))
        assertEquals(SettingsText.GONE, s.sync("../etc"))
    }

    @Test fun aFormOpenedBeforeTheSharingChangedNeverSendsTheOldAudience() = runBlocking {
        server.seed("a1", "u1", "shared", everyone = true)
        val s = loaded(); val base = s.state.value.items.single()
        // On the web the sharing is narrowed to a team; the event reloads the row while the form (still holding `everyone`) is open.
        server.seed("a1", "u1", "shared", teams = listOf("tm2"))
        s.handle(Desk.event("collab.accounts")); desk.await { s.state.value.items.single().audience.teamIds == listOf("tm2") }
        assertNull(s.save("a1", AccountEdit(color = "red", visibility = "shared", audience = base.audience, base = base)))
        assertEquals("a colour is all that was sent", setOf("color"), server.patches.last().second.keys)
        assertEquals("the web's narrower sharing is still what the server holds", listOf("tm2"), s.state.value.items.single().audience.teamIds)
    }

    @Test fun aFormOpenedBeforeTheAccountWentPrivateDoesNotShareItAgain() = runBlocking {
        server.seed("a1", "u1", "shared", everyone = true)
        val s = loaded(); val base = s.state.value.items.single()
        server.seed("a1", "u1", "private")
        s.handle(Desk.event("collab.accounts")); desk.await { s.state.value.items.single().isPrivate }
        assertNull(s.save("a1", AccountEdit(name = "Sales", visibility = "shared", audience = base.audience, base = base)))
        assertEquals(setOf("name"), server.patches.last().second.keys); assertTrue(s.state.value.items.single().isPrivate)
    }

    @Test fun anInviteeWhoAcceptedBetweenOpenAndSaveKeepsAccess() = runBlocking {
        server.seed("a1", "u1", "shared", teams = listOf("tm1"), invited = listOf("inv1"))
        val s = loaded(); val base = s.state.value.items.single()
        server.seed("a1", "u1", "shared", teams = listOf("tm1"), users = listOf("u3"))   // the invitee accepted: a share now, no invitation
        s.handle(Desk.event("collab.accounts")); desk.await { s.state.value.items.single().audience.userIds == listOf("u3") }
        assertNull(s.save("a1", AccountEdit(name = "Renamed", visibility = "shared", audience = base.audience, base = base)))
        assertEquals(setOf("name"), server.patches.last().second.keys)
        assertEquals(listOf("u3"), s.state.value.items.single().audience.userIds)
    }

    @Test fun theInvitationsSentBackAreThoseOfTheLatestRowNotOfTheForm() = runBlocking {
        server.seed("a1", "u1", "shared", teams = listOf("tm1"), invited = listOf("inv1"))
        val s = loaded(); val base = s.state.value.items.single()
        server.seed("a1", "u1", "shared", teams = listOf("tm1"), users = listOf("u3"))
        s.handle(Desk.event("collab.accounts")); desk.await { s.state.value.items.single().audience.invitedIds.isEmpty() }
        assertNull(s.save("a1", AccountEdit(visibility = "shared", audience = base.audience.copy(teamIds = listOf("tm1", "tm2")), base = base)))
        assertEquals("the accepted invitation is not put back", emptyList<String>(), server.patches.last().second["shared_with"]!!.jsonObject["invited"]!!.jsonArray.toList())
    }

    @Test fun aPatchAnswerWithAnotherMembersPrivateAccountIsNotTakenIn() = runBlocking {
        seed(); server.hostilePatch = true
        val s = loaded()
        assertEquals(SettingsText.GONE, s.save("mine", AccountEdit(name = "Z")))
        assertEquals(listOf("mine", "team"), ids(s)); assertEquals("Work", s.state.value.items.first { it.id == "mine" }.name)
    }

    @Test fun anAccountNamedByItsAddressCanBeRecolouredAndSendsNoName() = runBlocking {
        server.seed("a1", "u1")   // the server names it by its address
        val s = loaded(); val base = s.state.value.items.single()
        assertEquals("a1@example.test", base.name)
        assertNull(s.save("a1", AccountEdit(name = base.name, color = "red", base = base)))
        assertEquals(setOf("color"), server.patches.last().second.keys)
        assertNull(s.save("a1", AccountEdit(name = "A1@Example.test", replyAll = true, base = base)))
        assertEquals(setOf("reply_all"), server.patches.last().second.keys)
    }

    @Test fun syncIsNotOfferedForAnOrphanTheAdminCannotSeeAndA404ReadsAgainInsteadOfDroppingTheRow() = runBlocking {
        server.seed("orphan", null, "shared", teams = listOf("tm2"))
        asRole(Role.Admin, "admin")
        val s = loaded()
        assertEquals(listOf("orphan"), ids(s))
        assertEquals(MailAccountsText.SYNC_UNAVAILABLE, s.sync("orphan")); assertTrue("nothing was sent", server.synced.isEmpty() && desk.requests("POST /v1/collab/accounts/orphan/sync").isEmpty())
        assertTrue("the row stays, with its disconnect", s.state.value.items.single().canManage)
        // An orphan shared with everyone is visible, so it may be synced; a 404 reads the list again and the row stays.
        server.seed("open", null, "shared", everyone = true); s.load()
        assertNull(s.sync("open")); desk.await { desk.requests("GET /v1/collab/accounts").size >= 3 }
        val before = desk.requests("GET /v1/collab/accounts").size
        desk.on("POST /v1/collab/accounts/open/sync") { de.swovo.opendesk.core.stores.settings.agent.Answers.notFound("Account") }
        assertEquals(MailAccountsText.SYNC_UNAVAILABLE, s.sync("open"))
        desk.await { desk.requests("GET /v1/collab/accounts").size > before }
        assertTrue("open" in ids(s))
    }
}
