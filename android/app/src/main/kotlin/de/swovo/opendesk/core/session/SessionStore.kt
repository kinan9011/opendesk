package de.swovo.opendesk.core.session

import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.instance.InstanceResolver
import de.swovo.opendesk.core.model.AuthConfig
import de.swovo.opendesk.core.model.Me
import de.swovo.opendesk.core.model.Membership
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.model.Workspace
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiError
import de.swovo.opendesk.core.net.MemoryRefreshSlot
import de.swovo.opendesk.core.net.RefreshTokenSlot
import de.swovo.opendesk.core.net.UserFacing
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.storage.TokenVault
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Makes the client for an account (or a sign-in): one per account for the app's life, so one refresh at a time rotates its token. */
fun interface ClientFactory {
    fun create(instance: Instance, slot: RefreshTokenSlot, onSignedOut: suspend (ApiClient) -> Unit): ApiClient
}

sealed interface Phase {
    data object Launching : Phase
    data object SignedOut : Phase
    data class Unreachable(val message: String) : Phase
    data object NeedsWorkspace : Phase
    data object Ready : Phase
}

data class SessionState(
    val phase: Phase = Phase.Launching,
    /** The open account's server, or the last one used while signed out. */
    val instance: Instance = Instance.CLOUD,
    val authConfig: AuthConfig? = null,
    val user: User? = null,
    val memberships: List<Membership> = emptyList(),
    val workspace: Membership? = null,
    /** Every account on this phone, in the order they were added. */
    val accounts: List<DeviceAccount> = emptyList(),
    val activeAccountId: String? = null,
    /** The server said the password in use no longer meets its rules: ask for a new one. */
    val passwordChangeRequested: Boolean = false,
) {
    val role: Role get() = workspace?.role ?: Role.Viewer
    val activeAccount: DeviceAccount? get() = accounts.firstOrNull { it.id == activeAccountId }
}

class SignInException(val kind: Kind) : Exception(
    when (kind) {
        Kind.TooManyAccounts -> "You're signed in to ${AccountKeyring.MAX_ACCOUNTS} accounts, the most this app holds. Sign out of one, then try again."
        Kind.HumanCheckUnavailable -> "This server checks sign-ins with a captcha the app can't show. Use another sign-in option, or sign in on the web."
        Kind.HumanCheckMissing -> "Complete the check first."
        Kind.NoRefreshToken -> "This server can't keep the Android app signed in yet. Ask its admin to update opendesk, then sign in again."
    },
), UserFacing {
    enum class Kind { TooManyAccounts, HumanCheckUnavailable, HumanCheckMissing, NoRefreshToken }
}

/**
 * The accounts signed in on this phone, the open one (its person, server and workspace), and
 * moving between them. Each account keeps its own session: a refresh token sealed under its own
 * record and one [ApiClient] for the app's life. Accounts may be on different servers. Every
 * change runs one at a time.
 */
