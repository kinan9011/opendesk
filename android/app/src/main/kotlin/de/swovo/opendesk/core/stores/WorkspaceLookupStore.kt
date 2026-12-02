package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.CustomFieldDef
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.model.Tag
import de.swovo.opendesk.core.model.Team
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The workspace's pick lists the inbox and the ticket view need: views, teams, ticket inboxes, labels, people, saved replies, fields. */
data class WorkspaceLookups(
    val views: List<SavedView> = emptyList(),
    val teams: List<Team> = emptyList(),
    val mailboxes: List<ReplyAddress> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val members: List<Member> = emptyList(),
    val savedReplies: List<SavedReply> = emptyList(),
    val fields: List<CustomFieldDef> = emptyList(),
    val loadedOnce: Boolean = false,
) {
    /** The teams the signed-in person is on, for "My teams" filters and team inboxes kept live. */
    fun myTeamIds(me: String?): Set<String> = if (me == null) emptySet() else teams.filter { it.memberIds?.contains(me) == true }.map { it.id }.toSet()
}

/**
 * Loads each list once when an account opens and again, quietly, when an event says it changed
 * (`view.*`, `team.*`, `tag.*`, `member.*`, `saved_reply.*`, `mailbox.*`, `custom_field.*`). A list that fails to load keeps the last copy.
 */
class WorkspaceLookupStore(private val scope: CoroutineScope, private val debounceMs: Long = 600) {
    private val mutable = MutableStateFlow(WorkspaceLookups())
    val state: StateFlow<WorkspaceLookups> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private val pending = mutableSetOf<Kind>()
    private var flush: Job? = null

    private enum class Kind(val prefixes: List<String>) {
        Views(listOf("view.")), Teams(listOf("team.")), Mailboxes(listOf("mailbox.")), Tags(listOf("tag.")),
        Members(listOf("member.")), SavedReplies(listOf("saved_reply.")), Fields(listOf("custom_field.", "field."))
    }

    fun start(api: ApiClient) {
        this.api = api
        mutable.value = WorkspaceLookups()
        scope.launch {
            for (kind in Kind.entries) load(kind)
            mutable.value = mutable.value.copy(loadedOnce = true)
        }
    }

    /** The teams and the people were changed by a settings page: read them again now rather than wait for the event. */
    fun reload() {
        if (api == null) return
        scope.launch { load(Kind.Teams); load(Kind.Members) }
    }

    fun stop() {
        flush?.cancel()
        pending.clear()
        api = null
        mutable.value = WorkspaceLookups()
    }

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        val kinds = when (update) {
            RealtimeUpdate.Resync -> Kind.entries.toSet()
            is RealtimeUpdate.Event -> Kind.entries.filter { k -> k.prefixes.any { update.envelope.type.startsWith(it) } }.toSet()
        }
        if (kinds.isEmpty()) return
        synchronized(pending) { pending += kinds }
        flush?.cancel()
        flush = scope.launch {
            delay(debounceMs)
            while (true) {
                val kind = synchronized(pending) { pending.firstOrNull()?.also { pending.remove(it) } } ?: break
                try {
                    load(kind)
                } catch (cancelled: CancellationException) {
                    // A newer event restarts the round: what did not finish waits for it.
                    synchronized(pending) { pending += kind }
                    throw cancelled
                }
            }
        }
    }

    private suspend fun load(kind: Kind) {
        val client = api ?: return
        try {
            val next = when (kind) {
                Kind.Views -> mutable.value.copy(views = client.get<Page<SavedView>>("v1/views").data)
                Kind.Teams -> mutable.value.copy(teams = client.get<Page<Team>>("v1/teams").data)
                Kind.Mailboxes -> mutable.value.copy(mailboxes = client.get<Page<ReplyAddress>>("v1/mailboxes").data)
                Kind.Tags -> mutable.value.copy(tags = client.get<Page<Tag>>("v1/tags", mapOf("archived" to "false", "applies_to" to "tickets")).data)
                Kind.Members -> mutable.value.copy(members = client.get<Page<Member>>("v1/members").data)
                Kind.SavedReplies -> mutable.value.copy(savedReplies = client.get<Page<SavedReply>>("v1/saved-replies").data)
                Kind.Fields -> mutable.value.copy(fields = client.get<Page<CustomFieldDef>>("v1/custom-fields", mapOf("entity" to "ticket", "archived" to "false")).data)
            }
            if (api === client) mutable.value = mutable.value.merge(kind, next)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The last copy stays; a pick list that cannot load is empty, not an error screen.
        }
    }

    private fun WorkspaceLookups.merge(kind: Kind, next: WorkspaceLookups) = when (kind) {
        Kind.Views -> copy(views = next.views)
        Kind.Teams -> copy(teams = next.teams)
        Kind.Mailboxes -> copy(mailboxes = next.mailboxes)
        Kind.Tags -> copy(tags = next.tags)
        Kind.Members -> copy(members = next.members)
        Kind.SavedReplies -> copy(savedReplies = next.savedReplies)
        Kind.Fields -> copy(fields = next.fields)
    }
}
