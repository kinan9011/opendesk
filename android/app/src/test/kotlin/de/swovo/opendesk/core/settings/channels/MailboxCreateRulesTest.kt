package de.swovo.opendesk.core.settings.channels

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of a new mailbox, mirrored from `internal/email/api_mailboxes.go` 1064-1260 and `netguard.go` 68 (the model server has its own port of them). */
class MailboxCreateRulesTest {
    private val options = ConnectOptions(forwarding = true, forwardingDomain = "in.opendesk.test", imap = true, systemSend = true)
    private fun fwd() = MailboxDraft(name = "Support", address = "help@acme.test", receive = Receive.Forwarding, send = Send.System)
    private fun imap() = MailboxDraft(name = "Sales", address = "sales@acme.test", receive = Receive.Imap, imap = Endpoint("imap.acme.test", "tls", "993", ""), send = Send.Smtp, smtp = Endpoint("smtp.acme.test", "tls", "465", ""))
    private fun problem(d: MailboxDraft, o: ConnectOptions = options, imapPw: String = "", smtpPw: String = "") = MailboxCreateRules.problem(d, o, imapPw, smtpPw)

    @Test fun addressRuleMirrorsValidAddress() {
        assertNull(MailboxCreateRules.addressProblem("Help@Acme.Test", ""))
        for (bad in listOf("", "no-at", "a@b", "a@@b.co", "@b.co", "a@b.co.", "a@.b.co", "a b@c.co", "a<b>@c.co", "a\"b@c.co", "a@b..co", "x".repeat(250) + "@b.co")) assertNotNull(bad, MailboxCreateRules.addressProblem(bad, ""))
    }

    @Test fun anAddressOnTheForwardingDomainIsRefused() {
        assertNotNull(MailboxCreateRules.addressProblem("help@in.opendesk.test", "in.opendesk.test")); assertNotNull(MailboxCreateRules.addressProblem("help@IN.OpenDesk.Test", "in.opendesk.test"))
        assertNull(MailboxCreateRules.addressProblem("help@acme.test", "in.opendesk.test"))
    }

    @Test fun hostRuleMirrorsValidHost() {
        assertNull(MailboxCreateRules.hostProblem("IMAP", "IMAP.Example.com."))
        for (bad in listOf("", "host name", "imap.example.com:993", "user@imap.example.com", "imap.example.com/x", "[::1]", "x".repeat(254))) assertNotNull(bad, MailboxCreateRules.hostProblem("IMAP", bad))
    }

    @Test fun aPrivateLiteralHostIsRefused() {
        for (bad in listOf("localhost", "mail.localhost", "mail.local", "db.internal", "127.0.0.1", "10.0.0.5", "192.168.1.9", "172.16.0.1", "172.31.255.255", "169.254.1.1", "100.64.0.1", "0.0.0.0", "224.0.0.1"))
            assertEquals(bad, "The IMAP server must be a public address.", MailboxCreateRules.hostProblem("IMAP", bad))
        assertNull("a public literal is allowed", MailboxCreateRules.hostProblem("IMAP", "93.184.216.34")); assertNull(MailboxCreateRules.hostProblem("IMAP", "172.32.0.1"))
    }

    @Test fun presetsGiveExplicitPortAndTls() {
        assertEquals(993, MailboxCreateRules.defaultPort(true, "tls")); assertEquals(143, MailboxCreateRules.defaultPort(true, "starttls"))
        assertEquals(465, MailboxCreateRules.defaultPort(false, "tls")); assertEquals(587, MailboxCreateRules.defaultPort(false, "starttls"))
        val b = Json.parseToJsonElement(MailboxCreateRules.body(imap(), "pw", "").toString()).jsonObject["config"]!!.jsonObject
        assertEquals("993", b["imap_port"]!!.jsonPrimitive.content); assertEquals("tls", b["imap_tls"]!!.jsonPrimitive.content); assertEquals("465", b["smtp_port"]!!.jsonPrimitive.content)
        assertNotNull("a port out of range", problem(imap().copy(imap = imap().imap.copy(port = "70000")), imapPw = "pw", smtpPw = "pw"))
        assertNotNull(problem(imap().copy(imap = imap().imap.copy(port = "")), imapPw = "pw"))
        assertNotNull("TLS none is never offered", problem(imap().copy(imap = imap().imap.copy(security = "none")), imapPw = "pw"))
    }

