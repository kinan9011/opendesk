package de.swovo.opendesk.core.stores

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.CollabStatus
import de.swovo.opendesk.core.model.MailAction
import de.swovo.opendesk.core.model.MailBox
import de.swovo.opendesk.core.net.bodyText
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

private fun thread(id: String, account: String = "a1", folders: String = """["fi"]""", unread: Boolean = true, last: String = "2026-01-01T10:00:00Z") =
    """{"id":"$id","account_id":"$account","subject":"S $id","folder_ids":$folders,"unread":$unread,"last_message_at":"$last"}"""

private fun mailEvent(type: String, data: String = "{}", ws: String = "w1", seq: Long = 1) = RealtimeUpdate.Event(
    de.swovo.opendesk.core.net.ApiJson.decodeFromString(de.swovo.opendesk.core.model.Envelope.serializer(), """{"id":"e$seq$type","seq":$seq,"workspace_id":"$ws","type":"$type","data":$data}"""),
)

open class MailDesk {
    val desk = Desk()
    val store = MailStore(desk.scope, debounceMs = 30, newKey = { "key-${keys++}" })
    var keys = 1
    val threads = java.util.concurrent.atomic.AtomicReference("""["${thread("t1")}","${thread("t2")}"]""".replace("\"{", "{").replace("}\"", "}"))
    val listLoads = java.util.concurrent.atomic.AtomicInteger()

    fun routes(collab: String = """{"enabled":true}""") {
        desk.on("GET /v1/collab") { json(body = collab) }
        desk.on("GET /v1/collab/sidebar") { json(body = """{"mark_read_on_open":true}""") }
        desk.on("GET /v1/collab/accounts") { json(body = """[{"id":"a1","email":"me@x.co","provider":"imap","visibility":"private"}]""") }
        desk.on("GET /v1/collab/accounts/a1/folders") { json(body = """[{"id":"fi","account_id":"a1","name":"Inbox","role":"inbox"},{"id":"fa","account_id":"a1","name":"Archive","role":"archive"},{"id":"ft","account_id":"a1","name":"Trash","role":"trash"}]""") }
        desk.on("GET /v1/collab/counts") { json(body = """{"boxes":{"inbox":2}}""") }
        desk.on("GET /v1/collab/threads") { listLoads.incrementAndGet(); json(body = """{"data":${threads.get()},"next_cursor":null}""") }
    }

    fun start() { store.start(desk.client, "w1", "me"); desk.await { store.state.value.loadedOnce && store.state.value.counts.boxes.isNotEmpty() } }
    fun close() { store.stop(); desk.close() }
}

class MailStoreTest {
    private val m = MailDesk()
    @After fun tearDown() = m.close()

    @Test fun loadsStatusAccountsFoldersCountsAndTheInboxList() {
        m.routes(); m.start()
        val s = m.store.state.value
        assertTrue(s.enabled == true); assertEquals(listOf("a1"), s.accounts.map { it.id }); assertEquals(3, s.foldersOf("a1").size); assertEquals(2, s.counts.boxes["inbox"])
        assertEquals(listOf("t1", "t2"), s.threads.map { it.id })
        val q = m.desk.requests("GET /v1/collab/threads").first().url
        assertEquals("inbox", q.queryParameter("box")); assertEquals("50", q.queryParameter("limit"))
    }

    @Test fun scopeBecomesTheQuery() {
        m.routes(); m.start()
        m.store.setFolder(de.swovo.opendesk.core.model.MailFolder("fa", "a1", "Archive"))
        m.desk.await { m.desk.requests("GET /v1/collab/threads").size >= 2 }
        val q = m.desk.requests("GET /v1/collab/threads").last().url
        assertEquals("fa", q.queryParameter("folder_id")); assertEquals("a1", q.queryParameter("account_id")); assertNull(q.queryParameter("box"))
        m.store.setBox(MailBox.Shared); m.desk.await { m.desk.requests("GET /v1/collab/threads").size >= 3 }
        val q2 = m.desk.requests("GET /v1/collab/threads").last().url
        assertEquals("shared", q2.queryParameter("box")); assertNull(q2.queryParameter("account_id"))
    }

