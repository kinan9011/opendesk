package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.NotificationPrefs
import de.swovo.opendesk.core.model.NotificationTeamPref
import de.swovo.opendesk.core.model.NotificationTypePrefs
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.model.Workspace
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger

/**
 * What the demo's settings pages read and what an agent may write: the person's own profile, availability, notification preferences,
 * keyboard shortcuts, saved replies and views, and the workspace's pages an agent may read (General, Members, Teams, Labels, Custom fields,
 * SLA policies, Business hours). Every write the server limits to admins (`RoleAdmin`: `internal/helpdesk/tickets/settings.go`, `routing`)
 * answers `403 forbidden` here too, so a control the real role gate did not remove would still do nothing.
 */
internal class DemoSettingsArea(private val world: DemoWorld) : DemoBackend.Area {
    private val serial = AtomicInteger(100)
    private var user = DemoSeed.user
    private var shortcuts = JsonObject(emptyMap())
    private var prefs = NotificationPrefs(
        emailCadence = "instant", digestHour = 9, timezone = "Europe/Berlin", email = DemoSeed.user.email,
        types = listOf(
            NotificationTypePrefs("assigned", "tickets", email = true, push = true, desktop = true), NotificationTypePrefs("mentioned", "tickets", email = true, push = true, desktop = true),
            NotificationTypePrefs("new_ticket", "tickets", email = false, push = true, desktop = false), NotificationTypePrefs("customer_replied", "tickets", email = true, push = true, desktop = true),
            NotificationTypePrefs("team_joined", "team", email = true, push = false, desktop = false), NotificationTypePrefs("wiki_comment", "wiki", email = false, push = true, desktop = false),
        ),
        teams = world.teams.map { NotificationTeamPref(it.id, it.name, true) },
    )

    private val slaPolicies = listOf(
        policy("sla-1", "Standard", null, 60, 1440, true), policy("sla-2", "Urgent", "urgent", 15, 240, true),
    )
    private fun policy(id: String, name: String, priority: String?, first: Int, resolution: Int, businessHours: Boolean) = buildJsonObject {
        put("id", id); put("name", name); put("priority", priority?.let { JsonPrimitive(it) } ?: JsonNull); put("first_response_minutes", first); put("resolution_minutes", resolution)
        put("business_hours", businessHours); put("enabled", true); put("team_id", JsonNull)
    }

    private val hours = buildJsonObject {
        put("enabled", true); put("timezone", "Europe/Berlin")
        put("schedule", buildJsonObject {
            for (d in listOf("mon", "tue", "wed", "thu", "fri")) put(d, buildJsonArray { add(buildJsonObject { put("start", "09:00"); put("end", "17:00") }) })
            for (d in listOf("sat", "sun")) put(d, JsonArray(emptyList()))
        })
        put("holidays", buildJsonArray { add(buildJsonObject { put("date", "2026-12-25"); put("name", "Christmas Day") }) })
    }

    private fun forbidden(): Nothing = problem(403, "forbidden", "Only admins can change this.")

    /** The settings routes only an admin may write; the demo member is an agent. */
    private val adminWrites = listOf("workspace", "tags", "tag-groups", "custom-fields", "sla-policies", "business-hours", "teams", "members", "invitations", "assignment", "triage", "automations", "billing", "api-keys", "webhooks", "sidebar")

