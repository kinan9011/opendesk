package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.channels.Endpoint
import de.swovo.opendesk.core.settings.channels.MailboxCreateRules
import de.swovo.opendesk.core.settings.channels.MailboxDraft
import de.swovo.opendesk.core.settings.channels.Receive
import de.swovo.opendesk.core.settings.channels.Send
import de.swovo.opendesk.core.stores.settings.channels.MailboxCreateStore
import de.swovo.opendesk.core.stores.settings.channels.MailboxCreateText
import de.swovo.opendesk.core.stores.settings.channels.MailboxesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A new mailbox on the model server (`MailboxCreateServer`, from `internal/email/api_mailboxes.go`, `connect.go` and `access.go`). */
class MailboxCreateStoreTest : ChannelRig() {
    private val mc = MailboxCreateServer(desk, server)
    private val io = CoroutineScope(Dispatchers.IO)
    private fun mailboxes() = MailboxesStore(desk.client, bound, gate(), stepUp, scope)
    private fun ready(): MailboxCreateStore { val m = mailboxes(); runBlocking { m.load() }; return m.create.also { runBlocking { it.loadOptions() } } }
    private fun fwdSystem() = MailboxDraft(name = "Support", address = "Help@Acme.Test", receive = Receive.Forwarding, send = Send.System)
    private fun imapSmtp() = MailboxDraft(
        name = "Sales", address = "sales@acme.test", senderName = "Acme Sales", receive = Receive.Imap, imap = Endpoint("IMAP.Acme.Test.", "tls", "993", ""), send = Send.Smtp, smtp = Endpoint("smtp.acme.test", "starttls", "587", "relay"), samePassword = true,
    )
    private fun pw(imap: String = "", smtp: String = "") = mutableMapOf("imap" to imap, "smtp" to smtp)
    private fun body() = mc.bodies.last()

    @Test fun goldenCreateForwardingPlusSystem() = runBlocking {
        val s = ready()
        assertNull(s.submit(fwdSystem(), pw()))
        assertEquals("""{"name":"Support","email":"help@acme.test","inbound_kind":"forwarding","outbound_kind":"system","verify":true}""", body().toString())
        val made = s.state.value.created!!
        assertEquals("Support", made.name); assertTrue("the forwarding address is shown", made.forwardingAddress.endsWith("@in.opendesk.test"))
    }

    @Test fun goldenCreateImapPlusSmtp() = runBlocking {
        val s = ready()
        assertNull(s.submit(imapSmtp(), pw(imap = "pw-imap")))
        assertEquals(
            """{"name":"Sales","email":"sales@acme.test","display_name":"Acme Sales","inbound_kind":"imap","outbound_kind":"smtp","config":{"imap_host":"imap.acme.test","imap_port":993,"imap_tls":"tls","imap_username":"sales@acme.test","smtp_host":"smtp.acme.test","smtp_port":587,"smtp_tls":"starttls","smtp_username":"relay"},"password":"pw-imap","verify":true}""",
            body().toString(),
        )
        assertNull("the one password serves both, so no smtp_password is sent", body()["smtp_password"])
    }

    @Test fun goldenCreateImapPlusSmtpOwnPassword() = runBlocking {
        val s = ready()
        assertNull(s.submit(imapSmtp().copy(samePassword = false), pw(imap = "pw-imap", smtp = "pw-smtp")))
        assertEquals("pw-smtp", body()["smtp_password"]!!.jsonPrimitive.content)
        assertEquals("pw-imap", body()["password"]!!.jsonPrimitive.content)
    }

    @Test fun forwardingInWithSmtpOutSendsOnlyTheSmtpPassword() = runBlocking {
        val s = ready()
        assertNull(s.submit(MailboxDraft(name = "Help", address = "help@acme.test", receive = Receive.Forwarding, send = Send.Smtp, smtp = Endpoint("smtp.acme.test", "tls", "465", "")), pw(smtp = "pw-smtp")))
        assertNull(body()["password"]); assertEquals("pw-smtp", body()["smtp_password"]!!.jsonPrimitive.content)
        assertEquals("the sign-in name is explicit: the address", "help@acme.test", body()["config"]!!.jsonObject["smtp_username"]!!.jsonPrimitive.content)
        assertNull("no IMAP key for a mailbox that receives by forwarding", body()["config"]!!.jsonObject["imap_host"])
    }

    @Test fun verifyIsAlwaysTrueAndATeamAndABrandAreSentOnlyWhenChosen() = runBlocking {
        val s = ready()
        assertNull(s.submit(fwdSystem().copy(teamId = "t1", brandId = "b1"), pw()))
        assertEquals("true", body()["verify"]!!.jsonPrimitive.content); assertEquals("t1", body()["team_id"]!!.jsonPrimitive.content); assertEquals("b1", body()["brand_id"]!!.jsonPrimitive.content)
        assertNull(s.submit(fwdSystem().copy(address = "two@acme.test"), pw()))
        assertNull(body()["team_id"]); assertNull(body()["brand_id"])
    }