    @Test fun aSplitInboxHasTabsAndAPickedCategoryIsTheQueryAndTheFilter() {
        m.routes()
        m.desk.on("GET /v1/collab/accounts") { json(body = """[{"id":"a1","email":"me@x.co","visibility":"private","categories":{"enabled":true,"categories":[{"key":"primary","name":"Primary"},{"key":"promo","name":"Promotions"}]}}]""") }
        m.desk.on("GET /v1/collab/counts") { json(body = """{"boxes":{"inbox":2},"categories":{"a1":{"promo":4}}}""") }
        m.start()
        val tabs = m.store.state.value.categoryTabs
        assertEquals(listOf("primary", "promo"), tabs.map { it.category.key }); assertEquals(4, tabs.last().unread)
        assertEquals("primary", m.store.state.value.activeCategory)
        m.store.setCategory("promo"); m.desk.await { m.desk.requests("GET /v1/collab/threads").size >= 2 }
        assertEquals("promo", m.desk.requests("GET /v1/collab/threads").last().url.queryParameter("category"))
        assertEquals("promo", m.store.state.value.activeCategory)
        // A folder pick leaves the split: no tabs and no category in the query.
        m.store.setFolder(de.swovo.opendesk.core.model.MailFolder("fa", "a1", "Archive")); m.desk.await { m.desk.requests("GET /v1/collab/threads").size >= 3 }
        assertTrue(m.store.state.value.categoryTabs.isEmpty()); assertNull(m.desk.requests("GET /v1/collab/threads").last().url.queryParameter("category"))
        // An unknown tab key is not a scope.
        m.store.setBox(MailBox.Inbox); m.store.setCategory("nope")
        assertTrue(m.store.state.value.activeCategory.let { it == null || it == "primary" })
    }

    @Test fun badIdsNeverBecomeAScope() {
        m.routes(); m.start()
        m.store.setAccount("../x"); assertNull(m.store.state.value.scope.accountId)
        m.store.setFolder(de.swovo.opendesk.core.model.MailFolder("a/b", "a1", "x")); assertNull(m.store.state.value.scope.folderId)
    }

    @Test fun aLinkedScopeSurvivesTheRestart() {
        m.routes()
        m.store.start(m.desk.client, "w1", "me", initialScope = MailScope(box = MailBox.Starred))
        m.desk.await { m.store.state.value.loadedOnce }
        assertEquals("starred", m.desk.requests("GET /v1/collab/threads").first().url.queryParameter("box")); assertEquals(MailBox.Starred, m.store.state.value.scope.box)
    }

    @Test fun nothingOfAccountAAppearsAfterSwitchingToB() {
        m.routes(); m.start()
        assertTrue(m.store.state.value.threads.isNotEmpty())
        m.store.stop()
        val s = m.store.state.value
        assertTrue(s.threads.isEmpty() && s.accounts.isEmpty() && s.folders.isEmpty() && s.counts.boxes.isEmpty() && s.status == null && !s.loadedOnce)
    }

    @Test fun aSecondStartForTheSameKeyKeepsWhatIsLoaded() {
        m.routes(); m.start(); val before = m.desk.requests("GET /v1/collab/threads").size
        m.store.start(m.desk.client, "w1", "me"); m.desk.settle(150)
        assertEquals(before, m.desk.requests("GET /v1/collab/threads").size)
    }

    @Test fun anotherWorkspaceIsAFreshStart() {
        m.routes(); m.start()
        m.store.start(m.desk.client, "w2", "me")
        assertTrue("the old workspace's mail is gone at once", m.store.state.value.threads.isEmpty())
    }

