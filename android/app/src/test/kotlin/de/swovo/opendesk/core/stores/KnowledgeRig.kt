package de.swovo.opendesk.core.stores

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import de.swovo.opendesk.core.net.testInstance
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.coroutines.runBlocking
import mockwebserver3.RecordedRequest
import javax.crypto.KeyGenerator

/** A desk (MockWebServer) with an account, a sealed draft store and the knowledge hub, plus the JSON a test needs. */
class KnowledgeRig : AutoCloseable {
    val desk = Desk()
    private val dir = java.nio.file.Files.createTempDirectory("knowledge-rig").toFile()
    val sealed: SealedStore
    val drafts: DraftStore
    val ada = DeviceAccount(instance = testInstance(desk.server), userId = "u1")
    val bo = DeviceAccount(instance = testInstance(desk.server), userId = "u2")
    @Volatile var account: DeviceAccount? = ada
    @Volatile var workspace: String? = "w1"
    val hub: KnowledgeHub

    init {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val data = PreferenceDataStoreFactory.create(scope = desk.scope, produceFile = { java.io.File(dir, "vault.preferences_pb") })
        sealed = SealedStore(data, AesGcmBox { key })
        drafts = DraftStore(sealed)
        hub = KnowledgeHub(desk.scope, drafts, { account }, { workspace })
    }

    fun bound(owner: DeviceAccount = ada, ws: String = "w1") = Bound(owner, ws, { account }, { workspace })

    fun start(ws: String = "w1", memberships: Set<String> = setOf("w1", "w2"), pagesOn: Boolean = true, teams: Set<String> = setOf("t1")): Boolean {
        workspace = ws
        return hub.ensure(desk.client, ada, ws, memberships, pagesOn) { teams }
    }

    fun wikiRoutes(wiki: String = "[]", pages: String = "[]", favorites: String = "[]") {
        desk.on("GET /v1/wiki/pages") { r -> de.swovo.opendesk.core.net.json(body = """{"data":${if (r.url.queryParameter("area") == "pages") pages else wiki},"next_cursor":null}""") }
        desk.on("GET /v1/wiki/favorites") { de.swovo.opendesk.core.net.json(body = """{"data":$favorites}""") }
    }

    fun kbRoutes(articles: String = "[]", collections: String = "[]") {
        desk.on("GET /v1/kb/collections") { de.swovo.opendesk.core.net.json(body = """{"data":$collections}""") }
        desk.on("GET /v1/kb/articles") { de.swovo.opendesk.core.net.json(body = """{"data":$articles,"next_cursor":null}""") }
        desk.on("GET /v1/brands") { de.swovo.opendesk.core.net.json(body = """{"data":[]}""") }
    }

    fun requests(route: String): List<RecordedRequest> = desk.requests(route)

    override fun close() { desk.close(); dir.deleteRecursively() }

    companion object {
        fun article(id: String, title: String = "Title $id", status: String = "published", collection: String? = null, updated: String = "2026-01-01T10:00:00Z") =
            """{"id":"$id","title":"$title","status":"$status","updated_at":"$updated","slug":"s-$id"${if (collection != null) ""","collection_id":"$collection"""" else ""}}"""

        fun node(id: String, parent: String? = null, pos: Int = 0, area: String = "wiki", title: String = "Page $id", creator: String? = null, kind: String = "page", priv: Boolean = false, team: String? = null) =
            """{"id":"$id","title":"$title","position":$pos,"area":"$area","kind":"$kind","private":$priv${if (parent != null) ""","parent_id":"$parent"""" else ""}${if (creator != null) ""","created_by_id":"$creator"""" else ""}${if (team != null) ""","team_id":"$team"""" else ""}}"""

        fun page(id: String, version: Int = 1, title: String = "Page $id", body: String = "<p>x</p>", parent: String? = null, area: String = "wiki", extra: String = "") =
            """{"id":"$id","title":"$title","version":$version,"body_html":${kotlinx.serialization.json.JsonPrimitive(body)},"area":"$area"${if (parent != null) ""","parent_id":"$parent"""" else ""}$extra}"""

        fun until(rig: KnowledgeRig, timeoutMs: Long = 4000, condition: () -> Boolean) = rig.desk.await(timeoutMs, condition)
    }
}

fun <T> runIo(block: suspend () -> T): T = runBlocking { block() }
