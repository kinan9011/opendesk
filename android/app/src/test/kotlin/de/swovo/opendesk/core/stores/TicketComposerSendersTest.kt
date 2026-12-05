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

    // MARK: The last personal From is the default

    private fun mine(id: String, from: String?, by: String = "me", deleted: Boolean = false, kind: String = "reply", thread: String? = null) =
        """{"id":"$id","kind":"$kind","direction":"outbound","author":{"type":"user","user":{"id":"$by","name":"x"}},"created_at":"2026-01-01T10:00:00Z"""" +
            (from?.let { ""","from_account":$it""" } ?: "") + (if (deleted) ""","deleted_at":"2026-01-02T10:00:00Z"""" else "") + (thread?.let { ""","thread_id":"$thread"""" } ?: "") + "}"

    private fun reload(vararg messages: String) {
        desk.on("GET /v1/tickets/t1/messages") { json(body = """{"data":[${messages.joinToString(",")}]}""") }
        runBlocking { store.load(); store.loadMailAccounts(true) }
    }

    private val a1 = """{"account_id":"a1","email":"me@acme.com","reply_to":"boss@acme.com"}"""
    private fun senders(rule: String? = null) = store.personalSenders(address(rule))

    @Test fun theLastPersonalFromIsTheDefaultAndGoesOutAsFromAccountWithItsReplyTo() = runBlocking {
        reload(mine("m1", a1))
        val default = store.defaultPersonalFrom("me", senders())
        assertEquals(MessageFromAccount("a1", "me@acme.com", "boss@acme.com"), default)
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setDefaultFrom(default); composer.edit("hello")
        assertEquals(default, composer.outgoing()!!.fromAccount); assertNull(composer.outgoing()!!.mailboxId)
        assertTrue(composer.send())
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        val body = desk.requests("POST /v1/tickets/t1/messages").single().bodyText
        assertTrue(body, body.contains(""""from_account":{"account_id":"a1","email":"me@acme.com","reply_to":"boss@acme.com"}""")); assertFalse(body.contains("mailbox_id"))
        assertEquals("the next reply starts from it again", default, composer.state.value.personalFrom)
    }

    @Test fun theLatestOfMyRepliesDecidesAndATeamReplyMeansNoDefault() = runBlocking {
        reload(mine("m1", a1), mine("m2", null))
        assertNull(store.defaultPersonalFrom("me", senders()))
        reload(mine("m1", null), mine("m2", """{"account_id":"a2","email":"team@other.org"}"""))
        assertEquals("a2", store.defaultPersonalFrom("me", senders())!!.accountId)
    }

    @Test fun anotherMembersReplyANoteASideThreadAndADeletedReplyAreNotMine() = runBlocking {
        reload(mine("m1", a1, by = "u2")); assertNull(store.defaultPersonalFrom("me", senders()))
        reload(mine("m1", a1, kind = "note")); assertNull(store.defaultPersonalFrom("me", senders()))
        reload(mine("m1", a1, thread = "th1")); assertNull(store.defaultPersonalFrom("me", senders()))
        reload(mine("m1", a1, deleted = true)); assertNull(store.defaultPersonalFrom("me", senders()))
        reload(mine("m1", a1), mine("m2", null, deleted = true)); assertEquals("a1", store.defaultPersonalFrom("me", senders())!!.accountId)
        assertNull(store.defaultPersonalFrom(null, senders()))
    }

    @Test fun theDefaultOnlyAppliesWhereThePersonalAddressMayStillBeUsed() = runBlocking {
        reload(mine("m1", a1))
        assertNull("outside the address's rule (shared accounts only)", store.defaultPersonalFrom("me", senders("shared")))
        reload(mine("m1", """{"account_id":"a3","email":"old@acme.com"}"""))
        assertNull("an account that needs reconnecting", store.defaultPersonalFrom("me", senders()))
        reload(mine("m1", """{"account_id":"a1","email":"boss@acme.com"}"""))
        assertNull("an identity that cannot send", store.defaultPersonalFrom("me", senders()))
        reload(mine("m1", a1))
        val box = address(null)
        assertNull("Collab replies off for the workspace", store.defaultPersonalFrom("me", store.personalSenders(box, false, true)))
        assertNull("not an email ticket with a customer address", store.defaultPersonalFrom("me", store.personalSenders(box, true, false)))
        assertNull("a viewer", store.defaultPersonalFrom("me", store.personalSenders(box, true, true, canWrite = false)))
        assertEquals("a1", store.defaultPersonalFrom("me", store.personalSenders(box, true, true))!!.accountId)
    }

    @Test fun aSentPersonalReplyIsInTheThreadWithItsAddressAtOnceSoTheDefaultHolds() = runBlocking {
        reload()
        store.enqueue(OutgoingMessage(MessageKind.Reply, "<p>x</p>", fromAccount = MessageFromAccount("a1", "me@acme.com", "boss@acme.com")), ada)
        assertEquals(MessageFromAccount("a1", "me@acme.com", "boss@acme.com"), store.defaultPersonalFrom("me", senders()))
    }

    @Test fun pickingATeamAddressOrAnAliasOverridesTheDefaultForThatReplyOnly() = runBlocking {
        val default = MessageFromAccount("a1", "me@acme.com")
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setDefaultFrom(default); composer.edit("hello")
        composer.setFromAccount(null)
        assertNull(composer.state.value.personalFrom); assertNull(composer.outgoing()!!.fromAccount)
        composer.setDefaultFrom(null); composer.setDefaultFrom(default); composer.setFromAccount(MessageFromAccount("a1", "me@acme.com"))
        composer.setFrom(null, "support@alias.io")
        assertNull("an alias pick is a team pick", composer.state.value.personalFrom); assertEquals("support@alias.io", composer.outgoing()!!.fromAlias)
        assertTrue(composer.send())
        assertEquals("a new reply starts from the default again", default, composer.state.value.personalFrom)
    }

    @Test fun aNoteIgnoresTheDefault() = runBlocking {
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setDefaultFrom(MessageFromAccount("a1", "me@acme.com")); composer.setKind(MessageKind.Note); composer.edit("internal")
        assertNull(composer.outgoing()!!.fromAccount)
    }

    // MARK: Answers go to

    private fun personalComposer(): TicketComposer {
        val composer = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada })
        composer.setDefaultFrom(MessageFromAccount("a1", "me@acme.com")); composer.edit("hello")
        return composer
    }

    private fun sentBody(): String {
        desk.await { desk.requests("POST /v1/tickets/t1/messages").isNotEmpty() }
        return desk.requests("POST /v1/tickets/t1/messages").last().bodyText
    }

    @Test fun aTypedAddressIsSentAsTheReplyToOfFromAccount() = runBlocking {
        val composer = personalComposer()
        assertTrue(composer.setReplyTo("  Reply@Elsewhere.org ", "address"))
        assertEquals("reply@elsewhere.org", composer.outgoing()!!.fromAccount!!.replyTo)
        assertTrue(composer.send())
        assertTrue(sentBody(), """"from_account":{"account_id":"a1","email":"me@acme.com","reply_to":"reply@elsewhere.org"}""" in sentBody())
    }

    @Test fun theTicketsAddressIsSentAsMailboxAndTheDefaultChoiceSendsNothing() = runBlocking {
        val composer = personalComposer()
        assertTrue(composer.setReplyTo("mailbox", "address")); assertEquals("mailbox", composer.outgoing()!!.fromAccount!!.replyTo)
        assertTrue(composer.setReplyTo("address", "address")); assertEquals("the default follows the rule", "", composer.outgoing()!!.fromAccount!!.replyTo)
        assertTrue(composer.send())
        val body = sentBody()
        assertTrue(body, """"from_account":{"account_id":"a1","email":"me@acme.com"}""" in body); assertFalse(body, "reply_to" in body)
    }

    @Test fun anAddressThatIsNotOneAndAChoiceWithoutAPersonalFromAreRefused() = runBlocking {
        val composer = personalComposer()
        for (bad in listOf("nope", "a@b", "two@x.com, three@x.com", "", "x@y.com>")) assertFalse(bad, composer.setReplyTo(bad, "address"))
        assertFalse(composer.setReplyTo("a".repeat(250) + "@x.com", "address"))
        assertEquals("", composer.outgoing()!!.fromAccount!!.replyTo)
        val team = TicketComposer("t1", DraftStore(FakeSealed.make(desk)), { null }, store, null, desk.scope, { ada }); team.edit("hello")
        assertFalse(team.setReplyTo("ok@x.com", "address")); assertNull(team.outgoing()!!.fromAccount)
    }

    @Test fun theReplyToStaysWhenAnotherPersonalAddressIsPickedAndIsForOneReply() = runBlocking {
        val composer = personalComposer()
        composer.setReplyTo("reply@elsewhere.org", "address"); composer.pickPersonal("a2", "team@other.org")
        assertEquals(MessageFromAccount("a2", "team@other.org", "reply@elsewhere.org"), composer.outgoing()!!.fromAccount)
        assertTrue(composer.send())
        assertFalse("the choice is for one reply", composer.state.value.fromPicked)
        assertEquals("the default is back, without the typed address", MessageFromAccount("a1", "me@acme.com"), composer.state.value.personalFrom)
    }

    @Test fun aNoteNeverCarriesAReplyTo() = runBlocking {
        val composer = personalComposer(); composer.setReplyTo("reply@elsewhere.org", "address"); composer.setKind(MessageKind.Note); composer.edit("internal")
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