    @Test fun collabOffLoadsNothingElse() {
        m.routes(collab = """{"enabled":false,"reason":"plan"}"""); m.store.start(m.desk.client, "w1", "me"); m.desk.await { m.store.state.value.loadedOnce }
        assertEquals(false, m.store.state.value.enabled); assertEquals(0, m.desk.requests("GET /v1/collab/accounts").size); assertEquals(0, m.desk.requests("GET /v1/collab/threads").size)
    }

    @Test fun featureDisabledEmptiesEverything() {
        m.routes(); m.start()
        m.desk.on("GET /v1/collab/threads") { json(403, """{"code":"feature_disabled","product":"mail","reason":"plan"}""") }
        m.store.handle(mailEvent("collab.changed")); m.desk.await { m.store.state.value.enabled == false }
        val s = m.store.state.value; assertTrue(s.threads.isEmpty() && s.accounts.isEmpty() && s.folders.isEmpty())
    }

    @Test fun aGoneThreadLeavesTheList() {
        m.routes(); m.start(); m.store.drop("t1")
        assertEquals(listOf("t2"), m.store.state.value.threads.map { it.id })
    }

    @Test fun eventsOfAnotherWorkspaceAreDropped() {
        m.routes(); m.start(); val n = m.listLoads.get()
        m.store.handle(mailEvent("collab.changed", ws = "w9")); m.desk.settle(200)
        assertEquals(n, m.listLoads.get())
        m.store.handle(mailEvent("collab.changed", ws = "w1")); m.desk.await { m.listLoads.get() > n }
    }

    @Test fun hiddenStandInIsIgnored() {
        m.routes(); m.start(); val n = m.listLoads.get()
        m.store.handle(mailEvent("event.hidden")); m.desk.settle(200); assertEquals(n, m.listLoads.get())
    }

    @Test fun resyncDropsRowsThatNoLongerQualify() {
        m.routes(); m.start()
        m.threads.set("""[${thread("t2")}]"""); m.store.handle(RealtimeUpdate.Resync)
        m.desk.await { m.store.state.value.threads.map { it.id } == listOf("t2") }
    }

    @Test fun aSecondEventDoesNotDropAKind() {
        m.routes(); m.start(); val lists = m.listLoads.get(); val counts = m.desk.requests("GET /v1/collab/counts").size
        m.store.handle(mailEvent("collab.changed", """{"folders":true}""", seq = 1)); m.store.handle(mailEvent("collab.accounts", """{"account_id":"a1"}""", seq = 2))
        m.desk.await { m.listLoads.get() > lists && m.desk.requests("GET /v1/collab/counts").size > counts && m.desk.requests("GET /v1/collab/accounts/a1/folders").size >= 2 }
    }

    @Test fun aKindInFlightWhenASecondEventArrivesIsReloadedNotLost() {
        m.routes(); m.start()
        val counts = java.util.concurrent.atomic.AtomicInteger()
        m.desk.on("GET /v1/collab/counts") { counts.incrementAndGet(); Thread.sleep(250); json(body = """{"boxes":{"inbox":2}}""") }
        m.store.handle(mailEvent("collab.changed", seq = 1))
        m.desk.await { counts.get() == 1 }               // the counts round is running
        m.store.handle(mailEvent("collab.accounts", """{"account_id":"a1"}""", seq = 2))   // a second event restarts the flush and cancels it
        m.desk.await(8000) { counts.get() >= 2 }
    }

    @Test fun aPageInFlightDuringAScopeChangeDoesNotBlockLaterLoadMore() = runBlocking {
        m.routes()
        m.desk.on("GET /v1/collab/threads") { r ->
            if (r.url.queryParameter("cursor") == "n") { Thread.sleep(300); json(body = """{"data":[${thread("t9")}],"next_cursor":null}""") }
            else json(body = """{"data":[${thread("t1")},${thread("t2")}],"next_cursor":"n"}""")
        }
        m.start()
        val more = m.desk.scope.async { m.store.loadMore() }
        m.desk.await { m.desk.requests("GET /v1/collab/threads").any { it.url.queryParameter("cursor") == "n" } }
        m.store.setBox(MailBox.Starred); more.await(); m.desk.await { m.store.state.value.loadedOnce && m.store.state.value.threads.isNotEmpty() }
        assertFalse("loadingMore is not stuck", m.store.state.value.loadingMore)
        m.store.loadMore(); assertTrue(m.desk.requests("GET /v1/collab/threads").count { it.url.queryParameter("cursor") == "n" } >= 2)
    }