    @Test fun usernameDefaultsToTheAddressAndIsSentExplicit() {
        val body = MailboxCreateRules.body(imap(), "pw", "")
        assertEquals("sales@acme.test", body["config"]!!.jsonObject["imap_username"]!!.jsonPrimitive.content)
        assertEquals("sales@acme.test", body["config"]!!.jsonObject["smtp_username"]!!.jsonPrimitive.content)
        assertEquals("relay", MailboxCreateRules.body(imap().copy(smtp = imap().smtp.copy(username = " relay ")), "pw", "")["config"]!!.jsonObject["smtp_username"]!!.jsonPrimitive.content)
    }

    @Test fun smtpPasswordFallsBackLikeGo() {
        assertNull("the one password serves both", problem(imap().copy(samePassword = true), imapPw = "pw"))
        assertEquals("Enter the SMTP password.", problem(imap().copy(samePassword = false), imapPw = "pw"))
        assertNull(problem(imap().copy(samePassword = false), imapPw = "pw", smtpPw = "other"))
        assertEquals("Enter the SMTP password.", problem(fwd().copy(send = Send.Smtp, smtp = Endpoint("smtp.acme.test", "tls", "465", ""))))
        assertEquals("Enter the IMAP password.", problem(imap(), imapPw = "   "))
        assertNull("a mailbox that sends through opendesk needs no SMTP password", problem(imap().copy(send = Send.System), imapPw = "pw"))
    }

    @Test fun systemOutSendsNoSmtpKeysAndForwardingInSendsNoImapKeys() {
        val sys = MailboxCreateRules.body(imap().copy(send = Send.System), "pw", "")
        assertNull(sys["config"]!!.jsonObject["smtp_host"]); assertEquals("system", sys["outbound_kind"]!!.jsonPrimitive.content); assertNull(sys["smtp_password"])
        val f = MailboxCreateRules.body(fwd(), "", "")
        assertNull("no config at all when nothing needs a server", f["config"]); assertNull(f["password"]); assertEquals("forwarding", f["inbound_kind"]!!.jsonPrimitive.content)
    }

    @Test fun nameAndSenderNameLimits() {
        assertNull(problem(fwd().copy(name = "n".repeat(64)))); assertNotNull(problem(fwd().copy(name = "n".repeat(65)))); assertNotNull(problem(fwd().copy(name = "  ")))
        assertNotNull("a name with a link", problem(fwd().copy(name = "see https://x.co")))
        assertNull(problem(fwd().copy(senderName = ""))); assertNotNull(problem(fwd().copy(senderName = "s".repeat(65))))
        assertNull("64 letters of two bytes each are 64 characters", problem(fwd().copy(name = "é".repeat(64))))
    }

    @Test fun whatIsOffIsRefused() {
        assertNotNull(problem(imap(), options.copy(imap = false), imapPw = "pw")); assertNotNull(problem(fwd(), options.copy(systemSend = false))); assertNotNull(problem(fwd(), options.copy(forwarding = false)))
        assertTrue(options.canReceive); assertTrue(!ConnectOptions(false, "", false, true).canReceive)
    }

    @Test fun theConnectOptionsAreReadByTheirGoKeys() {
        val o = ConnectOptions.parse(Json.parseToJsonElement("""{"forwarding":{"enabled":true,"domain":"In.OpenDesk.Test"},"mailbox_imap":true,"instance_imap":false,"system_send":true,"system_sender":"x@y.z"}""").jsonObject)
        assertEquals(ConnectOptions(true, "in.opendesk.test", true, true), o)
        assertEquals("a missing key is off, never on", ConnectOptions(false, "", false, false), ConnectOptions.parse(Json.parseToJsonElement("{}").jsonObject))
    }

    @Test fun verifyIsAlwaysInTheBody() {
        assertEquals("true", MailboxCreateRules.body(fwd(), "", "")["verify"]!!.jsonPrimitive.content)
        assertEquals("true", MailboxCreateRules.body(imap(), "pw", "")["verify"]!!.jsonPrimitive.content)
    }
}
