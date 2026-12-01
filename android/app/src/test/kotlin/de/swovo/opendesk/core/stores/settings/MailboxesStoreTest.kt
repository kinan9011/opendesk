package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.channels.MailboxesStore
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C1: the mailboxes of the workspace on the model server (`ChannelsServer`, from `internal/email/api_mailboxes.go`). */
class MailboxesStoreTest : ChannelRig() {
    private fun store() = MailboxesStore(desk.client, bound, gate(), stepUp, scope).also { runBlocking { it.load() } }
    private fun MailboxesStore.name(id: String) = list.state.value.items.first { it["id"]!!.jsonPrimitive.content == id }["name"]!!.jsonPrimitive.content
    private fun body(prefix: String) = server.bodyOf(prefix)

    @Test fun readsEveryPageOfMailboxes() = runBlocking {
        for (i in 1..120) server.seedMailbox("m$i", "Box $i")
        val s = store()
        assertEquals(120, s.list.state.value.items.size)
        assertEquals(listOf("100", "100"), desk.requests("GET /v1/mailboxes").map { it.url.queryParameter("limit") })
    }

    @Test fun brandsAreReadForTheBrandPicker() = runBlocking {
        server.seedMailbox("m1", "Support")
        assertEquals(listOf("b1" to "Acme"), store().brands.value.items)
    }

    @Test fun renameSendsOnlyName() = runBlocking {
        server.seedMailbox("m1", "Support")
        val s = store()
        assertNull(s.list.change("m1", mapOf("name" to FieldValue.Text(" Billing "))))
        assertEquals(buildJsonObject { put("name", "Billing") }, body("PATCH m1"))
        assertEquals("Billing", s.name("m1"))
    }

    @Test fun aNameTheServerWouldRefuseSendsNothing() = runBlocking {
        server.seedMailbox("m1", "Support")
        val s = store()
        for (bad in listOf("a<b>", "visit acme.com", "", "x".repeat(65), "---")) {
            assertNotNull(bad, s.list.change("m1", mapOf("name" to FieldValue.Text(bad))))
        }
        assertTrue(desk.requests("PATCH /v1/mailboxes/m1").isEmpty())
    }

    @Test fun clearingTheTeamSendsAnEmptyStringNotNull() = runBlocking {
        server.seedMailbox("m1", "Support", team = "team1")
        val s = store()
        assertNull(s.list.change("m1", mapOf("team_id" to FieldValue.Pick(null))))
        assertEquals(buildJsonObject { put("team_id", "") }, body("PATCH m1"))
        assertEquals(kotlinx.serialization.json.JsonNull, server.mailboxes["m1"]!!["team_id"])
    }

    @Test fun changingTheBrandSendsOnlyBrandId() = runBlocking {
        server.seedMailbox("m1", "Support"); server.brands["b2"] = "Other"
        val s = store()
        assertNull(s.list.change("m1", mapOf("brand_id" to FieldValue.Pick("b2"))))
        assertEquals(buildJsonObject { put("brand_id", "b2") }, body("PATCH m1"))
    }

    @Test fun aFormatWithAnUnknownVariableIsRefusedBeforeAnythingIsSent() = runBlocking {
        server.seedMailbox("m1", "Support")
        val s = store()
        assertNotNull(s.list.change("m1", mapOf("from_name_format" to FieldValue.Text("{agent} of {workspace}"))))
        assertNotNull(s.list.change("m1", mapOf("from_name_format" to FieldValue.Text("a<b"))))
        assertTrue(desk.requests("PATCH /v1/mailboxes/m1").isEmpty())
    }

    @Test fun anEmptyFormatSendsTheResetValue() = runBlocking {
        server.seedMailbox("m1", "Support")
        val s = store()
        assertNull(s.list.change("m1", mapOf("from_name_format" to FieldValue.Text("{agent}"))))
        assertNull(s.list.change("m1", mapOf("from_name_format" to FieldValue.Text(""))))
        assertEquals(buildJsonObject { put("from_name_format", "") }, body("PATCH m1"))
        assertEquals("{agent} at {mailbox}", server.mailboxes["m1"]!!["from_name_format"]!!.jsonPrimitive.content)
    }

    @Test fun reenablingAnErroredMailboxSendsActiveOnly() = runBlocking {
        server.seedMailbox("m1", "Support", status = "error")
        val s = store()
        assertNull(s.list.change("m1", mapOf("status" to FieldValue.Pick("active"))))
        assertEquals(buildJsonObject { put("status", "active") }, body("PATCH m1"))
    }

    @Test fun statusErrorIsShownNeverSent() = runBlocking {
        server.seedMailbox("m1", "Support", status = "error")
        val s = store()
        assertNotNull(s.list.change("m1", mapOf("status" to FieldValue.Pick("error"))))
        assertTrue(desk.requests("PATCH /v1/mailboxes/m1").isEmpty())
    }