    @Test fun pagesAppendDeduplicated() {
        m.routes()
        m.desk.on("GET /v1/collab/threads") { r -> if (r.url.queryParameter("cursor") == "n") json(body = """{"data":[${thread("t2")},${thread("t3")}],"next_cursor":null}""") else json(body = """{"data":[${thread("t1")},${thread("t2")}],"next_cursor":"n"}""") }
        m.start(); runBlocking { m.store.loadMore() }
        assertEquals(listOf("t1", "t2", "t3"), m.store.state.value.threads.map { it.id })
    }

    // Actions

    @Test fun archiveAppliesAtOnceSendsOneKeyAndLeavesTheInbox() = runBlocking {
        m.routes(); m.start()
        m.desk.on("POST /v1/collab/threads/actions") { json(body = """{"threads":[${thread("t1", folders = """["fa"]""")}]}""") }
        m.store.act(listOf("t1"), MailAction.Archive)
        val r = m.desk.requests("POST /v1/collab/threads/actions").single()
        assertEquals("key-1", r.headers["Idempotency-Key"]); assertTrue(r.bodyText.contains(""""action":"archive"""")); assertTrue(r.bodyText.contains(""""thread_ids":["t1"]"""))
        assertEquals(listOf("t2"), m.store.state.value.threads.map { it.id })
    }

    @Test fun rollbackRestoresOnlyTouchedThreads() = runBlocking {
        m.routes(); m.start()
        m.desk.on("POST /v1/collab/threads/actions") { json(500, "{}") }
        try { m.store.act(listOf("t1"), MailAction.Archive); fail() } catch (_: Exception) {}
        assertEquals(listOf("t1", "t2"), m.store.state.value.threads.map { it.id }); assertTrue(m.store.state.value.thread("t1")!!.folderIds.contains("fi"))
    }

    @Test fun anEventDuringFlightIsKept() = runBlocking {
        m.routes(); m.start()
        m.desk.on("POST /v1/collab/threads/actions") {
            // While the request is out, a live refresh brings t1 back with a newer state.
            m.threads.set("""[${thread("t1", unread = false, last = "2026-01-02T10:00:00Z")},${thread("t2")}]"""); m.store.handle(mailEvent("collab.changed")); Thread.sleep(400); json(500, "{}")
        }
        try { m.store.act(listOf("t1"), MailAction.Star); fail() } catch (_: Exception) {}
        assertEquals("the live copy wins over the rollback", false, m.store.state.value.thread("t1")!!.unread); assertFalse(m.store.state.value.thread("t1")!!.starred)
    }

    @Test fun aListOfOver100GoesInOrderOneKeyPerChunk() = runBlocking {
        m.routes(); m.start()
        m.desk.on("POST /v1/collab/threads/actions") { json(body = """{"threads":[]}""") }
        val ids = (1..150).map { "x$it" }
        m.store.act(ids, MailAction.Read)
        val rs = m.desk.requests("POST /v1/collab/threads/actions")
        assertEquals(2, rs.size); assertNotEquals(rs[0].headers["Idempotency-Key"], rs[1].headers["Idempotency-Key"])
        assertTrue(rs[0].bodyText.contains("\"x100\"") && !rs[0].bodyText.contains("\"x101\"")); assertTrue(rs[1].bodyText.contains("\"x150\""))
    }

