package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.NotificationPrefs
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings the demo's agent reads and writes, and the admin writes it refuses (`403 forbidden`), as the server does. Strict: every route is served. */
class DemoSettingsAreaTest {
    private val rig = DemoRig(DemoBackend.create(strict = true))
    private fun get(path: String) = rig.raw("GET", path).use { it.body.string() }
    private fun code(r: okhttp3.Response) = r.use { it.code }

    @Test fun adminRoutesAnswer403AndNothingChanges() {
        val before = get("workspace")
        val writes = listOf("PATCH workspace", "POST tags", "PATCH tags/tag-bug", "DELETE tags/tag-bug", "POST tag-groups", "POST custom-fields", "POST sla-policies", "PATCH sla-policies/sla-1", "DELETE sla-policies/sla-1", "PUT business-hours", "PUT sidebar/starter", "DELETE sidebar/starter", "POST teams", "DELETE teams/team-support", "POST invitations", "DELETE members/usr-demo-2", "PATCH members/usr-demo-2", "POST api-keys", "POST webhooks", "POST automations", "PUT assignment", "PUT triage")
        for (w in writes) {
            val (method, path) = w.split(' ')
            rig.raw(method, path, if (method == "DELETE") null else "{}").use {
                assertEquals(w, 403, it.code)
                assertEquals(w, "forbidden", ApiJson.parseToJsonElement(it.body.string()).jsonObject["code"]!!.jsonPrimitive.content)
            }
        }
        assertEquals(before, get("workspace"))
    }

    @Test fun theWorkspacePagesAnAgentMayReadAreServed() {
        assertTrue(get("workspace").contains("Cedar Works"))
        assertTrue(get("sla-policies").contains("Standard"))
        assertTrue(get("business-hours").contains("Europe/Berlin"))
        assertEquals("""{"space":null}""", get("sidebar/starter"))
        assertEquals("""{"data":[]}""", get("tag-groups"))
    }

    @Test fun theProfileNameAndTimeFormatAreKeptAndBadValuesAreRefused() {
        rig.raw("PATCH", "me", """{"name":"Sam R.","time_format":"24h"}""").use {
            val u = ApiJson.decodeFromString(User.serializer(), it.body.string())
            assertEquals("Sam R.", u.name); assertEquals("24h", u.timeFormat)
        }
        assertEquals(422, code(rig.raw("PATCH", "me", """{"name":" "}""")))
        assertEquals(422, code(rig.raw("PATCH", "me", """{"time_format":"13h"}""")))
    }

    @Test fun availabilityIsKeptOnTheMemberAndRefusesWhatIsNotAState() {
        rig.raw("PATCH", "members/me/availability", """{"availability":"away"}""").use { assertTrue(it.body.string().contains("away")) }
        assertTrue(get("members").contains("\"availability\":\"away\""))
        assertEquals(422, code(rig.raw("PATCH", "members/me/availability", """{"availability":"busy"}""")))
    }

    @Test fun notificationPreferencesMergeOnlyWhatWasSent() {
        val before = ApiJson.decodeFromString(NotificationPrefs.serializer(), get("me/notification-preferences"))
        rig.raw("PATCH", "me/notification-preferences", """{"types":[{"type":"assigned","email":false}]}""").close()
        val after = ApiJson.decodeFromString(NotificationPrefs.serializer(), get("me/notification-preferences"))
        assertFalse(after.types.first { it.type == "assigned" }.email)
        assertEquals(before.types.first { it.type == "assigned" }.push, after.types.first { it.type == "assigned" }.push)
        assertEquals(before.types.filter { it.type != "assigned" }, after.types.filter { it.type != "assigned" })
        rig.raw("PATCH", "me/notification-preferences", """{"email_cadence":"daily","paused_until":""}""").close()
        assertEquals("daily", ApiJson.decodeFromString(NotificationPrefs.serializer(), get("me/notification-preferences")).emailCadence)
    }

    @Test fun theTestEmailIsRefusedWithACodeBecauseTheDemoSendsNone() {
        rig.raw("POST", "me/notification-preferences/test", "{}").use {
            assertEquals(422, it.code)
            assertEquals("demo_sends_no_email", ApiJson.parseToJsonElement(it.body.string()).jsonObject["code"]!!.jsonPrimitive.content)
        }
    }

    @Test fun shortcutsAreReplacedWholeAndNeedTheirBindings() {
        rig.raw("PUT", "me/shortcuts", """{"bindings":{"reply":"r"}}""").close()
        assertTrue(get("me/shortcuts").contains("\"reply\":\"r\""))
        assertEquals(422, code(rig.raw("PUT", "me/shortcuts", "{}")))
    }

    @Test fun savedRepliesAreCreatedEditedAndDeletedAndAGoneOneIs404() {
        val made = rig.raw("POST", "saved-replies", """{"title":"Hello","shortcut":"hi","body_html":"<p>Hi!</p>"}""").use { ApiJson.decodeFromString(SavedReply.serializer(), it.body.string()) }
        assertEquals("hi", made.shortcut)
        rig.raw("PATCH", "saved-replies/${made.id}", """{"title":"Hello again"}""").close()
        assertTrue(get("saved-replies").contains("Hello again"))
        assertEquals(422, code(rig.raw("POST", "saved-replies", """{"title":""}""")))
        assertEquals(204, code(rig.raw("DELETE", "saved-replies/${made.id}")))
        assertEquals(404, code(rig.raw("DELETE", "saved-replies/${made.id}")))
        assertEquals(404, code(rig.raw("PATCH", "saved-replies/nope", """{"title":"x"}""")))
    }

    @Test fun aViewCanBeRenamedAndDeletedAndABlankNameIsRefused() {
        rig.raw("PATCH", "views/view-urgent", """{"name":"Hot"}""").close()
        assertTrue(get("views").contains("Hot"))
        assertEquals(422, code(rig.raw("PATCH", "views/view-urgent", """{"name":" "}""")))
        assertEquals(204, code(rig.raw("DELETE", "views/view-urgent")))
        assertFalse(get("views").contains("Hot"))
    }
}