    @Test fun serverSettingsSendOnlyTouchedConfigKeysUnderConfigWithVerify() = runBlocking {
        server.seedMailbox("m1", "Support", inbound = "imap", imapPassword = "pw1")
        val s = store()
        assertNull(s.list.change("m1", mapOf("config.imap_port" to FieldValue.Whole(143), "config.imap_host" to FieldValue.Text("imap.acme.com"))))
        assertEquals(Json.parseToJsonElement("""{"config":{"imap_port":143},"verify":true}""").jsonObject, body("PATCH m1"))
    }

    @Test fun aPasswordIsWriteOnlyAndNeverEchoedBackIntoTheStore() = runBlocking {
        server.seedMailbox("m1", "Support", inbound = "imap", imapPassword = "old-secret")
        val s = store()
        assertNull(s.list.change("m1", mapOf("password" to FieldValue.Text("new secret 1"))))
        assertEquals(Json.parseToJsonElement("""{"password":"new secret 1","verify":true}""").jsonObject, body("PATCH m1"))
        assertEquals("new secret 1", server.secrets["m1"]!!.first)
        val everythingTheStoreHolds = s.list.state.value.toString() + s.list.state.value.items.joinToString() + s.toString()
        assertFalse(everythingTheStoreHolds.contains("new secret 1") || everythingTheStoreHolds.contains("old-secret"))
        assertFalse("no key is ever read back", s.list.state.value.items.any { it.containsKey("password") || it.containsKey("smtp_password") })
    }

    @Test fun anUntouchedOrEmptiedPasswordIsNeverSent() = runBlocking {
        server.seedMailbox("m1", "Support", inbound = "imap", imapPassword = "pw1")
        val s = store()
        // A cleared box is "" and a blank password would clear the stored one: it is never sent, with or without another change.
        assertNull(s.list.change("m1", mapOf("password" to FieldValue.Text(""), "smtp_password" to FieldValue.Text(""))))
        assertTrue(desk.requests("PATCH /v1/mailboxes/m1").isEmpty())
        assertNull(s.list.change("m1", mapOf("name" to FieldValue.Text("Billing"), "password" to FieldValue.Text(""))))
        assertEquals(buildJsonObject { put("name", "Billing") }, body("PATCH m1"))
        assertEquals("pw1", server.secrets["m1"]!!.first)
    }

    @Test fun aRenameCarriesNoVerifyAndNoCredentials() = runBlocking {
        server.seedMailbox("m1", "Support", inbound = "imap", imapPassword = "pw1")
        val s = store()
        s.list.change("m1", mapOf("name" to FieldValue.Text("Other")))
        assertEquals(setOf("name"), body("PATCH m1").keys)
    }

    @Test fun aRefusedVerifyChangesNothingAndShowsTheServersFixedLine() = runBlocking {
        server.seedMailbox("m1", "Support", inbound = "imap", imapPassword = "pw1")
        server.verifyFails = true
        val s = store()
        val line = s.list.change("m1", mapOf("password" to FieldValue.Text("wrong")))
        assertNotNull(line)
        assertEquals("pw1", server.secrets["m1"]!!.first)
        assertTrue(server.wrote("PATCH").isEmpty())
    }

    @Test fun aDeniedSignInKeepsTheOldCredential() = runBlocking {
        server.seedMailbox("m1", "Support", inbound = "imap", imapPassword = "pw1")
        val s = store()
        server.failNext = 403 to "reauth_required"
        val call = async { s.list.change("m1", mapOf("password" to FieldValue.Text("new"))) }
        asked()
        accounts.dismissReauth()
        assertNotNull(call.await())
        assertEquals("pw1", server.secrets["m1"]!!.first)
    }

    @Test fun signatureAndAutoReplyAreNeverSent() = runBlocking {
        server.seedMailbox("m1", "Support")
        val s = store()
        assertNull(s.list.change("m1", mapOf("signature_html" to FieldValue.Text("<p>x</p>"), "auto_reply_html" to FieldValue.Text("<p>y</p>"), "auto_reply_enabled" to FieldValue.Flag(true))))
        assertTrue(desk.requests("PATCH /v1/mailboxes/m1").isEmpty())
    }

    @Test fun testShowsFixedLinesNeverTheServersFreeText() = runBlocking {
        server.seedMailbox("m1", "Support")
        server.testAnswer = Json.parseToJsonElement("""{"inbound":{"ok":false,"error":"<script>evil","detail":"220 secret-host.internal ready"},"outbound":{"ok":true,"error":""},"cause":{"code":"auth","title":"The server refused the password","fix":"Check the password and try again.","retryable":true}}""").jsonObject
        val s = store()
        assertNull(s.check("m1"))
        val shown = s.check.value
        assertEquals("m1", shown.id)
        val text = shown.lines.joinToString("\n")
        assertTrue(text.contains("Receiving") && text.contains("Sending"))
        assertTrue(text.contains("The server refused the password"))
        assertFalse(text.contains("evil") || text.contains("secret-host"))
    }