    @Test fun theOfferedKindsFollowConnectOptions() = runBlocking {
        mc.imapAllowed = false; mc.systemSend = false; mc.forwardingEnabled = true
        val s = ready()
        val o = s.state.value.options!!
        assertTrue(o.forwarding); assertFalse(o.imap); assertFalse(o.systemSend)
        assertEquals("Receiving over IMAP is off on this server. Forward the address to opendesk instead.", s.submit(imapSmtp(), pw(imap = "x")))
        assertEquals("Sending through opendesk is off on this server.", s.submit(fwdSystem(), pw()))
        assertTrue("nothing left the phone", mc.bodies.isEmpty() && desk.requests("POST /v1/mailboxes").isEmpty())
    }

    @Test fun aFailedOptionsReadIsAnErrorNotOff() = runBlocking {
        mc.optionsFail = true
        val s = ready()
        assertTrue(s.state.value.loaded); assertEquals(MailboxCreateText.OPTIONS, s.state.value.error); assertNull(s.state.value.options)
        assertEquals(MailboxCreateText.OPTIONS, s.submit(fwdSystem(), pw()))
        assertTrue(desk.requests("POST /v1/mailboxes").isEmpty())
    }

    @Test fun imapOffAndSystemSendOffAreMappedByCode() = runBlocking {
        val s = ready()
        mc.imapAllowed = false; mc.systemSend = false // the server changed since the options were read: its own refusals, in the app's words
        assertEquals(MailboxCreateText.IMAP_OFF, s.submit(imapSmtp(), pw(imap = "x")))
        assertEquals(MailboxCreateText.SYSTEM_OFF, s.submit(fwdSystem(), pw()))
    }

    @Test fun aConnectionFailureKeepsNoPasswordAndSaysSo() = runBlocking {
        val s = ready()
        val typed = pw(imap = "wrong")
        assertEquals(MailboxCreateText.CONNECTION, s.submit(imapSmtp(), typed))
        assertTrue("the passwords were blanked before anything waited", typed.values.all { it.isEmpty() })
        assertTrue(mc.bodies.isEmpty() && server.mailboxes.isEmpty())
        assertFalse(s.state.value.toString().contains("wrong"))
    }

    @Test fun aConnectionFailureIsNeverRetriedSilently() = runBlocking {
        val s = ready()
        assertEquals(MailboxCreateText.CONNECTION, s.submit(imapSmtp(), pw(imap = "wrong")))
        assertEquals("one request per tap, nothing resent by the store", 1, desk.requests("POST /v1/mailboxes").size)
    }

    @Test fun aRetryAfterARefusalRunsAgain() = runBlocking {
        val s = ready()
        assertEquals(MailboxCreateText.CONNECTION, s.submit(imapSmtp(), pw(imap = "wrong")))
        assertNull(s.submit(imapSmtp(), pw(imap = "right")))
        assertEquals(2, desk.requests("POST /v1/mailboxes").size); assertEquals(1, server.mailboxes.size)
    }

    @Test fun aLostAnswerCreateIsReplayedNotRunTwice() = runBlocking {
        val s = ready()
        desk.loseAnswers.set(1)
        assertNull("the answer was lost, the keyed retry is replayed and the create worked", s.submit(fwdSystem(), pw()))
        assertEquals("the mailbox was made once", 1, server.mailboxes.size)
        assertTrue(desk.replayed.get() >= 1)
    }

    @Test fun thePlanLimitHasItsLine() = runBlocking {
        mc.planLimit = 0
        val s = ready()
        assertEquals(MailboxCreateText.PLAN, s.submit(fwdSystem(), pw()))
    }

    @Test fun aDuplicateAddressIsMapped() = runBlocking {
        val s = ready()
        assertNull(s.submit(fwdSystem(), pw()))
        assertEquals(MailboxCreateText.EXISTS, s.submit(fwdSystem().copy(name = "Other"), pw()))
    }

    @Test fun passwordsAreNeverInStateKeyOrErrors() = runBlocking {
        val s = ready()
        val line = s.submit(imapSmtp().copy(samePassword = false), pw(imap = "wrong", smtp = "S3CRET-smtp"))
        assertFalse(line!!.contains("S3CRET")); assertFalse(s.state.value.toString().contains("S3CRET")); assertFalse(s.state.value.toString().contains("wrong"))
        // The retry key object is a digest: nothing typed sits in any field of the store.
        val fields = s.javaClass.declaredFields.onEach { it.isAccessible = true }.map { it.get(s)?.toString().orEmpty() }
        assertTrue(fields.none { it.contains("S3CRET") || it.contains("wrong") })
        // The attempt key keeps the object it is given: that must be the digest, never the body that holds the passwords.
        val attempt = s.javaClass.getDeclaredField("createKey").also { it.isAccessible = true }.get(s)
        val kept = attempt.javaClass.getDeclaredField("body").also { it.isAccessible = true }.get(attempt)?.toString().orEmpty()
        assertTrue("the key holds a digest of the body", Regex("^[0-9a-f]{64}$").matches(kept)); assertFalse(kept.contains("S3CRET"))
        val keys = desk.requests("POST /v1/mailboxes").map { it.headers["Idempotency-Key"].orEmpty() }
        assertTrue("the key is not made from the body", keys.none { it.contains("S3CRET") || it.contains("sales@") })
    }

