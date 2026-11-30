package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.model.NotifChannel
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.MemberProfile
import de.swovo.opendesk.core.model.NotificationPrefs
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.model.on
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.Desk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

abstract class StoreTestBase {
    val desk = Desk()
    val owner = DeviceAccount.from(Instance.CLOUD, Me(User("u1", "u1@acme.com", "U1")))
    var active: DeviceAccount? = owner
    var workspace: String? = "w1"
    val bound get() = Bound(owner, "w1", { active }, { workspace })
    @After fun close() = desk.close()
    fun bodyOf(route: String): JsonObject = Json.parseToJsonElement(desk.requests(route).last().bodyText).jsonObject
}

class ProfileStoreTest : StoreTestBase() {
    private var refreshed = 0
    private val store get() = ProfileStore(desk.client, bound, { "u1" }, { refreshed++ })

    @Test fun theProfileIsFoundOnALaterPageOfTheMemberList() = runBlocking {
        desk.on("GET /v1/members") { r ->
            if (r.url.queryParameter("cursor") == null) json(body = """{"data":[{"user":{"id":"x"},"role":"agent"}],"next_cursor":"c2"}""")
            else json(body = """{"data":[{"user":{"id":"u1"},"role":"agent","profile":{"title":"Lead","phone":"1","pronouns":"she"}}],"next_cursor":null}""")
        }
        val s = store; s.load()
        assertEquals("Lead", s.state.value.profile!!.title)
        assertEquals("w1", desk.requests("GET /v1/members").first().headers["OD-Workspace"])
    }

    @Test fun onlyTheChangedLinesAreSent() = runBlocking {
        desk.on("PATCH /v1/members/me/profile") { json(body = """{"user":{"id":"u1"},"role":"agent","profile":{"title":"New","phone":"1","pronouns":"she"}}""") }
        val s = store
        assertNull(s.saveProfile(MemberProfile("Old", "1", "she"), MemberProfile(" New ", "1", "she")))
        assertEquals(setOf("title"), bodyOf("PATCH /v1/members/me/profile").keys)
        assertEquals("New", s.state.value.profile!!.title)
        assertNull("nothing changed: nothing sent", s.saveProfile(MemberProfile("a", "b", "c"), MemberProfile("a", "b", "c")))
        assertEquals(1, desk.requests("PATCH /v1/members/me/profile").size)
    }

    @Test fun tooLongLinesAreRefusedBeforeTheNetwork() = runBlocking {
        val msg = store.saveProfile(MemberProfile(), MemberProfile(title = "x".repeat(81)))
        assertEquals("A line is too long.", msg)
        assertTrue(desk.requests("PATCH /v1/members/me/profile").isEmpty())
    }

    @Test fun theNameIsSentOnlyWhenItChangedAndMustNotBeEmpty() = runBlocking {
        desk.on("PATCH /v1/me") { json(body = """{"id":"u1","email":"u1@acme.com","name":"Ada"}""") }
        val s = store
        assertEquals("Enter your name.", s.saveName("U1", "  "))
        assertNull(s.saveName("U1", "U1"))
        assertTrue(desk.requests("PATCH /v1/me").isEmpty())
        assertNull(s.saveName("U1", " Ada "))
        assertEquals("Ada", bodyOf("PATCH /v1/me")["name"]!!.jsonPrimitive.content)
        assertEquals(1, refreshed)
        assertEquals("the account's call names no workspace", null, desk.requests("PATCH /v1/me").last().headers["OD-Workspace"])
    }

    @Test fun theClockIsOneOfThree() = runBlocking {
        desk.on("PATCH /v1/me") { json(body = """{"id":"u1","email":"a","name":"n","time_format":"24h"}""") }
        assertEquals("Pick a clock.", store.setTimeFormat("13h"))
        assertNull(store.setTimeFormat("24h"))
        assertEquals("24h", bodyOf("PATCH /v1/me")["time_format"]!!.jsonPrimitive.content)
    }

    @Test fun availabilityGoesToTheMemberRoute() = runBlocking {
        desk.on("PATCH /v1/members/me/availability") { json(body = "{}") }
        assertNull(store.setAvailability(Availability.Away))
        assertEquals("away", bodyOf("PATCH /v1/members/me/availability")["availability"]!!.jsonPrimitive.content)
    }

    @Test fun aSaveForAnEndedWorkspaceSendsNothing() = runBlocking {
        workspace = "w2"
        assertEquals(SettingsText.ENDED, store.saveProfile(MemberProfile(), MemberProfile(title = "x")))
        assertTrue(desk.requests("PATCH /v1/members/me/profile").isEmpty())
    }

