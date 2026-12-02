package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class OpenRange(val start: String, val end: String)
data class Holiday(val date: String, val name: String)

/** The workspace's business hours as the server holds them (`GET /v1/business-hours`). */
data class Hours(val enabled: Boolean, val timezone: String, val schedule: Map<String, List<OpenRange>>, val holidays: List<Holiday>) {
    fun toJson(): JsonObject = buildJsonObject {
        put("enabled", enabled); put("timezone", timezone)
        put("schedule", buildJsonObject { for (d in WEEKDAYS) put(d, JsonArray((schedule[d] ?: emptyList()).map { r -> buildJsonObject { put("start", r.start); put("end", r.end) } })) })
        put("holidays", JsonArray(holidays.map { h -> buildJsonObject { put("date", h.date); put("name", h.name) } }))
    }

    companion object {
        val WEEKDAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        private fun JsonElement?.str() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        fun from(json: JsonObject): Hours {
            val schedule = (json["schedule"] as? JsonObject).orEmpty()
            return Hours(
                (json["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: false, json["timezone"].str().ifEmpty { "UTC" },
                WEEKDAYS.associateWith { d -> (schedule[d] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> OpenRange(o["start"].str(), o["end"].str()) } } },
                (json["holidays"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> Holiday(o["date"].str(), o["name"].str()) } },
            )
        }
        private fun JsonObject?.orEmpty() = this ?: JsonObject(emptyMap())
        private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())

        private val TIME = Regex("^([01][0-9]|2[0-4]):([0-5][0-9])$")
        fun minutesOf(s: String): Int? {
            val m = TIME.matchEntire(s) ?: return null
            val h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
            return if (h == 24 && mm != 0) null else h * 60 + mm
        }

        /**
         * What the server refuses (`hd.ValidateBusinessHours`, the time zone check of `update-business-hours`): a line for a person, or null. Only the parts the person
         * changed are checked ([touched]; null checks all): a value the server holds and accepted never makes a page unsaveable.
         */
        fun problem(h: Hours, touched: HoursEdit? = null, knownZone: (String) -> Boolean = { it in java.time.ZoneId.getAvailableZoneIds() && it != "Local" }): String? {
            if ((touched == null || touched.timezone != null) && (h.timezone.isEmpty() || !knownZone(h.timezone))) return "Use a time zone like Europe/Berlin."
            for (d in WEEKDAYS) {
                if (touched != null && d !in touched.days) continue
                val ranges = h.schedule[d].orEmpty()
                if (ranges.size > 3) return "At most 3 opening ranges a day."
                val spans = mutableListOf<Pair<Int, Int>>()
                for (r in ranges) {
                    val s = minutesOf(r.start); val e = minutesOf(r.end)
                    if (s == null || e == null || s % 15 != 0 || e % 15 != 0) return "Opening times are HH:MM on the quarter hour, like 09:00 or 17:30."
                    if (s >= e) return "On ${d.replaceFirstChar { it.uppercase() }}, each range must end after it starts."
                    spans += s to e
                }
                spans.sortBy { it.first }
                for (i in 1 until spans.size) if (spans[i].first < spans[i - 1].second) return "On ${d.replaceFirstChar { it.uppercase() }}, opening ranges overlap."
            }
            if (touched != null && touched.holidays == null) return null
            if (h.holidays.size > 100) return "At most 100 holidays."
            for (hol in h.holidays) {
                if (runCatching { java.time.LocalDate.parse(hol.date) }.isFailure) return "Holiday dates are YYYY-MM-DD."
                // As the server counts it: whitespace collapsed, characters (not UTF-16 units) counted.
                val name = hol.name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
                if (name.codePointCount(0, name.length) > 100 || name.any { it == '<' || it == '>' || it == '`' || it.isISOControl() }) return "Holiday names are up to 100 characters, without markup."
            }
            return null
        }
    }
}

/** What a form of the hours changed: only these parts are put over what the server holds now. */
data class HoursEdit(val enabled: Boolean? = null, val timezone: String? = null, val days: Map<String, List<OpenRange>> = emptyMap(), val holidays: List<Holiday>? = null)

data class HoursState(val hours: Hours? = null, val generation: Int = 0, val loaded: Boolean = false, val error: String? = null)

/**
 * The business hours: one object the server replaces whole (`PUT`). A save reads it fresh and puts it back with only the parts the person changed replaced,
 * so a change made on another device in a part that was not touched is not erased; a part that was touched and has changed meanwhile is refused (look again).
 */
class BusinessHoursStore(private val api: ApiClient, private val bound: Bound, private val gate: Gate) : SettingsStore {
    private val mutable = MutableStateFlow(HoursState())
    val state: StateFlow<HoursState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    val write = Capability.write(SettingsPage.BusinessHours)
    @Volatile private var generation = 0

    fun canWrite() = gate.offers(write)

    suspend fun load() {
        val gen = ++generation
        try {
            val json: JsonObject = api.get("v1/business-hours", emptyMap(), bound.scope)
            if (gen == generation && bound.live()) mutable.value = HoursState(Hours.from(json), mutable.value.generation + 1, loaded = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    suspend fun save(edit: HoursEdit, formGeneration: Int): String? {
        if (!canWrite()) return RefusalText.Write
        val now = mutable.value
        val seed = now.hours ?: return SettingsText.GONE
        if (formGeneration != now.generation) return SettingsText.CHANGED
        val result = sender.attempt {
            val fresh = Hours.from(api.get("v1/business-hours", emptyMap(), bound.scope))
            // A part the person touched that somebody else changed meanwhile is not put over theirs.
            if (edit.days.keys.any { fresh.schedule[it] != seed.schedule[it] } || (edit.holidays != null && fresh.holidays != seed.holidays)) throw Stale(fresh)
            val body = fresh.copy(
                enabled = edit.enabled ?: fresh.enabled, timezone = edit.timezone?.trim() ?: fresh.timezone,
                schedule = fresh.schedule + edit.days, holidays = edit.holidays ?: fresh.holidays,
            )
            Hours.problem(body, edit)?.let { throw Invalid(it) }
            Hours.from(api.put<JsonObject>("v1/business-hours", body.toJson(), bound.scope))
        }
        val failure = result.exceptionOrNull()
        if (failure is Stale) { adopt(failure.fresh); return SettingsText.CHANGED }
        if (failure != null) { gate.refuseFrom(write, failure); return failure.userMessage }
        result.getOrNull()?.let { adopt(it) }
        return null
    }

    private class Stale(val fresh: Hours) : Exception()

    private fun adopt(hours: Hours) { if (bound.live()) mutable.value = mutable.value.copy(hours = hours, generation = mutable.value.generation + 1) }

    override fun stop() { generation++ }
}
