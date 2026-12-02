package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.json
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AccountStore
import de.swovo.opendesk.core.stores.settings.StoreTestBase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** The shared set-up of the agent store tests: the desk (a model of the server that replays a key's answer), a gate whose role a test sets, and a container-like scope. */
abstract class AgentRig : StoreTestBase() {
    @get:Rule val tmp = TemporaryFolder()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val io = CoroutineScope(Dispatchers.IO)
    var role = Role.Admin
    fun gate() = Gate { role }
    private var fixture: SessionFixture? = null
    lateinit var accounts: AccountStore

    /** A real sign-in check on a session fixture, for the stores whose credential writes go through it (the server's answers decide whether it asks). */
    val stepUp: StepUp by lazy {
        val f = runBlocking { SessionFixture.start(tmp.newFolder()) }
        fixture = f
        f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        StepUp(accounts)
    }

    @After fun stopScope() { runCatching { fixture?.server?.close() }; scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }

    fun asked() = runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }
}

/** What the agent model servers share: the problem and answer shapes of the API and a body parser. */
internal object Answers {
    fun problem(code: Int, kind: String, detail: String): MockResponse = json(code, """{"code":"$kind","detail":${JsonPrimitive(detail)}}""")
    fun invalid(detail: String) = problem(422, "validation_failed", detail)
    fun forbidden() = problem(403, "forbidden", "You don't have access.")
    fun notFound(what: String) = problem(404, "not_found", "$what not found")
    fun one(code: Int, o: JsonObject): MockResponse = json(code, Json.encodeToString(JsonObject.serializer(), o))
    fun empty204(): MockResponse = json(204, "")
    fun parse(text: String): JsonObject = Json.parseToJsonElement(text.ifBlank { "{}" }).jsonObject
}
