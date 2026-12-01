package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A contact's or company's photo (`PUT/DELETE /v1/contacts/{id}/avatar`, `internal/helpdesk/contacts/avatars.go` 103: agents and above), bound to the workspace the store was made for. */
class ContactAvatarTest {
    private val desk = Desk()
    @After fun tearDown() = desk.close()
    private fun contactBody(avatar: String?) = """{"id":"c1","name":"Ada","email":"a@x.co","avatar_url":${avatar?.let { "\"$it\"" } ?: "null"},"created_at":"x"}"""
    private fun routes(avatar: () -> String? = { null }) {
        desk.on("GET /v1/contacts/c1") { json(body = contactBody(avatar())) }
        desk.on("GET /v1/custom-fields") { json(body = """{"data":[]}""") }
        desk.on("GET /v1/contacts/c1/tickets") { json(body = """{"data":[]}""") }
    }
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)

    @Test fun anAvatarIsUploadedForThatContactInThatWorkspace() = runBlocking {
        var url: String? = null
        routes { url }
        desk.on("PUT /v1/contacts/c1/avatar") { url = "https://cdn.example.com/a.jpg"; json(body = contactBody(url)) }
        val s = ContactDetailStore("c1", desk.client, desk.scope, workspaceId = "w1"); s.load()
        assertTrue(s.uploadAvatar(jpeg))
        val put = desk.requests("PUT /v1/contacts/c1/avatar").single()
        assertEquals("w1", put.headers["OD-Workspace"])
        assertTrue("a multipart body with a file part", put.headers["Content-Type"]!!.startsWith("multipart/form-data") && put.bodyText.contains("name=\"file\""))
        assertEquals("the server's answer is the record that is held", "https://cdn.example.com/a.jpg", s.state.value.contact!!.avatarUrl)
        assertEquals("no second read", 1, desk.requests("GET /v1/contacts/c1").size)
    }

    @Test fun aSwitchBeforeTheAnswerSendsItToTheWorkspaceItWasMadeFor() = runBlocking {
        routes()
        desk.on("PUT /v1/contacts/c1/avatar") { json(body = contactBody(null)) }
        val s = ContactDetailStore("c1", desk.client, desk.scope, workspaceId = "w1"); s.load()
        desk.client.setWorkspace("w2") // another workspace is open by now
        s.uploadAvatar(jpeg)
        assertEquals("w1", desk.requests("PUT /v1/contacts/c1/avatar").single().headers["OD-Workspace"])
    }

    @Test fun aGoneContactLeavesEveryList() = runBlocking {
        routes()
        desk.on("PUT /v1/contacts/c1/avatar") { json(404, """{"code":"not_found"}""") }
        val gone = mutableListOf<String>()
        val s = ContactDetailStore("c1", desk.client, desk.scope, onGone = { gone += it }, workspaceId = "w1"); s.load()
        assertFalse(s.uploadAvatar(jpeg))
        assertTrue(s.state.value.gone); assertEquals(listOf("c1"), gone)
    }

    @Test fun aRefusalIsShownAsTypedText() = runBlocking {
        routes()
        desk.on("PUT /v1/contacts/c1/avatar") { json(413, """{"code":"too_large","detail":"<secret server text>"}""") }
        val s = ContactDetailStore("c1", desk.client, desk.scope, workspaceId = "w1"); s.load()
        assertFalse(s.uploadAvatar(jpeg))
        assertEquals("That image is too large. Pick a smaller one.", s.state.value.notice)
    }

    @Test fun anImageTheAppCannotUseIsRefusedBeforeTheNetwork() = runBlocking {
        routes()
        val s = ContactDetailStore("c1", desk.client, desk.scope, workspaceId = "w1"); s.load()
        s.photoRefused()
        assertEquals("That image can't be used. Pick a PNG, JPEG, GIF or WebP image.", s.state.value.notice)
        assertTrue(desk.requests("PUT /v1/contacts/c1/avatar").isEmpty())
    }

    @Test fun removingIsADeleteAndTheRecordIsReadAgain() = runBlocking {
        var url: String? = "https://cdn.example.com/a.jpg"
        routes { url }
        desk.on("DELETE /v1/contacts/c1/avatar") { url = null; json(body = contactBody(null)) }
        val s = ContactDetailStore("c1", desk.client, desk.scope, workspaceId = "w1"); s.load()
        assertNotNull(s.state.value.contact!!.avatarUrl)
        assertTrue(s.removeAvatar())
        assertNull(s.state.value.contact!!.avatarUrl)
    }

    @Test fun aCompanyPhotoGoesToItsOwnRoute() = runBlocking {
        desk.on("GET /v1/companies/k1") { json(body = """{"id":"k1","name":"Acme","domain":"acme.com","created_at":"x"}""") }
        desk.on("GET /v1/custom-fields") { json(body = """{"data":[]}""") }
        desk.on("GET /v1/contacts") { json(body = """{"data":[]}""") }
        desk.on("PUT /v1/companies/k1/avatar") { json(body = """{"id":"k1","name":"Acme","domain":"acme.com","avatar_url":"https://cdn.example.com/k.jpg","created_at":"x"}""") }
        val s = CompanyDetailStore("k1", desk.client, desk.scope, workspaceId = "w1"); s.load()
        assertTrue(s.uploadAvatar(jpeg))
        assertEquals("w1", desk.requests("PUT /v1/companies/k1/avatar").single().headers["OD-Workspace"])
    }

    // S1: the image lines belong to the photo calls; any other write keeps its own.
    @Test fun anInvalidEmailKeepsItsOwnLineAndAnImage422GetsTheImageLine() = runBlocking {
        routes()
        desk.on("POST /v1/contacts/c1/emails") { json(422, """{"code":"validation_failed","detail":"not an address"}""") }
        desk.on("PUT /v1/contacts/c1/avatar") { json(422, """{"code":"validation_failed","detail":"not an image"}""") }
        val s = ContactDetailStore("c1", desk.client, desk.scope, workspaceId = "w1"); s.load()
        assertFalse(s.addEmail("x@y.co"))
        assertEquals("Check the fields and try again.", s.state.value.notice)
        assertFalse(s.uploadAvatar(jpeg))
        assertEquals("That image can't be used. Pick a PNG, JPEG, GIF or WebP image.", s.state.value.notice)
        assertFalse(s.addEmail("x@y.co"))
        assertEquals("the line is the old one again", "Check the fields and try again.", s.state.value.notice)
    }

    // Sec2: a store made for no workspace sends nothing, and never falls back to the open one.
    @Test fun aStoreMadeForNoWorkspaceSendsNoPhotoAnywhere() = runBlocking {
        routes()
        desk.on("PUT /v1/contacts/c1/avatar") { json(body = contactBody(null)) }
        desk.on("DELETE /v1/contacts/c1/avatar") { json(body = contactBody(null)) }
        val s = ContactDetailStore("c1", desk.client, desk.scope, workspaceId = null); s.load()
        assertFalse(s.uploadAvatar(jpeg)); assertFalse(s.removeAvatar())
        assertEquals("That workspace isn't open any more. Nothing was changed.", s.state.value.notice)
        assertTrue(desk.requests("PUT /v1/contacts/c1/avatar").isEmpty() && desk.requests("DELETE /v1/contacts/c1/avatar").isEmpty())
    }

    @Test fun aPictureThatComesBackAfterASwitchIsDropped() {
        val asked = PhotoTarget("a1", "w1", "contact:c1")
        assertTrue(asked.stillOpen("a1", "w1"))
        assertFalse("another workspace", asked.stillOpen("a1", "w2"))
        assertFalse("another account", asked.stillOpen("a2", "w1"))
        assertFalse("none open", asked.stillOpen(null, null))
        assertFalse("asked in none", PhotoTarget(null, null, "x").stillOpen(null, null))
        assertFalse("asked with no workspace", PhotoTarget("a1", null, "x").stillOpen("a1", null))
    }
}