    @Test fun a404OnAnActionDropsTheThread() = runBlocking {
        m.routes(); m.start()
        m.desk.on("POST /v1/collab/threads/actions") { json(404, """{"code":"not_found"}""") }
        try { m.store.act(listOf("t1"), MailAction.Read); fail() } catch (_: Exception) {}
        assertNull(m.store.state.value.thread("t1"))
    }

    @Test fun aBadThreadIdIsRefusedBeforeTheNetwork() = runBlocking {
        m.routes(); m.start()
        try { m.store.act(listOf("../x"), MailAction.Read); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(0, m.desk.requests("POST /v1/collab/threads/actions").size)
    }

    @Test fun belongsFollowsTheBox() {
        m.routes(); m.start()
        val s = m.store.state.value
        val archived = s.thread("t1")!!.copy(folderIds = listOf("fa"))
        assertFalse(s.belongs(archived, "me")); assertTrue(s.belongs(s.thread("t1")!!, "me"))
        assertEquals(listOf("fa"), s.applied(MailAction.Archive, null, null, s.thread("t1")!!).folderIds)
        assertEquals(listOf("ft"), s.applied(MailAction.Trash, null, null, s.thread("t1")!!).folderIds)
    }
}

class MailThreadStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val m = MailDesk()
    private lateinit var drafts: DraftStore
    private fun acct(user: String) = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), user)
    private val a = acct("a"); private val b = acct("b")
    @Volatile private var active: DeviceAccount? = a
    @Volatile private var signedIn: Set<String> = setOf(a.id, b.id)

    @Before fun setUp() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        drafts = DraftStore(SealedStore(PreferenceDataStoreFactory.create(scope = m.desk.scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key }))
        m.routes(); m.start()
    }
    @After fun tearDown() = m.close()

    private fun detail(thread: String = thread("t1"), comments: String = "[]", canAct: Boolean = true, unread: Boolean = true) =
        """{"thread":${if (unread) thread else thread("t1", unread = false)},"account":{"id":"a1","email":"me@x.co"},"can_act":$canAct,"comments":$comments,"messages":[{"id":"m1","thread_id":"t1","from":{"email":"bo@y.co"},"body_html":"<p>hi</p>","sent_at":"2026-01-01T10:00:00Z"}]}"""

    private fun store(id: String = "t1", debounce: Long = 60) = MailThreadStore(id, m.desk.client, m.store, m.desk.scope, drafts, { active }, { it.id in signedIn }, "w1", { "ck-${ckeys++}" }, debounce, 60)
    private var ckeys = 1

    @Test fun loadsTheConversationAndMarksItReadOnce() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail()) }
        m.desk.on("POST /v1/collab/threads/actions") { json(body = """{"threads":[${thread("t1", unread = false)}]}""") }
        val s = store(); s.load()
        assertEquals("m1", s.state.value.messages.single().id); assertEquals(1, m.desk.requests("POST /v1/collab/threads/actions").size)
        assertTrue(m.desk.requests("POST /v1/collab/threads/actions").single().bodyText.contains("\"read\""))
    }

    @Test fun aViewerIsNotMarkedRead() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(canAct = false)) }
        store().load(); assertEquals(0, m.desk.requests("POST /v1/collab/threads/actions").size)
    }

    @Test fun a404IsGoneAndForgotten() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(404, """{"code":"not_found"}""") }
        val s = store(); s.load()
        assertTrue(s.state.value.gone); assertNull(s.state.value.detail); assertNull(m.store.state.value.thread("t1"))
    }

    @Test fun aConversationThatWasLoadedIsForgottenWhenItBecomes404() = runBlocking {
        val gone = java.util.concurrent.atomic.AtomicBoolean(false)
        m.desk.on("GET /v1/collab/threads/t1") { if (gone.get()) json(404, """{"code":"not_found"}""") else json(body = detail(unread = false)) }
        val s = store(); s.load(); assertTrue(s.state.value.detail != null)
        gone.set(true); s.load()
        assertTrue(s.state.value.gone); assertNull("nothing of it is kept", s.state.value.detail); assertTrue(s.state.value.messages.isEmpty())
    }

    @Test fun featureDisabledOnAThreadLoadEmptiesTheStoreLikeTheListPath() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(403, """{"code":"feature_disabled","product":"mail","reason":"plan"}""") }
        val s = store(); s.load()
        assertEquals(false, m.store.state.value.enabled)
        val st = m.store.state.value; assertTrue(st.threads.isEmpty() && st.accounts.isEmpty() && st.folders.isEmpty() && st.counts.boxes.isEmpty()); assertTrue(s.state.value.gone)
    }

    @Test fun a403IsGoneToo() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(403, """{"code":"forbidden"}""") }
        val s = store(); s.load(); assertTrue(s.state.value.gone)
    }

    @Test fun badIdIsRefusedBeforeTheNetwork() {
        for (bad in listOf("..", "a/b", "")) try { store(bad); fail(bad) } catch (_: IllegalArgumentException) {}
        assertEquals(0, m.desk.requests("GET /v1/collab/threads/..").size)
    }

    @Test fun anEventForThisThreadReloadsAndOthersDoNot() = runBlocking {
        val n = java.util.concurrent.atomic.AtomicInteger()
        m.desk.on("GET /v1/collab/threads/t1") { n.incrementAndGet(); json(body = detail(unread = false)) }
        val s = store(); s.load(); val base = n.get()
        s.handle(mailEvent("collab.changed", """{"thread_ids":["t9"]}""")); m.desk.settle(200); assertEquals(base, n.get())
        s.handle(mailEvent("collab.changed", """{"thread_ids":["t1"]}""")); m.desk.await { n.get() > base }
        s.handle(mailEvent("collab.changed", """{"thread_ids":["t1"]}""", ws = "w9")); val k = n.get(); m.desk.settle(200); assertEquals(k, n.get())
    }

    // Comments

    private fun comment(id: String = "c1", body: String = "<p>hi</p>") = """{"id":"$id","thread_id":"t1","body_html":"$body","created_at":"2026-01-01T10:00:00Z","updated_at":"2026-01-01T10:00:00Z"}"""

    @Test fun aCommentIsEscapedMentionsAreSpansAndTheTextClears() = runBlocking {
        val posted = java.util.concurrent.atomic.AtomicBoolean(false)
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(comments = if (posted.get()) "[${comment()}]" else "[]", unread = false)) }
        m.desk.on("POST /v1/collab/threads/t1/comments") { posted.set(true); json(body = comment()) }
        val s = store(); s.load(); s.setCommentText("<b>hi</b> @Ada & co")
        assertTrue(s.postComment(listOf(MailMention("u1", "Ada"))).await())
        val r = m.desk.requests("POST /v1/collab/threads/t1/comments").single()
        assertTrue(r.bodyText.contains("&lt;b&gt;hi&lt;/b&gt;")); assertTrue(r.bodyText.contains("data-id=\\\"u1\\\"")); assertTrue(r.bodyText.contains(""""mentions":["u1"]"""))
        assertEquals("", s.state.value.commentText); assertEquals(1, s.state.value.detail!!.comments.size); assertEquals("ck-1", r.headers["Idempotency-Key"])
    }

    @Test fun retryReusesTheKeyAChangeResetsIt() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(unread = false)) }
        val fail = java.util.concurrent.atomic.AtomicBoolean(true)
        m.desk.on("POST /v1/collab/threads/t1/comments") { if (fail.get()) json(500, "{}") else json(body = comment()) }
        val s = store(); s.load(); s.setCommentText("hello")
        assertFalse(s.postComment(emptyList()).await()); assertEquals("hello", s.state.value.commentText); assertTrue(s.state.value.commentError != null)
        assertFalse(s.postComment(emptyList()).await())
        s.setCommentText("hello again"); assertFalse(s.postComment(emptyList()).await())
        val keys = m.desk.requests("POST /v1/collab/threads/t1/comments").map { it.headers["Idempotency-Key"] }
        assertEquals(keys[0], keys[1]); assertNotEquals(keys[1], keys[2])
    }

    @Test fun aFailedCommentIsRetriedNotDuplicated() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(unread = false)) }
        val fail = java.util.concurrent.atomic.AtomicBoolean(true)
        m.desk.on("POST /v1/collab/threads/t1/comments") { if (fail.getAndSet(false)) json(500, "{}") else json(body = comment()) }
        val s = store(); s.load(); s.setCommentText("once")
        s.postComment(emptyList()).await(); s.postComment(emptyList()).await()
        assertEquals(1, s.state.value.detail!!.comments.size)
    }

    @Test fun commentDraftIsBoundToItsAccount() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(unread = false)) }
        val s = store(); s.load(); s.setCommentText("for A")
        active = b          // the open account changed before the debounce ran
        m.desk.settle(250)
        assertNull(drafts.load(a, "t1", DraftKind.MailComment)); assertNull(drafts.load(b, "t1", DraftKind.MailComment))
    }

    @Test fun theSealedDraftRestoresForTheSameAccountAndTheSnapshotPrecedesTheClear() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(unread = false)) }
        val s = store(); s.load(); s.setCommentText("keep me"); s.setReplyTo("c9"); m.desk.settle(250)
        assertEquals("keep me", drafts.load(a, "t1", DraftKind.MailComment)!!.text)
        val t = store(); t.restoreDraft(); assertEquals("keep me", t.state.value.commentText); assertEquals("c9", t.state.value.replyTo)
    }

    @Test fun flushOnLeaveWritesOnlyWhileTheAccountIsStillSignedIn() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(unread = false)) }
        val s = store(debounce = 10_000); s.setCommentText("typed"); s.flushForLeave()
        assertEquals("typed", drafts.load(a, "t1", DraftKind.MailComment)!!.text)
        val u = store(debounce = 10_000); u.setCommentText("later"); signedIn = setOf(b.id); u.flushForLeave()
        assertEquals("typed", drafts.load(a, "t1", DraftKind.MailComment)!!.text)
    }

    @Test fun deletingACommentRestoresOnlyItOnFailure() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(comments = "[${comment("c1")},${comment("c2")}]", unread = false)) }
        m.desk.on("DELETE /v1/collab/comments/c1") { json(500, "{}") }
        val s = store(); s.load()
        try { s.deleteComment(s.state.value.detail!!.comments[0]); fail() } catch (_: Exception) {}
        assertEquals(listOf("c1", "c2"), s.state.value.detail!!.comments.map { it.id })
    }

    @Test fun assignRollsBackThisThreadOnly() = runBlocking {
        m.desk.on("GET /v1/collab/threads/t1") { json(body = detail(unread = false)) }
        m.desk.on("PUT /v1/collab/threads/t1/assignees") { json(500, "{}") }
        val s = store(); s.load()
        try { s.assign(listOf("u1"), emptyList()); fail() } catch (_: Exception) {}
        assertTrue(s.state.value.thread!!.assignees.isEmpty())
    }
}

class MailWipeWiringTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    @After fun tearDown() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
    private fun acct(user: String) = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), user)

    @Test fun everyWayAnAccountEndsWipesMailDrafts() = runBlocking {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val drafts = DraftStore(SealedStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key }))
        val a = acct("a"); val b = acct("b")
        drafts.save(a, "t1", DraftKind.MailComment, Draft("comment A")); drafts.save(a, "new", DraftKind.MailCompose, Draft("body A", to = listOf("x@y.co"), subject = "S"))
        drafts.save(b, "t1", DraftKind.MailComment, Draft("comment B"))
        drafts.wipe(a)
        assertNull(drafts.load(a, "t1", DraftKind.MailComment)); assertNull(drafts.load(a, "new", DraftKind.MailCompose))
        assertEquals("comment B", drafts.load(b, "t1", DraftKind.MailComment)!!.text)
    }

    @Test fun aDraftOnlyHoldsWhatWasTypedAndIsNeverReadableInTheFile() = runBlocking {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val file = tmp.newFile("w.preferences_pb").also { it.delete() }
        val drafts = DraftStore(SealedStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }), AesGcmBox { key }))
        drafts.save(acct("a"), "t1", DraftKind.MailComment, Draft("private words about a customer"))
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("private words"))
    }
}

