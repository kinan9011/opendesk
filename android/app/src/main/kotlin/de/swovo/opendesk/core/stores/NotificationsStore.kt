package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.Membership
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

data class NotificationsState(
    val items: List<AppNotification> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadedOnce: Boolean = false,
    /** Unread here (the tab badge). */
    val unread: Int = 0,
    /** Unread across the user's workspaces (the app icon badge). */
    val badge: Int = 0,
    val unreadOnly: Boolean = false,
)

/** The signed-in person's notifications in the open workspace, and the unread count across every workspace for the badge. */
class NotificationsStore(private val scope: CoroutineScope, private val debounceMs: Long = 500) {
    private val mutable = MutableStateFlow(NotificationsState())
    val state: StateFlow<NotificationsState> = mutable.asStateFlow()

    private var api: ApiClient? = null
    private var memberships: List<Membership> = emptyList()
    private var currentWorkspace: String? = null
    private var badgeJob: Job? = null

    /** Mirrors the badge to the launcher (set by the app). */
    @Volatile var onBadge: ((Int) -> Unit)? = null

    fun start(api: ApiClient, workspaceId: String, memberships: List<Membership>) {
        this.api = api
        this.memberships = memberships
        currentWorkspace = workspaceId
        mutable.value = NotificationsState()
        scope.launch {
            load()
            refreshBadge()
        }
    }

    fun stop() {
        badgeJob?.cancel()
        api = null
        mutable.value = NotificationsState()
        onBadge?.invoke(0)
    }

    fun setUnreadOnly(value: Boolean) {
        if (mutable.value.unreadOnly == value) return
        mutable.update { it.copy(unreadOnly = value) }
        scope.launch { load() }
    }

    private fun query(extra: Map<String, String> = emptyMap()): Map<String, String> =
        buildMap { put("limit", "50"); if (mutable.value.unreadOnly) put("unread", "true"); putAll(extra) }

    suspend fun load() {
        val client = api ?: return
        mutable.update { it.copy(loading = true) }
        try {
            val page: Page<AppNotification> = client.get("v1/notifications", query())
            mutable.update { it.copy(items = page.data, nextCursor = page.nextCursor, error = null) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            mutable.update { it.copy(error = error.userMessage) }
        }
        mutable.update { it.copy(loading = false, loadedOnce = true) }
        refreshUnread()
    }

    suspend fun loadMore() {
        val client = api ?: return
        val cursor = mutable.value.nextCursor ?: return
        if (mutable.value.loadingMore) return
        mutable.update { it.copy(loadingMore = true) }
        try {
            val page: Page<AppNotification> = client.get("v1/notifications", query(mapOf("cursor" to cursor)))
            mutable.update { s ->
                val known = s.items.map { it.id }.toSet()
                s.copy(items = s.items + page.data.filter { it.id !in known }, nextCursor = page.nextCursor)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
        mutable.update { it.copy(loadingMore = false) }
    }

    private suspend fun unreadCount(client: ApiClient, workspace: WorkspaceScope = WorkspaceScope.Current): Int? = try {
        client.get<Page<AppNotification>>("v1/notifications", mapOf("unread" to "true", "limit" to "100"), workspace).data.size
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun refreshUnread() {
        val client = api ?: return
        unreadCount(client)?.let { count -> mutable.update { it.copy(unread = count) } }
    }

    /** The badge counts unread notifications in every workspace, like the server's push badge. */
    suspend fun refreshBadge() {
        val client = api ?: return
        var total = 0
        for (membership in memberships) {
            if (membership.id == currentWorkspace) {
                total += mutable.value.unread
                continue
            }
            total += unreadCount(client, WorkspaceScope.Id(membership.id)) ?: 0
        }
        if (memberships.isEmpty()) total = mutable.value.unread
        mutable.update { it.copy(badge = total) }
        onBadge?.invoke(total)
    }

    private fun scheduleBadge() {
        badgeJob?.cancel()
        badgeJob = scope.launch {
            delay(debounceMs)
            refreshUnread()
            refreshBadge()
        }
    }

    // MARK: Read state

    suspend fun markRead(notification: AppNotification) {
        if (!notification.isUnread) return
        setRead(listOf(notification.id))
        post(jsonBody("ids" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(notification.id)))))
    }

    suspend fun markRead(ticketId: String) {
        val ids = mutable.value.items.filter { it.isUnread && it.ticket?.id == ticketId }.map { it.id }
        if (ids.isEmpty()) return
        setRead(ids)
        post(jsonBody("ids" to kotlinx.serialization.json.JsonArray(ids.map(::JsonPrimitive))))
    }

    suspend fun markAllRead() {
        val now = java.time.Instant.now().toString()
        mutable.update { s ->
            val items = s.items.map { if (it.isUnread) it.copy(readAt = now) else it }
            s.copy(items = if (s.unreadOnly) emptyList() else items, unread = 0)
        }
        scheduleBadge()
        post(jsonBody("all" to true))
    }

    private suspend fun post(body: kotlinx.serialization.json.JsonElement) {
        try {
            api?.post<EmptyBody>("v1/notifications/read", body)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    private fun setRead(ids: List<String>) {
        var changed = 0
        mutable.update { s ->
            changed = 0
            s.copy(items = s.items.map { if (it.id in ids && it.isUnread) { changed++; it.copy(readAt = java.time.Instant.now().toString()) } else it })
        }
        mutable.update { it.copy(unread = maxOf(0, it.unread - changed)) }
        scheduleBadge()
    }

    // MARK: Realtime

    /** A new notification for the signed-in user (from the user channel). */
    fun received(notification: AppNotification) {
        if (mutable.value.items.any { it.id == notification.id }) return
        mutable.update { it.copy(items = listOf(notification) + it.items, unread = it.unread + if (notification.isUnread) 1 else 0) }
        scheduleBadge()
    }

    fun handle(update: RealtimeUpdate) {
        if (update is RealtimeUpdate.Resync) scope.launch { load() }
    }

    /** Pushes changed the badge while the app was in the background. */
    fun foregrounded() {
        scope.launch {
            refreshUnread()
            refreshBadge()
        }
    }
}