    @Test fun aTestOfOneRowIsBoundToThatRow() = runBlocking {
        server.seedMailbox("m1", "A"); server.seedMailbox("m2", "B")
        val s = store()
        s.check("m1")
        assertEquals("m1", s.check.value.id)
        s.check("m2")
        assertEquals("m2", s.check.value.id)
        assertNotEquals("each test is its own run", 0, s.check.value.generation)
    }

    @Test fun usageIsCountedAndAFailedCountIsNullNotZero() = runBlocking {
        server.seedMailbox("m1", "A")
        val s = store()
        assertEquals(3 to 1, s.usage("m1")?.let { it.tickets to it.open })
        server.failNext = 500 to "internal"
        assertNull("it could not be counted: that is not none", s.usage("m1"))
    }

    @Test fun aFailedDeleteLeavesTheRowAndSaysSo() = runBlocking {
        server.seedMailbox("m1", "A")
        val s = store()
        server.failNext = 500 to "internal"
        assertNotNull(s.list.delete("m1"))
        assertEquals(listOf("m1"), s.list.state.value.items.map { it["id"]!!.jsonPrimitive.content })
        assertNull(s.list.delete("m1"))
        assertTrue(s.list.state.value.items.isEmpty())
    }

    @Test fun aGoneMailboxLeavesTheListAndClosesTheForm() = runBlocking {
        server.seedMailbox("m1", "A")
        val s = store()
        s.list.open("m1")
        server.mailboxes.remove("m1")
        assertEquals(SettingsText.GONE, s.list.change("m1", mapOf("name" to FieldValue.Text("B"))))
        assertTrue(s.list.state.value.items.isEmpty())
        assertNull(s.list.state.value.open)
    }

    @Test fun aViewerReadIsRefusedAndShownAsAnError() = runBlocking {
        server.seedMailbox("m1", "A")
        server.role = "viewer"; role = Role.Viewer
        val s = store()
        assertNotNull(s.list.state.value.error)
        assertTrue(s.list.state.value.items.isEmpty())
        assertFalse(s.list.canWrite())
    }

    @Test fun anAgentReadsButHasNoControls() = runBlocking {
        server.seedMailbox("m1", "A")
        server.role = "agent"; role = Role.Agent
        val s = store()
        assertEquals(1, s.list.state.value.items.size)
        assertFalse("the server hides the connection settings from an agent", s.list.state.value.items.single().containsKey("config"))
        assertEquals(RefusalText.Write, s.list.change("m1", mapOf("name" to FieldValue.Text("B"))))
        assertTrue(desk.requests("PATCH /v1/mailboxes/m1").isEmpty())
    }

    @Test fun aRealtimeEventReloadsTheList() = runBlocking {
        server.seedMailbox("m1", "A")
        val s = store()
        server.mailboxes["m1"] = JsonObject(server.mailboxes["m1"]!! + ("name" to JsonPrimitive("Renamed elsewhere")))
        server.mailboxes["m2"] = server.mailboxes["m1"]!!.let { JsonObject(it + ("id" to JsonPrimitive("m2"))) }
        s.handle(Desk.event("mailbox.updated"))
        desk.await { s.list.state.value.items.size == 2 }
        assertEquals("Renamed elsewhere", s.name("m1"))
        server.mailboxes.remove("m2")
        s.handle(RealtimeUpdate.Resync)
        desk.await { s.list.state.value.items.size == 1 }
    }

    @Test fun aSwitchOfWorkspaceDropsTheOpenFormAndSendsNothing() = runBlocking {
        server.seedMailbox("m1", "A")
        val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.list.change("m1", mapOf("name" to FieldValue.Text("B"))))
        assertTrue(desk.requests("PATCH /v1/mailboxes/m1").isEmpty())
    }

    // ---- N3: a connection test describes the settings from before a save ----
    @Test fun aTestResultIsClearedWhenItsMailboxIsSaved() = runBlocking {
        server.seedMailbox("m1", "A"); server.seedMailbox("m2", "B")
        val s = store()
        s.check("m1")
        assertEquals("m1", s.check.value.id)
        assertNull(s.list.change("m2", mapOf("name" to FieldValue.Text("B2"))))
        assertEquals("another mailbox's save leaves it", "m1", s.check.value.id)
        assertNull(s.list.change("m1", mapOf("name" to FieldValue.Text("A2"))))
        assertNull("what it said was about the settings from before", s.check.value.id)
    }
}