    @Test fun theKeyIsADigestOfTheBody() = runBlocking {
        val s = ready()
        assertEquals(MailboxCreateText.CONNECTION, s.submit(imapSmtp(), pw(imap = "wrong")))
        val key = desk.requests("POST /v1/mailboxes").single().headers["Idempotency-Key"]!!
        assertTrue("a UUID: the transport's or the attempt's key, never text of the body", Regex("^[0-9a-f-]{36}$").matches(key))
    }

    @Test fun aSecondTapWhileItRunsSendsNothing() = runBlocking {
        val s = ready()
        val arrived = CountDownLatch(1); val go = CountDownLatch(1)
        desk.on("POST /v1/mailboxes") { arrived.countDown(); go.await(5, TimeUnit.SECONDS); de.swovo.opendesk.core.net.json(500, "{}") }
        val first = io.async { s.submit(fwdSystem(), pw()) }
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        assertEquals(SettingsText.BUSY, s.submit(fwdSystem(), pw()))
        go.countDown(); first.await()
        assertEquals(1, desk.requests("POST /v1/mailboxes").size)
        assertFalse(s.state.value.busy)
    }

    @Test fun aStepUpAnswerIsHandledByTheOneCheck() = runBlocking {
        val s = ready()
        var asked = 0
        desk.on("POST /v1/mailboxes") { asked++; de.swovo.opendesk.core.net.json(403, """{"code":"reauth_required","detail":"Sign in again."}""") }
        val first = io.async { s.submit(fwdSystem(), pw()) }
        asked()
        accounts.dismissReauth()
        val line = first.await()
        assertNotNull("a cancelled sign-in check leaves the mailbox unmade", line)
        assertEquals(1, asked); assertTrue(server.mailboxes.isEmpty())
    }

    @Test fun anAnswerAfterAWorkspaceSwitchIsDropped() = runBlocking {
        val s = ready()
        workspace = null
        assertEquals(SettingsText.ENDED, s.submit(fwdSystem(), pw()))
        assertTrue(desk.requests("POST /v1/mailboxes").isEmpty() && s.state.value.created == null)
    }

    @Test fun theListGainsTheMailboxAndTheForwardingAddressIsShown() = runBlocking {
        val m = mailboxes(); m.load(); val s = m.create; s.loadOptions()
        assertNull(s.submit(fwdSystem(), pw()))
        assertEquals(listOf("Support"), m.list.state.value.items.map { it["name"]!!.jsonPrimitive.content }.filter { it == "Support" })
        s.dismissCreated(); assertNull(s.state.value.created)
    }

    @Test fun aRefusedWriteTakesTheControlsAway() = runBlocking {
        val s = ready()
        mc.failNext = 403 to "forbidden"
        assertNotNull(s.submit(fwdSystem(), pw()))
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.submit(fwdSystem(), pw()))
    }

    @Test fun aViewerOrAgentGetsNoForm() = runBlocking {
        role = Role.Agent; mc.role = "agent"
        val s = ready()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.submit(fwdSystem(), pw()))
        assertTrue(desk.requests("POST /v1/mailboxes").isEmpty())
    }

    @Test fun nothingIsAskedBeyondTheListedRoutes() = runBlocking {
        val s = ready()
        assertNull(s.submit(fwdSystem(), pw()))
        val paths = desk.requests.map { it.url.encodedPath }.toSet()
        assertTrue("only the mailbox routes, the options and the brand read: $paths", paths.all { it.startsWith("/v1/mailboxes") || it == "/v1/brands" })
    }

    @Test fun aSecondTapKeepsTheRunningMarkAndThePasswordsAreBlankWhileTheRequestIsInFlight() = runBlocking {
        val s = ready()
        val held = desk.hold("POST /v1/mailboxes") { de.swovo.opendesk.core.net.json(500, "{}") }
        val typed = pw(imap = "S3CRET-imap", smtp = "S3CRET-smtp")
        val first = io.async { s.submit(imapSmtp().copy(samePassword = false), typed) }
        held.awaitArrived()
        assertTrue("the typed passwords are blank while the POST is in flight", typed.values.all { it.isEmpty() })
        assertTrue(s.state.value.busy)
        assertEquals(SettingsText.BUSY, s.submit(fwdSystem(), pw()))
        assertTrue("the first request is still shown as running", s.state.value.busy)
        held.release(); first.await()
        assertFalse(s.state.value.busy)
    }

    @Test fun theCreatedNoteSaysOnlyWhatHappened() = runBlocking {
        val s = ready()
        assertNull(s.submit(fwdSystem(), pw()))
        val forward = s.state.value.created!!.note
        assertTrue(forward.contains("Forward")); assertFalse("nothing was signed in to", forward.contains("signed in", ignoreCase = true) || forward.contains("accepted the sign-in"))
        assertNull(s.submit(imapSmtp(), pw(imap = "pw-imap")))
        val servers = s.state.value.created!!.note
        assertTrue(servers.contains("IMAP server accepted the sign-in")); assertTrue(servers.contains("SMTP server accepted the sign-in"))
    }
}