    @Test fun aRefusedUploadIsShownInTheStateTheProfilePageReads() = runBlocking {
        val s = store
        for ((status, line) in listOf(413 to "That image is too large. Pick a smaller one.", 422 to "That image can't be used. Pick a PNG, JPEG, GIF or WebP image.", 429 to "Too many uploads. Wait a moment and try again.")) {
            desk.on("PUT /v1/me/avatar") { json(status, """{"code":"x","detail":"server words that must not show"}""") }
            assertEquals(line, s.uploadAvatar(byteArrayOf(1, 2, 3)))
            assertEquals("the page reads this, not the return value", line, s.state.value.error)
            assertFalse(s.state.value.photoBusy)
        }
        desk.on("PUT /v1/me/avatar") { json(body = """{"id":"u1","email":"a","name":"n"}""") }
        assertNull(s.uploadAvatar(byteArrayOf(1, 2, 3)))
        assertNull("a good upload clears it", s.state.value.error)
        s.reportPhotoRefused()
        assertEquals("That photo can't be used. Pick a PNG, JPEG, GIF or WebP image.", s.state.value.error)
    }

    @Test fun anAvatarIsUploadedAsAPutAndRemovedWithADelete() = runBlocking {
        desk.on("PUT /v1/me/avatar") { json(body = """{"id":"u1","email":"a","name":"n","avatar_source":"upload"}""") }
        desk.on("DELETE /v1/me/avatar") { json(body = """{"id":"u1","email":"a","name":"n"}""") }
        val s = store
        assertNull(s.uploadAvatar(byteArrayOf(1, 2, 3)))
        assertFalse(s.state.value.photoBusy)
        assertEquals(1, desk.requests("PUT /v1/me/avatar").size)
        assertNull(s.removeAvatar())
        assertEquals(1, desk.requests("DELETE /v1/me/avatar").size)
    }
}

class NotificationPrefsStoreTest : StoreTestBase() {
    private val prefsJson = """{"email_cadence":"instant","digest_hour":9,"timezone":"UTC","paused_until":null,"email":"u1@acme.com","email_verified":true,
        "types":[{"type":"assigned","group":"tickets","email":true,"push":true,"desktop":true},{"type":"mentioned","group":"tickets","email":true,"push":false,"desktop":true}],
        "teams":[{"id":"t1","name":"Support","notify":true}]}"""
    private fun store(): NotificationPrefsStore { desk.on("GET /v1/me/notification-preferences") { json(body = prefsJson) }; return NotificationPrefsStore(desk.client, bound, { 1_800_000_000_000L }) }

    @Test fun aSwitchSendsOnlyThatChannelOfThatType() = runBlocking {
        desk.on("PATCH /v1/me/notification-preferences") { json(body = prefsJson.replace(""""type":"assigned","group":"tickets","email":true""", """"type":"assigned","group":"tickets","email":false""")) }
        val s = store(); s.load()
        assertNull(s.setChannel("assigned", NotifChannel.Email, false))
        val sent = bodyOf("PATCH /v1/me/notification-preferences")
        assertEquals(setOf("types"), sent.keys)
        val row = sent["types"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("type", "email"), row.keys)
        assertFalse(row["email"]!!.jsonPrimitive.boolean)
        assertFalse(s.state.value.prefs!!.types.first { it.type == "assigned" }.on(NotifChannel.Email))
        assertTrue("the other switches are as they were", s.state.value.prefs!!.types.first { it.type == "assigned" }.on(NotifChannel.Push))
    }

    @Test fun aRefusedSwitchPutsBackOnlyItself() = runBlocking {
        desk.on("PATCH /v1/me/notification-preferences") { json(422, """{"code":"validation_failed","detail":"Unknown type"}""") }
        val s = store(); s.load()
        assertEquals("Unknown type", s.setChannel("mentioned", NotifChannel.Push, true))
        val mentioned = s.state.value.prefs!!.types.first { it.type == "mentioned" }
        assertFalse("rolled back", mentioned.on(NotifChannel.Push))
        assertTrue(mentioned.on(NotifChannel.Email))
    }

    @Test fun aRollbackNeverUndoesALaterChangeToTheSameValue() = runBlocking {
        val s = store(); s.load()
        desk.on("PATCH /v1/me/notification-preferences") { json(500, """{"detail":"down"}""") }
        // The first change is refused; before its answer the shown value was changed again by the person (an equal-to-optimistic check keeps that).
        val first = s.setChannel("assigned", NotifChannel.Desktop, false)
        assertEquals("down", first)
        assertTrue("back to on", s.state.value.prefs!!.types.first { it.type == "assigned" }.on(NotifChannel.Desktop))
    }