class SessionStore(
    private val keyring: AccountKeyring,
    private val vault: TokenVault,
    private val prefs: Prefs,
    private val factory: ClientFactory,
    private val resolver: InstanceResolver,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    /** The open account's client (a client on the chosen server while signed out). */
    @Volatile var api: ApiClient = factory.create(Instance.CLOUD, MemoryRefreshSlot()) { }
        private set

    /** Start everything that belongs to a workspace. */
    @Volatile var onReady: ((Membership) -> Unit)? = null
    /** Stop everything that belongs to the open account. */
    @Volatile var onLeave: (() -> Unit)? = null
    /** An account left this phone (signed out, expired or deleted); [remaining] are the accounts still here. */
    @Volatile var onAccountEnded: ((account: DeviceAccount, remaining: List<DeviceAccount>) -> Unit)? = null

    /** Before an account's session is ended on the server: its phone's push device can be removed with the account still signed in. */
    @Volatile var onBeforeRevoke: (suspend (account: DeviceAccount, client: ApiClient) -> Unit)? = null

    private val lock = Mutex()
    private val clients = mutableMapOf<String, ApiClient>()
    private val configs = mutableMapOf<String, AuthConfig>()

    // MARK: Launch

    suspend fun bootstrap() = lock.withLock { bootstrapLocked() }

    suspend fun retryLaunch() = lock.withLock {
        mutableState.update { it.copy(phase = Phase.Launching) }
        bootstrapLocked()
    }

    private suspend fun bootstrapLocked() {
        val saved = keyring.load()
        val start = prefs.instance() ?: Instance.CLOUD
        mutableState.update { it.copy(accounts = saved.accounts, instance = start) }
        api = factory.create(start, MemoryRefreshSlot()) { }
        val target = saved.accounts.firstOrNull { it.id == saved.active } ?: saved.accounts.firstOrNull()
        if (target == null) {
            mutableState.update { it.copy(phase = Phase.SignedOut) }
            return
        }
        openLocked(client(target), target)
    }

    // MARK: Accounts

    /** The client for [account]: one for the app's life. */
    fun client(account: DeviceAccount): ApiClient =
        clients.getOrPut(account.id) { makeClient(account) }

    private fun makeClient(account: DeviceAccount) =
        factory.create(account.instance, vault.slot(account.tokenKey), ::sessionExpired)

    /** A client for a sign-in: its refresh token stays in memory until the account is known and filed. */
    fun newSignInClient(instance: Instance): ApiClient = factory.create(instance, MemoryRefreshSlot()) { }

    /** Another server's sign-in options (its push mode), cached per server. */
    suspend fun authConfig(instance: Instance): AuthConfig? {
        configs[instance.storageKey]?.let { return it }
        val config = try {
            resolver.authConfig(instance.apiUrl)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            return null
        }
        configs[instance.storageKey] = config
        return config
    }

    /** The server the signed-out screen offers; kept for the next launch. */
    suspend fun rememberInstance(instance: Instance, config: AuthConfig?) {
        prefs.setInstance(instance)
        config?.let { configs[instance.storageKey] = it }
        mutableState.update { if (it.phase == Phase.SignedOut) it.copy(instance = instance, authConfig = config ?: configs[instance.storageKey]) else it }
    }

    /** Opens another signed-in account: everything of the open one stops, and the next starts fresh. */
    suspend fun switchAccount(id: String) = lock.withLock {
        val account = mutableState.value.accounts.firstOrNull { it.id == id } ?: return@withLock
        val current = mutableState.value
        if (id == current.activeAccountId && current.phase == Phase.Ready) return@withLock
        onLeave?.invoke()
        openLocked(client(account), account)
    }

    /** Loads who [client] signs in as (refreshing its session first), and enters its workspace. A server out of reach leaves the account chosen, on the unreachable screen. */
    private suspend fun openLocked(client: ApiClient, account: DeviceAccount) {
        api = client
        mutableState.update {
            it.copy(
                phase = Phase.Launching, instance = client.instance, authConfig = configs[client.instance.storageKey],
                user = null, memberships = emptyList(), workspace = null, activeAccountId = account.id,
            )
        }
        persistLocked()
        try {
            val me: Me = client.get("v1/me", workspace = WorkspaceScope.None)
            adoptLocked(client, me, null)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiError) {
            if (error is ApiError.SignedOut || (error is ApiError.Problem && (error.status == 401 || error.status == 403))) {
                removeLocked(account, revoke = false)
            } else {
                mutableState.update { it.copy(phase = Phase.Unreachable(error.userMessage)) }
            }
        }
    }

    /**
     * A sign-in finished: the new session becomes an account and opens. Signing in again to an
     * account already here ends its earlier session, as a browser does. More than five accounts
     * are refused and the new session is ended.
     */
    // ponytail: runs to the end whoever called it. The sign-in screen leaves composition when the phase turns Launching, which cancels its scope; a cancelled filing would leave the phase on Launching for good.
    suspend fun signedIn(client: ApiClient, config: AuthConfig?) = withContext(NonCancellable) { lock.withLock {
        val me: Me = try {
            client.get("v1/me", workspace = WorkspaceScope.None)
        } catch (error: Exception) {
            client.signOut()
            throw error
        }
        val id = DeviceAccount.id(client.instance, me.user.id)
        val held = mutableState.value.accounts.firstOrNull { it.id == id }
        if (held != null) {
            val earlier = clients.remove(id) ?: makeClient(held)
            if (earlier !== client) {
                if (id == mutableState.value.activeAccountId) onLeave?.invoke()
                earlier.signOut()
            }
        } else if (mutableState.value.accounts.size >= AccountKeyring.MAX_ACCOUNTS) {
            client.signOut()
            throw SignInException(SignInException.Kind.TooManyAccounts)
        }
        client.setSignedOutHandler(::sessionExpired)
        onLeave?.invoke()
        mutableState.update { it.copy(phase = Phase.Launching) }
        try {
            adoptLocked(client, me, config)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // The form is gone by now: the retry screen is where this failure shows, and its retry reopens whatever was filed.
            mutableState.update { it.copy(phase = Phase.Unreachable(error.userMessage)) }
            throw error
        }
    } }

    /** Files [client]'s account (its token sealed under its own record) without opening it. */
    private suspend fun fileLocked(client: ApiClient, me: Me): DeviceAccount {
        val id = DeviceAccount.id(client.instance, me.user.id)
        val existing = mutableState.value.accounts.firstOrNull { it.id == id }
        val account = existing?.refreshed(me) ?: DeviceAccount.from(client.instance, me)
        client.bind(vault.slot(account.tokenKey))
        clients[account.id] = client
        mutableState.update { s ->
            s.copy(accounts = if (existing != null) s.accounts.map { if (it.id == id) account else it } else s.accounts + account)
        }
        persistLocked()
        return account
    }

    /** Makes [client]'s account the open one and enters its workspace. */
    private suspend fun adoptLocked(client: ApiClient, me: Me, config: AuthConfig?) {
        val account = fileLocked(client, me)
        api = client
        val key = client.instance.storageKey
        config?.let { configs[key] = it }
        mutableState.update {
            it.copy(
                instance = client.instance, authConfig = configs[key], activeAccountId = account.id,
                user = me.user, memberships = me.memberships, workspace = null,
            )
        }
        persistLocked()
        if (configs[key] == null) scope.launch { authConfig(client.instance)?.let { c -> mutableState.update { s -> if (s.instance == client.instance) s.copy(authConfig = c) else s } } }
        client.setWorkspace(null)
        enterWorkspaceLocked(account.lastWorkspaceId)
    }

    private suspend fun persistLocked() {
        val s = mutableState.value
        keyring.save(AccountKeyring.Saved(s.activeAccountId, s.accounts))
    }

    // MARK: Account and workspaces

    suspend fun loadMe() = lock.withLock { loadMeLocked() }

    private suspend fun loadMeLocked() {
        val me: Me = api.get("v1/me", workspace = WorkspaceScope.None)
        mutableState.update { s ->
            s.copy(user = me.user, memberships = me.memberships, workspace = s.workspace?.let { cur -> me.memberships.firstOrNull { it.id == cur.id } ?: cur })
        }
        val active = mutableState.value.activeAccount ?: return
        val fresh = active.refreshed(me)
        if (fresh != active) {
            mutableState.update { s -> s.copy(accounts = s.accounts.map { if (it.id == active.id) fresh else it }) }
            persistLocked()
        }
    }

    /** Reloads the account after a membership event; leaves the workspace if access is gone. */
    suspend fun membershipChanged() = lock.withLock {
        try {
            loadMeLocked()
        } catch (error: ApiError) {
            return@withLock
        }
        val s = mutableState.value
        if (s.workspace != null && s.memberships.none { it.id == s.workspace.id }) {
            mutableState.update { it.copy(workspace = null) }
            enterWorkspaceLocked(null)
        }
    }

    private suspend fun enterWorkspaceLocked(preferred: String?) {
        val memberships = mutableState.value.memberships
        val match = preferred?.let { p -> memberships.firstOrNull { it.id == p || it.workspace.slug == p } }
        when {
            match != null -> selectLocked(match)
            memberships.size == 1 -> selectLocked(memberships.first())
            else -> mutableState.update { it.copy(workspace = null, phase = Phase.NeedsWorkspace) }
        }
    }

    suspend fun select(membership: Membership) = lock.withLock { selectLocked(membership) }

    private suspend fun selectLocked(membership: Membership) {
        val account = mutableState.value.activeAccount
        api.setWorkspace(membership.id)
        mutableState.update { s ->
            s.copy(
                workspace = membership, phase = Phase.Ready,
                accounts = if (account == null) s.accounts else s.accounts.map { if (it.id == account.id) it.copy(lastWorkspaceId = membership.id) else it },
            )
        }
        persistLocked()
        onReady?.invoke(membership)
    }

    fun requirePasswordChange() { mutableState.update { it.copy(passwordChangeRequested = true) } }
    fun passwordChanged() { mutableState.update { it.copy(passwordChangeRequested = false) } }

    /** Back to the picker (switching workspaces). */
    fun chooseWorkspace() { mutableState.update { it.copy(phase = Phase.NeedsWorkspace) } }

    suspend fun createWorkspace(name: String) {
        val created: Workspace = api.post("v1/workspaces", jsonBody("name" to name), WorkspaceScope.None)
        lock.withLock {
            loadMeLocked()
            val membership = mutableState.value.memberships.firstOrNull { it.id == created.id } ?: Membership(created, Role.Owner)
            selectLocked(membership)
        }
    }

    /** Keeps what the app remembers about the open account (its push digest and device) in the sealed record. */
    suspend fun updateAccount(id: String, change: (DeviceAccount) -> DeviceAccount) = lock.withLock {
        mutableState.update { s -> s.copy(accounts = s.accounts.map { if (it.id == id) change(it) else it }) }
        persistLocked()
    }

    // MARK: Ending

    /** Signs out of the open account. The next account opens, or sign-in when none is left. */
    suspend fun signOut() = lock.withLock { signOutLocked() }

    private suspend fun signOutLocked() {
        val account = mutableState.value.activeAccount
        if (account != null) {
            removeLocked(account, revoke = true)
        } else {
            // Nothing filed yet: a launch that couldn't reach the server.
            onLeave?.invoke()
            api.signOut()
            resetLocked(mutableState.value.instance)
        }
    }

    /** Signs out of one account, open or not. */
    suspend fun signOut(account: DeviceAccount) = lock.withLock { removeLocked(account, revoke = true) }

    /** Signs out of every account on this phone. */
    suspend fun signOutAll() = lock.withLock {
        for (account in mutableState.value.accounts.filter { it.id != mutableState.value.activeAccountId }) removeLocked(account, revoke = true)
        signOutLocked()
    }

    suspend fun deleteAccount(password: String?, code: String?) {
        api.delete(
            "v1/me",
            jsonBody("password" to password?.takeIf { it.isNotEmpty() }, "code" to code?.takeIf { it.isNotEmpty() }),
            WorkspaceScope.None,
        )
        lock.withLock {
            val account = mutableState.value.activeAccount
            if (account != null) {
                removeLocked(account, revoke = false)
            } else {
                onLeave?.invoke()
                api.clearTokens()
                resetLocked(mutableState.value.instance)
            }
        }
    }

    /** The server refused an account's session (revoked, expired or replayed). */
    private fun sessionExpired(client: ApiClient) {
        scope.launch {
            lock.withLock {
                val s = mutableState.value
                val account = s.accounts.firstOrNull { clients[it.id] === client }
                if (account != null) {
                    removeLocked(account, revoke = false)
                } else if (client === api && s.activeAccountId == null && s.phase != Phase.SignedOut) {
                    onLeave?.invoke()
                    resetLocked(client.instance)
                }
            }
        }
    }

    /**
     * Takes an account off this phone: ends its session on the server when [revoke] (which also
     * removes its push device), wipes its token and record, and opens the next account when it was the open one.
     */
    private suspend fun removeLocked(account: DeviceAccount, revoke: Boolean) {
        val before = mutableState.value.accounts
        val index = before.indexOfFirst { it.id == account.id }
        if (index < 0) return
        val wasActive = account.id == mutableState.value.activeAccountId
        val remaining = before.filterIndexed { i, _ -> i != index }
        val client = clients.remove(account.id) ?: makeClient(account)
        val next = remaining.getOrNull(minOf(index, remaining.size - 1))
        mutableState.update { it.copy(accounts = remaining) }
        // Told while the open id still names the account, when it was the open one.
        onAccountEnded?.invoke(account, remaining)
        if (wasActive) {
            mutableState.update { it.copy(activeAccountId = next?.id, phase = Phase.Launching) }
            onLeave?.invoke()
        }
        persistLocked()
        if (revoke) {
            onBeforeRevoke?.invoke(account, client)
            client.signOut()
        } else {
            client.clearTokens()
        }
        if (!wasActive) return
        if (next != null) openLocked(client(next), next) else resetLocked(account.instance)
    }

    private suspend fun resetLocked(ended: Instance) {
        mutableState.update {
            it.copy(phase = Phase.SignedOut, passwordChangeRequested = false, user = null, memberships = emptyList(), workspace = null, activeAccountId = null, authConfig = configs[ended.storageKey], instance = ended)
        }
        persistLocked()
        api.setWorkspace(null)
        prefs.setInstance(ended)
    }
}