class RepairMailStoreTest {
    private val m = MailDesk()
    @get:Rule val tmp = TemporaryFolder()
    @After fun tearDown() = m.close()

    @Test fun aCollabThatComesBackLoadsEverythingAgain() {
        m.routes(collab = """{"enabled":false,"reason":"plan"}"""); m.store.start(m.desk.client, "w1", "me"); m.desk.await { m.store.state.value.loadedOnce }
        assertEquals(false, m.store.state.value.enabled)
        m.desk.on("GET /v1/collab") { json(body = """{"enabled":true}""") }
        m.store.handle(mailEvent("collab.accounts", """{"account_id":"a1"}"""))
        m.desk.await { m.store.state.value.threads.isNotEmpty() && m.store.state.value.counts.boxes.isNotEmpty() && m.store.state.value.accounts.isNotEmpty() }
    }

    @Test fun a404OnABulkActionQueuesAReloadInsteadOfDroppingEveryId() = runBlocking {
        m.routes(); m.start()
        m.desk.on("POST /v1/collab/threads/actions") { json(404, """{"code":"not_found"}""") }
        val loads = m.listLoads.get()
        try { m.store.act(listOf("t1", "t2"), MailAction.Read); fail() } catch (_: Exception) {}
        assertTrue("both rows are still there until the server says otherwise", m.store.state.value.threads.size == 2)
        m.desk.await { m.listLoads.get() > loads }
    }
}

