package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.NotifChannel
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.NotificationPrefs
import de.swovo.opendesk.core.model.on
import de.swovo.opendesk.core.model.with
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Clock
import de.swovo.opendesk.core.support.Ids
import de.swovo.opendesk.core.support.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class NotificationPrefsState(val prefs: NotificationPrefs? = null, val loaded: Boolean = false, val error: String? = null, val notice: String? = null)

/**
 * What the person hears, per type and channel for this workspace, and the account's email schedule and pause. A switch shows at once and is sent as a
 * change of that one value; a refused one puts back only that value, and only while it still holds the shown copy (lesson 10).
 */
class NotificationPrefsStore(private val api: ApiClient, private val bound: Bound, private val clock: Clock = SystemClock) : SettingsStore {
    private val mutable = MutableStateFlow(NotificationPrefsState())
    val state: StateFlow<NotificationPrefsState> = mutable.asStateFlow()
    private val path = "v1/me/notification-preferences"
    @Volatile private var generation = 0

    suspend fun load() {
        val gen = ++generation
        try {
            val prefs: NotificationPrefs = api.get(path, emptyMap(), bound.scope)
            if (gen == generation && bound.live()) mutable.value = NotificationPrefsState(prefs, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    override fun handle(update: RealtimeUpdate) { /* a resync is read again by the page when it opens; the preferences have no event of their own */ }

    private fun swap(change: (NotificationPrefs) -> NotificationPrefs) { val cur = mutable.value; cur.prefs?.let { mutable.value = cur.copy(prefs = change(it), notice = null) } }

    /** One channel of one type. */
    suspend fun setChannel(type: String, channel: NotifChannel, value: Boolean): String? {
        val before = mutable.value.prefs?.types?.firstOrNull { it.type == type } ?: return null
        if (before.on(channel) == value) return null
        val shown = before.with(channel, value)
        swap { p -> p.copy(types = p.types.map { if (it.type == type) shown else it }) }
        return send(buildJsonObject { put("types", buildJsonArray { add(buildJsonObject { put("type", type); put(channel.wire, value) }) }) }) {
            // Put back this value only, and only while it is still the one shown.
            swap { p -> p.copy(types = p.types.map { if (it.type == type && it.on(channel) == value) it.with(channel, before.on(channel)) else it }) }
        }
    }

    suspend fun setTeamNotify(id: String, value: Boolean): String? {
        if (!Ids.ok(id)) return null
        val before = mutable.value.prefs?.teams?.firstOrNull { it.id == id } ?: return null
        if (before.notify == value) return null
        swap { p -> p.copy(teams = p.teams.map { if (it.id == id) it.copy(notify = value) else it }) }
        return send(buildJsonObject { put("teams", buildJsonArray { add(buildJsonObject { put("id", id); put("notify", value) }) }) }) {
            swap { p -> p.copy(teams = p.teams.map { if (it.id == id && it.notify == value) it.copy(notify = before.notify) else it }) }
        }
    }

    suspend fun setCadence(cadence: String): String? {
        if (NotificationPrefs.CADENCES.none { it.first == cadence }) return null
        val before = mutable.value.prefs?.emailCadence ?: return null
        if (before == cadence) return null
        swap { it.copy(emailCadence = cadence) }
        return send(buildJsonObject { put("email_cadence", cadence) }) { swap { if (it.emailCadence == cadence) it.copy(emailCadence = before) else it } }
    }

    suspend fun setDigestHour(hour: Int): String? {
        if (hour !in 0..23) return null
        val before = mutable.value.prefs?.digestHour ?: return null
        if (before == hour) return null
        swap { it.copy(digestHour = hour) }
        return send(buildJsonObject { put("digest_hour", hour) }) { swap { if (it.digestHour == hour) it.copy(digestHour = before) else it } }
    }

    suspend fun setTimezone(zone: String): String? {
        if (zone.isBlank() || zone.length > 64 || zone !in java.util.TimeZone.getAvailableIDs()) return "Pick a time zone from the list."
        val before = mutable.value.prefs?.timezone ?: return null
        if (before == zone) return null
        swap { it.copy(timezone = zone) }
        return send(buildJsonObject { put("timezone", zone) }) { swap { if (it.timezone == zone) it.copy(timezone = before) else it } }
    }

    /** Pauses every email, push and desktop notification for [days] (1 to 30: the server's own cap), or resumes with `null`. */
    suspend fun pause(days: Int?): String? {
        if (days != null && days !in 1..30) return null
        val until = days?.let { DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(clock.nowMs()).plusSeconds(days * 86_400L - 60).atOffset(ZoneOffset.UTC)) }
        val before = mutable.value.prefs?.pausedUntil
        swap { it.copy(pausedUntil = until) }
        return send(buildJsonObject { put("paused_until", until ?: "") }) { swap { if (it.pausedUntil == until) it.copy(pausedUntil = before) else it } }
    }

    suspend fun resubscribe(): String? = run {
        try {
            val prefs: NotificationPrefs = api.post("$path/resubscribe", null, bound.scope)
            if (bound.live()) mutable.value = mutable.value.copy(prefs = prefs, notice = null)
            null
        } catch (cancelled: CancellationException) { throw cancelled } catch (error: Throwable) { error.userMessage }
    }

    suspend fun sendTest(): String? = try {
        api.post<EmptyBody>("$path/test", null, bound.scope)
        mutable.value = mutable.value.copy(notice = "A test email is on its way.")
        null
    } catch (cancelled: CancellationException) { throw cancelled } catch (error: Throwable) { error.userMessage }

    private suspend fun send(body: JsonObject, rollback: () -> Unit): String? {
        if (!bound.live()) { rollback(); return SettingsText.ENDED }
        return try {
            val answer: NotificationPrefs = api.patch(path, body, bound.scope)
            // The server's answer is adopted whole for the account-wide parts and the touched rows: the person's other switches are as they are shown.
            if (bound.live()) mutable.value = mutable.value.copy(prefs = mutable.value.prefs?.let { cur -> merge(cur, answer, body) } ?: answer)
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            rollback()
            error.userMessage
        }
    }

    private fun merge(cur: NotificationPrefs, answer: NotificationPrefs, body: JsonObject): NotificationPrefs {
        var out = cur.copy(email = answer.email, emailVerified = answer.emailVerified, unsubscribedAt = answer.unsubscribedAt)
        if ("email_cadence" in body) out = out.copy(emailCadence = answer.emailCadence)
        if ("digest_hour" in body) out = out.copy(digestHour = answer.digestHour)
        if ("timezone" in body) out = out.copy(timezone = answer.timezone)
        if ("paused_until" in body) out = out.copy(pausedUntil = answer.pausedUntil)
        val touchedTypes = ((body["types"] as? JsonArray) ?: JsonArray(emptyList())).mapNotNull { ((it as? JsonObject)?.get("type") as? JsonPrimitive)?.content }.toSet()
        if (touchedTypes.isNotEmpty()) out = out.copy(types = out.types.map { t -> if (t.type in touchedTypes) answer.types.firstOrNull { it.type == t.type } ?: t else t })
        return out
    }
}
