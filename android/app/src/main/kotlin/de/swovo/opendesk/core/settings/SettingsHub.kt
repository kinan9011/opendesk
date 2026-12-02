package de.swovo.opendesk.core.settings

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.eventForOtherWorkspace
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

/** A store the hub owns: it hears events, saves what was typed when the account or workspace is left, and stops with its key. */
interface SettingsStore {
    fun handle(update: RealtimeUpdate) {}
    suspend fun flushForLeave() {}
    fun stop() {}
}

/**
 * Everything the settings pages hold for the open account, workspace and role: their stores, the gate, the typed forms. It is bound to one
 * `(account, workspace, role)` key: [ensure] with another key (a switch of workspace fires only `onReady`; a role change arrives by
 * `membershipChanged`) forgets all of it first, so nothing of one workspace shows in another, a form opened under the old role closes, and a
 * workspace that is not one of the person's memberships is refused, so no request is made for it. Events of another workspace are dropped.
 */
class SettingsHub(
    private val account: () -> DeviceAccount?,
    private val workspace: () -> String?,
    private val role: () -> Role,
) {
    val gate = Gate(role)
    /** Moves whenever the hub starts for a new key or is reset: a screen that holds a store of an earlier key asks again. */
    val epoch = MutableStateFlow(0)
    private val stores = ConcurrentHashMap<String, SettingsStore>()
    @Volatile private var key: String? = null
    @Volatile private var api: ApiClient? = null
    @Volatile var bound: Bound? = null
        private set

    val workspaceId: String? get() = bound?.workspaceId

    /** Starts for the key once; false when [workspaceId] is not one of [memberships] or is not an id. */
    @Synchronized fun ensure(api: ApiClient, owner: DeviceAccount, workspaceId: String, memberships: Set<String>, roleNow: Role): Boolean {
        if (workspaceId !in memberships || !Ids.ok(workspaceId)) return false
        val next = "${owner.id}|$workspaceId|${roleNow.name}"
        if (next == key) return true
        reset()
        key = next
        this.api = api
        bound = Bound(owner, workspaceId, account, workspace)
        epoch.value++
        return true
    }

    /** Forgets everything (an account, a workspace or the role ended). Typed text is sealed first by [flushJobs]. */
    @Synchronized fun reset() {
        key = null; api = null; bound = null
        stores.values.forEach { runCatching { it.stop() } }
        stores.clear()
        gate.clear()
        epoch.value++
    }

    /** The store of one page for the current key, made on first use. */
    @Suppress("UNCHECKED_CAST")
    fun <S : SettingsStore> store(name: String, make: (ApiClient, Bound) -> S): S? {
        val client = api ?: return null
        val b = bound ?: return null
        return stores.getOrPut(name) { make(client, b) } as S
    }

    fun handle(update: RealtimeUpdate) {
        if (update is RealtimeUpdate.Event && eventForOtherWorkspace(update.envelope.workspaceId, bound?.workspaceId)) return
        stores.values.forEach { it.handle(update) }
    }

    fun flushJobs(): List<suspend () -> Unit> = stores.values.map { s -> suspend { s.flushForLeave() } }
}
