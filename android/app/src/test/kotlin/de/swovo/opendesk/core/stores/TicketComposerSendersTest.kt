package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.MailAccount
import de.swovo.opendesk.core.model.MessageFromAccount
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TicketComposerSendersTest {
    private val desk = Desk()
    private lateinit var store: TicketStore
    private val ada = UserRef("me", "Ada")

    private val accounts = """[
      {"id":"a1","email":"me@acme.com","visibility":"private","identities":[{"email":"me@acme.com","can_send":true,"from_name":"Ada"},{"email":"boss@acme.com","can_send":false}]},
      {"id":"a2","email":"team@other.org","visibility":"shared"},
      {"id":"a3","email":"old@acme.com","visibility":"private","reconnect":true}]"""

    @Before fun setUp() {
        desk.on("GET /v1/tickets/t1") { json(body = Desk.ticketJson("t1")) }
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[]}""") }
        desk.on("GET /v1/collab/accounts") { json(body = accounts) }
        desk.on("POST /v1/tickets/t1/messages") { json(body = """{"id":"m9","kind":"reply","direction":"outbound","body_html":"<p>x</p>","created_at":"2026-01-01T10:00:00Z"}""") }
        store = TicketStore("t1", desk.client, desk.scope, { ada }); runBlocking { store.load() }
    }
    @After fun tearDown() = desk.close()

    private fun address(rule: String?) = ApiJson.decodeFromString(ReplyAddress.serializer(), """{"id":"mb","email":"help@acme.com","aliases":["support@alias.io"]${rule?.let { ""","personal_replies":{"accounts":"$it"}""" } ?: ""}}""")

    @Test fun noPersonalSendersWithoutCollab() = runBlocking {
        store.loadMailAccounts(collabOn = false)
        assertTrue(store.personalSenders(address(null)).isEmpty()); assertEquals(0, desk.requests("GET /v1/collab/accounts").size)
    }

    @Test fun anyRuleOffersEveryAddressThatCanSendAndNeedsNoReconnect() = runBlocking {
        store.loadMailAccounts(collabOn = true)
        assertEquals(listOf("me@acme.com", "team@other.org"), store.personalSenders(address(null)).map { it.email })
    }

    @Test fun sharedRuleNeverOffersSomeonesPrivateMail() = runBlocking {
        store.loadMailAccounts(true); assertEquals(listOf("team@other.org"), store.personalSenders(address("shared")).map { it.email })
    }

    @Test fun domainRuleKeepsToTheMailboxAndAliasDomains() = runBlocking {
        store.loadMailAccounts(true); assertEquals(listOf("me@acme.com"), store.personalSenders(address("domain")).map { it.email })
    }

    @Test fun aRefusedAccountListLeavesNoSenders() = runBlocking {
        desk.on("GET /v1/collab/accounts") { json(403, """{"code":"feature_disabled"}""") }
        store.loadMailAccounts(true); assertTrue(store.personalSenders(null).isEmpty())
    }

    @Test fun theReplyNamesFromAccountAndNotTheMailbox() = runBlocking {
        store.loadMailAccounts(true)
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setMailbox("mb"); composer.setFromAccount(MessageFromAccount("a1", "me@acme.com")); composer.edit("hello")
        val out = composer.outgoing()!!
        assertEquals("a1", out.fromAccount!!.accountId); assertNull(out.mailboxId)
        assertTrue(composer.send())
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body.contains(""""from_account":{"account_id":"a1","email":"me@acme.com"}""")); assertFalse(body.contains("mailbox_id"))
        assertNull("the choice is for one reply", composer.state.value.fromAccount)
    }

    @Test fun anAliasPickIsSentAsFromAliasAndIsForOneReply() = runBlocking {
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setFrom(null, "support@alias.io"); composer.edit("hello")
        assertEquals("support@alias.io", composer.outgoing()!!.fromAlias)
        assertTrue(composer.send())
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        assertTrue(desk.requests("POST /v1/tickets/t1/messages").single().bodyText.contains(""""from_alias":"support@alias.io""""))
        assertNull(composer.state.value.fromAlias); assertNull(composer.state.value.mailboxId)
    }

    @Test fun anotherMailboxIsSentWithoutAnAliasAndAPersonalAddressDropsTheAlias() = runBlocking {
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setFrom("mb2", null); composer.edit("hello")
        assertEquals("mb2", composer.outgoing()!!.mailboxId); assertNull(composer.outgoing()!!.fromAlias)
        composer.setFrom(null, "support@alias.io"); composer.setFromAccount(MessageFromAccount("a1", "me@acme.com"))
        assertNull(composer.state.value.fromAlias); assertNull(composer.outgoing()!!.fromAlias)
        composer.setFrom(null, "support@alias.io")
        assertNull("an alias pick replaces a personal address", composer.state.value.fromAccount)
    }

    @Test fun aNoteNeverGoesFromAnAlias() = runBlocking {
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setFrom(null, "support@alias.io"); composer.setKind(MessageKind.Note); composer.edit("internal")
        assertNull(composer.outgoing()!!.fromAlias)
    }

    @Test fun aNoteNeverGoesFromAPersonalAddress() = runBlocking {
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setFromAccount(MessageFromAccount("a1", "me@acme.com")); composer.setKind(MessageKind.Note); composer.edit("internal")
        assertNull(composer.outgoing()!!.fromAccount)
    }

    // MARK: The signature follows the From choice

    private fun sender(account: String, email: String): PersonalSender {
        val a = ApiJson.decodeFromString(
            MailAccount.serializer(),
            """{"id":"a1","email":"me@acme.com","signature_html":"<p>Account sig</p>","identities":[{"email":"me@acme.com","can_send":true,"signature_html":"<p>Ada</p><p>Support</p>"},{"email":"boss@acme.com","can_send":true}]}""",
        )
        return PersonalSender(a, email, account)
    }

    @Test fun aTeamAddressUsesTheSignatureTheServerResolvedAsText() {
        val team = ApiJson.decodeFromString(de.swovo.opendesk.core.model.TicketVariables.serializer(), """{"values":{},"signature_html":"<p>Acme support</p><p>acme.com</p>"}""")
        assertEquals("Acme support\nacme.com", replySignature(team, null))
        assertEquals("", replySignature(null, null))
    }

    @Test fun aPersonalAddressUsesItsOwnIdentitysSignatureInsteadOfTheTeams() {
        val team = ApiJson.decodeFromString(de.swovo.opendesk.core.model.TicketVariables.serializer(), """{"signature_html":"<p>Acme support</p>"}""")
        assertEquals("Ada\nSupport", replySignature(team, sender("Ada", "me@acme.com")))
    }

    @Test fun anIdentityWithoutASignatureFallsBackToTheAccountsAndChangingTheChoiceChangesTheText() {
        val team = ApiJson.decodeFromString(de.swovo.opendesk.core.model.TicketVariables.serializer(), """{"signature_html":"<p>Acme support</p>"}""")
        assertEquals("Account sig", replySignature(team, sender("Ada", "boss@acme.com")))
        assertEquals("Acme support", replySignature(team, null))
    }

    @Test fun theSignatureTextNeverCarriesMarkup() {
        val team = ApiJson.decodeFromString(de.swovo.opendesk.core.model.TicketVariables.serializer(), """{"signature_html":"<p>Hi <b>there</b></p><script>alert(1)</script>"}""")
        assertFalse("<" in replySignature(team, null))
    }
}

object FakeSealed {
    fun make(desk: Desk): de.swovo.opendesk.core.storage.SealedStore {
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val file = java.io.File.createTempFile("vault", ".preferences_pb").also { it.delete(); it.deleteOnExit() }
        return de.swovo.opendesk.core.storage.SealedStore(androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = desk.scope, produceFile = { file }), de.swovo.opendesk.core.security.AesGcmBox { key })
    }
}