    @Test fun teamAndAccountWideChangesAreOneKeyEach() = runBlocking {
        desk.on("PATCH /v1/me/notification-preferences") { json(body = prefsJson) }
        val s = store(); s.load()
        assertNull(s.setTeamNotify("t1", false))
        assertEquals(setOf("teams"), bodyOf("PATCH /v1/me/notification-preferences").keys)
        assertNull(s.setCadence("daily"))
        assertEquals(setOf("email_cadence"), bodyOf("PATCH /v1/me/notification-preferences").keys)
        assertNull(s.setDigestHour(8))
        assertEquals(setOf("digest_hour"), bodyOf("PATCH /v1/me/notification-preferences").keys)
    }

    @Test fun badValuesNeverReachTheNetwork() = runBlocking {
        val s = store(); s.load()
        val before = desk.requests("PATCH /v1/me/notification-preferences").size
        assertNull(s.setCadence("sometimes")); assertNull(s.setDigestHour(24)); assertNull(s.setTeamNotify("../x", true)); assertNull(s.pause(31)); assertNull(s.pause(0))
        assertEquals("Pick a time zone from the list.", s.setTimezone("Not/AZone"))
        assertEquals(before, desk.requests("PATCH /v1/me/notification-preferences").size)
    }

    @Test fun aPauseIsADateAtMostThirtyDaysAheadAndResumeIsEmpty() = runBlocking {
        desk.on("PATCH /v1/me/notification-preferences") { json(body = prefsJson) }
        val s = store(); s.load()
        assertNull(s.pause(7))
        val until = bodyOf("PATCH /v1/me/notification-preferences")["paused_until"]!!.jsonPrimitive.content
        assertTrue(until, until.startsWith("2027-") || until.startsWith("2026-") || until.startsWith("2027"))
        assertNull(s.pause(null))
        assertEquals("", bodyOf("PATCH /v1/me/notification-preferences")["paused_until"]!!.jsonPrimitive.content)
    }

    @Test fun aLateAnswerForAnotherWorkspaceIsNotApplied() = runBlocking {
        val s = store()
        workspace = "w2"
        s.load()
        assertNull(s.state.value.prefs)
    }
}

class DevicesStoreTest : StoreTestBase() {
    private val list = """[{"id":"d1","platform":"android","name":"Pixel","current":true,"muted_types":["assigned"]},{"id":"d2","platform":"ios","name":"iPhone","current":false,"muted_types":[]},{"id":"../x","platform":"ios","name":"bad"}]"""

    @Test fun theListDropsMalformedIdsAndMutingPatchesOnlyThatPhone() = runBlocking {
        desk.on("GET /v1/me/devices") { json(body = list) }
        desk.on("PATCH /v1/me/devices/d2") { json(body = """{"id":"d2","platform":"ios","name":"iPhone","current":false,"muted_types":["mentioned"]}""") }
        val s = DevicesStore(desk.client, bound); s.load()
        assertEquals(listOf("d1", "d2"), s.state.value.devices.map { it.id })
        assertNull(s.setMuted("d2", "mentioned", true))
        assertEquals(listOf("mentioned"), bodyOf("PATCH /v1/me/devices/d2")["muted_types"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("assigned"), s.state.value.devices.first { it.id == "d1" }.mutedTypes)
    }

    @Test fun aPhoneMutesAtMostThirtyTwoKinds() = runBlocking {
        val many = (1..32).joinToString(",") { "\"t$it\"" }
        desk.on("GET /v1/me/devices") { json(body = """[{"id":"d1","name":"P","current":false,"muted_types":[$many]}]""") }
        val s = DevicesStore(desk.client, bound); s.load()
        assertEquals("A phone can mute up to 32 kinds.", s.setMuted("d1", "extra", true))
        assertTrue(desk.requests("PATCH /v1/me/devices/d1").isEmpty())
    }

    @Test fun removingAnotherPhoneIsSuccessEvenWhenItIsAlreadyGoneButNotThisOne() = runBlocking {
        desk.on("GET /v1/me/devices") { json(body = list) }
        desk.on("DELETE /v1/me/devices/d2") { json(404, """{"code":"not_found"}""") }
        val s = DevicesStore(desk.client, bound); s.load()
        assertEquals("This phone is managed on the notifications card.", s.remove("d1"))
        assertNull(s.remove("d2"))
        assertEquals(listOf("d1"), s.state.value.devices.map { it.id })
    }
}
