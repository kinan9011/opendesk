package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.support.Clock
import de.swovo.opendesk.core.support.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The sound and the buzz of a chat alert; the app plays them, tests record them. */
fun interface AlertSink { fun alert(reminder: Boolean, quiet: Boolean) }

data class ChatAlertsState(val banner: Ticket? = null, val waiting: List<Ticket> = emptyList(), val quiet: Boolean = false)

/**
 * Live chat alerts (the web's `useWaitingAlerts`): when a visitor starts waiting for a person while the app is in front, a short
 * alert and a banner; while anyone still waits, a softer reminder once a minute. Chats waiting when the app starts are taken in
 * silently. The sound can be muted; the banner stays. Events drive it; the only timer is the minute reminder, set while someone waits.
 * Whether Ollie's chat agent is on (which the iOS wait rule also reads) arrives with the AI work (W3): until then every unassigned
 * chat that is waiting counts.
 */
class ChatAlertsStore(
    private val scope: CoroutineScope,
    private val sink: AlertSink = AlertSink { _, _ -> },
    private val clock: Clock = SystemClock,
    private val visibleTicket: () -> String? = { null },
    private val reminderMs: Long = 60_000,
    private val bannerMs: Long = 7_000,
) {
    private val mutable = MutableStateFlow(ChatAlertsState())
    val state: StateFlow<ChatAlertsState> = mutable.asStateFlow()
    private var api: ApiClient? = null
    private val chats = LinkedHashMap<String, Ticket>()
    private var alerted = emptySet<String>()
    private var seeded = false
    @Volatile var active = true
    private var lastAlertMs: Long? = null
    private var reminder: Job? = null
    private var hide: Job? = null

    fun setQuiet(value: Boolean) { mutable.update { it.copy(quiet = value) } }

    fun start(api: ApiClient, quiet: Boolean = false) {
        stop()
        this.api = api
        mutable.value = ChatAlertsState(quiet = quiet)
        scope.launch { load() }
    }

    fun stop() {
        reminder?.cancel(); hide?.cancel()
        api = null
        synchronized(chats) { chats.clear() }
        alerted = emptySet(); seeded = false; lastAlertMs = null
        mutable.update { it.copy(banner = null, waiting = emptyList()) }
    }

    private suspend fun load() {
        val client = api ?: return
        val page = try {
            client.get<Page<Ticket>>("v1/tickets", mapOf("channel" to "chat", "status" to "open,pending", "assignee" to "none", "limit" to "50"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            seeded = true
            return
        }
        // The page is the truth: a chat that was assigned or closed meanwhile is no longer waiting.
        synchronized(chats) { chats.clear(); for (t in page.data) chats[t.id] = t }
        evaluate()
    }

    fun handle(update: RealtimeUpdate) {
        if (api == null) return
        when (update) {
            RealtimeUpdate.Resync -> scope.launch { load() }
            is RealtimeUpdate.Event -> when (update.envelope.type) {
                "ticket.created", "ticket.updated" -> {
                    val ticket = update.envelope.member("ticket", Ticket.serializer())?.takeIf { it.channel == Channel.Chat } ?: return
                    synchronized(chats) { chats[ticket.id] = ticket }
                    evaluate()
                }
                "ticket.deleted", "ticket.hidden" -> update.envelope.string("ticket_id")?.let { id -> synchronized(chats) { chats.remove(id) }; evaluate() }
            }
        }
    }

    private fun isWaiting(t: Ticket) = t.channel == Channel.Chat && t.assignee == null && !t.spam && !t.status.isDone && t.waitingSince != null

    private fun evaluate() {
        val now = clock.nowMs()
        val urgent = synchronized(chats) { chats.values.filter(::isWaiting) }.sortedBy { InboxStore.ms(it.waitingSince) }
        val ids = urgent.map { it.id }.toSet()
        alerted = alerted.intersect(ids)
        mutable.update { s -> s.copy(waiting = urgent, banner = s.banner?.takeIf { it.id in ids }) }
        if (!seeded) {
            // What waited before the app started is no news.
            alerted = ids; seeded = true
            scheduleReminder(urgent.isNotEmpty())
            return
        }
        val fresh = urgent.filter { it.id !in alerted && it.id != visibleTicket() }
        alerted = alerted + ids
        val first = fresh.firstOrNull()
        if (first != null && active) {
            lastAlertMs = now
            sink.alert(reminder = false, quiet = mutable.value.quiet)
            show(first)
        } else if (urgent.isEmpty()) {
            lastAlertMs = null
        }
        scheduleReminder(urgent.isNotEmpty())
    }

    /** A softer alert every minute while someone still waits and the app is in front. */
    private fun scheduleReminder(anyWaiting: Boolean) {
        reminder?.cancel()
        if (!anyWaiting) return
        reminder = scope.launch {
            delay(reminderMs)
            if (active && api != null && mutable.value.waiting.isNotEmpty()) {
                lastAlertMs = clock.nowMs()
                sink.alert(reminder = true, quiet = mutable.value.quiet)
            }
            if (api != null) scheduleReminder(mutable.value.waiting.isNotEmpty())
        }
    }

    private fun show(ticket: Ticket) {
        mutable.update { it.copy(banner = ticket) }
        hide?.cancel()
        hide = scope.launch { delay(bannerMs); hideBanner() }
    }

    fun hideBanner() { hide?.cancel(); mutable.update { it.copy(banner = null) } }
}