class RepairMailThreadTest {
    @get:Rule val tmp = TemporaryFolder()
    private val m = MailDesk()
    private lateinit var drafts: DraftStore
    private fun acct(user: String) = DeviceAccount(Instance("https://api.opendesk.sh".toHttpUrl(), "https://api.opendesk.sh".toHttpUrl(), null, true), user)
    private val a = acct("a")

    @Before fun setUp() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        drafts = DraftStore(SealedStore(PreferenceDataStoreFactory.create(scope = m.desk.scope, produceFile = { tmp.newFile("v.preferences_pb").also { it.delete() } }), AesGcmBox { key }))
        m.routes(); m.start()
        m.desk.on("GET /v1/collab/threads/t1") { json(body = """{"thread":${thread("t1", unread = false)},"account":{"id":"a1","email":"me@x.co"},"can_act":true,"comments":[]}""") }
    }
    @After fun tearDown() = m.close()
    private fun store(debounce: Long = 60) = MailThreadStore("t1", m.desk.client, m.store, m.desk.scope, drafts, { a }, { true }, "w1", { "k" }, debounce, 60)

    @Test fun deletingACommentThatIsNotThereDoesNotCrashOnFailure() = runBlocking {
        m.desk.on("DELETE /v1/collab/comments/zzz") { json(500, "{}") }
        val s = store(); s.load()
        try { s.deleteComment(de.swovo.opendesk.core.model.MailComment("zzz")); fail() } catch (e: de.swovo.opendesk.core.net.ApiError) { }
        assertTrue(s.state.value.detail!!.comments.isEmpty())
    }

    @Test fun aSentCommentIsNotWrittenBackByASaveThatWasWaiting() = runBlocking {
        m.desk.on("POST /v1/collab/threads/t1/comments") { json(body = """{"id":"c1","thread_id":"t1","body_html":"<p>x</p>"}""") }
        val s = store(debounce = 300); s.load(); s.setCommentText("about to be sent")
        assertTrue(s.postComment(emptyList()).await())
        m.desk.settle(600)
        assertNull(drafts.load(a, "t1", DraftKind.MailComment))
    }
}