    @Synchronized
    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        // The person.
        if (call.match("PATCH", "me") != null) {
            val f = call.fields
            f.text("name")?.trim()?.let { if (it.isEmpty()) problem(422, "validation_failed", "Your name cannot be empty."); user = user.copy(name = it.take(100)) }
            f.text("time_format")?.let { if (it !in listOf("auto", "12h", "24h")) problem(422, "validation_failed", "Choose auto, 12h or 24h."); user = user.copy(timeFormat = it) }
            return one(User.serializer(), user)
        }
        if (call.match("PUT", "me/avatar") != null || call.match("DELETE", "me/avatar") != null) return one(User.serializer(), user)
        if (call.match("PATCH", "members/me/availability") != null) {
            val value = call.fields.text("availability") ?: problem(422, "validation_failed", "Choose online, away or offline.")
            val a = de.swovo.opendesk.core.model.Availability.entries.firstOrNull { it.name.equals(value, true) } ?: problem(422, "validation_failed", "Choose online, away or offline.")
            val i = world.members.indexOfFirst { it.id == DemoSeed.USER_ID }
            world.members[i] = world.members[i].copy(availability = a, presence = a)
            return one(Member.serializer(), world.members[i])
        }
        if (call.match("GET", "me/devices") != null) return obj("data" to JsonArray(emptyList()))
        if (call.match("GET", "me/shortcuts") != null) return obj("bindings" to shortcuts)
        if (call.match("PUT", "me/shortcuts") != null) {
            shortcuts = call.fields["bindings"] as? JsonObject ?: problem(422, "validation_failed", "bindings is required.")
            return obj("bindings" to shortcuts)
        }
        if (call.match("GET", "me/notification-preferences") != null) return one(NotificationPrefs.serializer(), prefs)
        if (call.match("PATCH", "me/notification-preferences") != null) {
            val f = call.fields
            (f["types"] as? JsonArray)?.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val i = prefs.types.indexOfFirst { it.type == o.text("type") }
                if (i >= 0) {
                    var t = prefs.types[i]
                    o.flag("email")?.let { t = t.copy(email = it) }; o.flag("push")?.let { t = t.copy(push = it) }; o.flag("desktop")?.let { t = t.copy(desktop = it) }
                    prefs = prefs.copy(types = prefs.types.toMutableList().also { l -> l[i] = t })
                }
            }
            (f["teams"] as? JsonArray)?.forEach { el -> val o = el as? JsonObject ?: return@forEach; prefs = prefs.copy(teams = prefs.teams.map { if (it.id == o.text("id")) it.copy(notify = o.flag("notify") ?: it.notify) else it }) }
            f.text("email_cadence")?.let { prefs = prefs.copy(emailCadence = it) }
            (f["digest_hour"] as? JsonPrimitive)?.content?.toIntOrNull()?.let { prefs = prefs.copy(digestHour = it) }
            f.text("timezone")?.let { prefs = prefs.copy(timezone = it) }
            if ("paused_until" in f) prefs = prefs.copy(pausedUntil = f.text("paused_until")?.takeIf { it.isNotEmpty() })
            return one(NotificationPrefs.serializer(), prefs)
        }
        if (call.match("POST", "me/notification-preferences/resubscribe") != null) return one(NotificationPrefs.serializer(), prefs.copy(unsubscribedAt = null))
        if (call.match("POST", "me/notification-preferences/test") != null) problem(422, "demo_sends_no_email", "The demo sends no email.")
        // Saved replies and views of the person.
        if (call.match("POST", "saved-replies") != null) {
            val f = call.fields
            val title = f.text("title")?.trim().orEmpty()
            if (title.isEmpty()) problem(422, "validation_failed", "A saved reply needs a title.")
            val made = SavedReply("sr-${serial.incrementAndGet()}", title, f.text("shortcut")?.takeIf { it.isNotEmpty() }, f.text("body_html").orEmpty())
            world.savedReplies += made
            return one(SavedReply.serializer(), made, 201)
        }
        call.match("PATCH", "saved-replies/*")?.let { id ->
            val i = world.savedReplies.indexOfFirst { it.id == id[0] }.also { if (it < 0) problem(404, "not_found", "That saved reply does not exist.") }
            var r = world.savedReplies[i]; val f = call.fields
            if ("title" in f) r = r.copy(title = f.text("title").orEmpty().trim().ifEmpty { problem(422, "validation_failed", "A saved reply needs a title.") })
            if ("shortcut" in f) r = r.copy(shortcut = f.text("shortcut")?.takeIf { it.isNotEmpty() })
            if ("body_html" in f) r = r.copy(bodyHtml = f.text("body_html").orEmpty())
            world.savedReplies[i] = r
            return one(SavedReply.serializer(), r)
        }
        call.match("DELETE", "saved-replies/*")?.let { id -> if (!world.savedReplies.removeAll { it.id == id[0] }) problem(404, "not_found", "That saved reply does not exist."); return noContent }
        call.match("PATCH", "views/*")?.let { id ->
            val i = world.views.indexOfFirst { it.id == id[0] }.also { if (it < 0) problem(404, "not_found", "That view does not exist.") }
            val name = call.fields.text("name")?.trim()
            if (name != null && name.isEmpty()) problem(422, "validation_failed", "A view needs a name.")
            world.views[i] = world.views[i].copy(name = name ?: world.views[i].name)
            return one(SavedView.serializer(), world.views[i])
        }
        call.match("DELETE", "views/*")?.let { id -> if (!world.views.removeAll { it.id == id[0] }) problem(404, "not_found", "That view does not exist."); return noContent }
        // The workspace's read-only pages.
        if (call.match("GET", "workspace") != null) return one(Workspace.serializer(), DemoSeed.memberships.first { it.id == (call.workspace ?: DemoSeed.WORKSPACE_ID) }.workspace)
        if (call.match("GET", "sidebar/starter") != null) return obj("space" to JsonNull)
        if (call.match("GET", "tag-groups") != null) return obj("data" to JsonArray(emptyList()))
        if (call.match("GET", "sla-policies") != null) return obj("data" to JsonArray(slaPolicies))
        if (call.match("GET", "business-hours") != null) return DemoBackend.Reply(200, hours)
        if (call.method != "GET" && call.path.firstOrNull() in adminWrites) forbidden()
        return null
    }
}
