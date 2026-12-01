package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.session.SessionFixture
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.StepUp
import de.swovo.opendesk.core.stores.AccountStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** The shared set-up of the Channels store tests: a model server, a gate whose role a test sets, a container-like scope and a real sign-in check ([StepUp]) on a session fixture. */
abstract class ChannelRig : StoreTestBase() {
    @get:Rule val tmp = TemporaryFolder()
    val server = ChannelsServer(desk)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var role = Role.Admin
    fun gate() = Gate { role }
    private var fixture: SessionFixture? = null
    lateinit var accounts: AccountStore

    val stepUp: StepUp by lazy {
        val f = runBlocking { SessionFixture.start(tmp.newFolder()) }
        fixture = f
        f.api.user("ada"); runBlocking { f.store.bootstrap(); f.signIn("ada") }
        accounts = AccountStore(f.store)
        StepUp(accounts)
    }

    @After fun stopFixture() { runCatching { fixture?.server?.close() }; scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }

    fun asked() = runBlocking { withTimeout(5000) { while (accounts.reauthPrompt.value == null) delay(10) } }
}
