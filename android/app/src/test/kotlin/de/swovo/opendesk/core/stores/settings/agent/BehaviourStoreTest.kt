package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.core.stores.settings.SettingsText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The behaviour page's store on the model server (`AgentConfigServer`, from `ai/handlers.go` 65-164 and `hd/ai.go` 116-266). */
class BehaviourStoreTest : AgentRig() {
    private val server = AgentConfigServer(desk)
    private fun store() = AgentConfigStore(desk.client, bound, gate(), scope).also { runBlocking { it.load() } }
    private fun gen(s: AgentConfigStore) = s.behaviour.state.value.generation
    private fun record(s: AgentConfigStore) = s.behaviour.state.value.record!!
    private fun topics(vararg t: String) = FieldValue.Multi(t.toList())

    @Test fun theRecordIsTheWorkspacesFeaturesAndTheModelsAreRead() {
        val s = store()
        assertEquals(20, record(s)["widget_max_replies"]!!.jsonPrimitive.content.toInt())
        assertEquals(true, s.behaviour.state.value.available)
        assertEquals(listOf("fast-1" to "Fast one", "big-2" to "Big two"), s.models.value.items)
        assertTrue(s.models.value.loaded)
        assertNull(s.models.value.error)
    }

    @Test fun aSwitchSendsOnlyItsKey() = runBlocking {
        val s = store()
        assertNull(s.save(mapOf("widget_answers" to FieldValue.Flag(true), "widget_collect_email" to FieldValue.Flag(true), "widget_max_replies" to FieldValue.Whole(20)), gen(s)))
        assertEquals("""{"widget_answers":true}""", server.writes.last().removePrefix("PATCH "))
        assertEquals("the record is what the server answered", true, (record(s)["widget_answers"] as JsonPrimitive).booleanOrNull)
    }

    @Test fun anUnchangedFormSendsNothingAndTheAnswerFeedsTheNextDiff() = runBlocking {
        val s = store()
        assertNull(s.save(mapOf("widget_answers" to FieldValue.Flag(false)), gen(s)))
        assertTrue(server.writes.isEmpty())
        assertNull(s.save(mapOf("widget_answers" to FieldValue.Flag(true)), gen(s)))
        assertNull(s.save(mapOf("widget_answers" to FieldValue.Flag(true)), gen(s)))
        assertEquals(1, server.writes.size)
    }

    @Test fun theCapIsRefusedOutsideZeroToTenThousandAndSentAsTyped() = runBlocking {
        val s = store()
        for (bad in listOf(-1.0, 10000.01, Double.NaN)) assertNotNull(bad.toString(), s.save(mapOf("widget_monthly_cap_usd" to FieldValue.Real(bad)), gen(s)))
        assertTrue(desk.requests("PATCH /v1/ai/settings").isEmpty())
        assertNull(s.save(mapOf("widget_monthly_cap_usd" to FieldValue.Real(10000.0)), gen(s)))
        assertEquals("""{"widget_monthly_cap_usd":10000.0}""", server.writes.last().removePrefix("PATCH "))
    }

    @Test fun repliesPerConversationRangeIsOneToHundred() = runBlocking {
        val s = store()
        for (bad in listOf(0, 101)) assertNotNull(bad.toString(), s.save(mapOf("widget_max_replies" to FieldValue.Whole(bad)), gen(s)))
        assertNotNull(s.save(mapOf("widget_max_replies" to FieldValue.Whole(null)), gen(s)))
        assertTrue(desk.requests("PATCH /v1/ai/settings").isEmpty())
        assertNull(s.save(mapOf("widget_max_replies" to FieldValue.Whole(100)), gen(s)))
        assertNull(s.save(mapOf("widget_max_replies" to FieldValue.Whole(1)), gen(s)))
        assertEquals(listOf("""{"widget_max_replies":100}""", """{"widget_max_replies":1}"""), server.writes.map { it.removePrefix("PATCH ") })
    }

    @Test fun topicsAreSentWholeAfterAFreshRead() = runBlocking {
        val s = store()
        val before = desk.requests("GET /v1/ai/config").size
        assertNull(s.save(mapOf("widget_blocked_topics" to topics("Legal advice", "Taxes")), gen(s)))
        assertEquals("""{"widget_blocked_topics":["Legal advice","Taxes"]}""", server.writes.last().removePrefix("PATCH "))
        assertEquals("one fresh read of the config came first", before + 1, desk.requests("GET /v1/ai/config").size)
    }

    @Test fun aTopicListSomeoneElseChangedIsNotOverwritten() = runBlocking {
        val s = store()
        server.features = JsonObject(server.features + ("widget_blocked_topics" to JsonArray(listOf(JsonPrimitive("Refunds")))))
        assertEquals(SettingsText.CHANGED, s.save(mapOf("widget_blocked_topics" to topics("Legal advice")), gen(s)))
        assertTrue(server.writes.isEmpty())
        assertEquals("the form is seeded again from what is there", 1, (record(s)["widget_blocked_topics"] as JsonArray).size)
    }

    @Test fun aTopicWithABacktickIsRefusedLocallyButOneWithAFormatCharacterIsLeftToTheServer() = runBlocking {
        val s = store()
        for (bad in listOf("a`b", "a<b", "a", "x".repeat(101), "a\u0001b")) assertNotNull(bad, s.save(mapOf("widget_blocked_topics" to topics(bad)), gen(s)))
        assertTrue(desk.requests("PATCH /v1/ai/settings").isEmpty())
        assertNull("hd/ai.go has no format-character rule", s.save(mapOf("widget_blocked_topics" to topics("zero​width")), gen(s)))
        assertEquals(1, server.writes.size)
    }

    @Test fun aModelFromTheListIsSentAndTheEmptyOneMeansDefault() = runBlocking {
        val s = store()
        assertNull(s.save(mapOf("widget_model" to FieldValue.Pick("big-2")), gen(s)))
        assertEquals("""{"widget_model":"big-2"}""", server.writes.last().removePrefix("PATCH "))
        assertNull(s.save(mapOf("widget_model" to FieldValue.Pick("")), gen(s)))
        assertEquals("""{"widget_model":""}""", server.writes.last().removePrefix("PATCH "))
    }

    @Test fun aModelNotInTheListIsRefusedLocally() = runBlocking {
        val s = store()
        assertNotNull(s.save(mapOf("widget_model" to FieldValue.Pick("nope-9")), gen(s)))
        assertNotNull(s.save(mapOf("widget_model" to FieldValue.Pick(null)), gen(s)))
        assertTrue(desk.requests("PATCH /v1/ai/settings").isEmpty())
    }

    @Test fun anIdTheServerWouldRefuseIsNeverOffered() {
        server.models += "bad\u0001id" to "Control"
        server.models += "x".repeat(201) to "Long"
        server.models += "" to "Empty"
        val s = store()
        assertEquals(listOf("fast-1", "big-2"), s.models.value.items.map { it.first })
    }

    @Test fun aFailedModelsReadIsNotADefaultModel() {
        server.modelsFail = true
        val s = store()
        assertTrue(s.models.value.loaded)
        assertNotNull(s.models.value.error)
        assertTrue("no list to choose from", s.models.value.items.isEmpty())
        assertFalse(s.models.value.unavailable)
        assertNull("the config itself read fine", s.behaviour.state.value.error)
    }

    @Test fun aServerWithoutAnAiProviderIsUnavailableNotAFailedRead() {
        server.instanceEnabled = false
        val s = store()
        assertEquals("the page's own read says AI is not available", false, s.behaviour.state.value.available)
        assertTrue(s.models.value.unavailable)
        assertNull(s.models.value.error)
        assertNull(s.behaviour.state.value.error)
    }

    @Test fun aFailedConfigReadIsAnErrorRowNotAiOff() {
        server.configFails = true
        val s = store()
        assertNotNull(s.behaviour.state.value.error)
        assertNull("never read as off", s.behaviour.state.value.available)
        assertNull(s.behaviour.state.value.record)
    }

    @Test fun aDisabledAnswerIsMappedAndNothingChanges() = runBlocking {
        val s = store()
        server.instanceEnabled = false
        assertEquals(AgentText.AI_DISABLED, s.save(mapOf("widget_answers" to FieldValue.Flag(true)), gen(s)))
        assertEquals(false, (record(s)["widget_answers"] as JsonPrimitive).booleanOrNull)
        assertTrue(s.canWrite())
    }

    @Test fun aViewerGetsNoControlsAndNothingIsSent() = runBlocking {
        role = Role.Viewer
        val s = store()
        assertFalse(s.canWrite())
        assertEquals(RefusalText.Write, s.save(mapOf("widget_answers" to FieldValue.Flag(true)), gen(s)))
        assertTrue(desk.requests("PATCH /v1/ai/settings").isEmpty())
    }

    @Test fun aForbiddenAnswerRemovesTheControls() = runBlocking {
        server.role = "agent"
        val s = store()
        assertTrue(s.canWrite())
        assertNotNull(s.save(mapOf("widget_answers" to FieldValue.Flag(true)), gen(s)))
        assertFalse(s.canWrite())
    }

    @Test fun aRealtimeWorkspaceUpdatedReloadsTheConfig() = runBlocking {
        val s = store()
        server.features = JsonObject(server.features + ("widget_answers" to JsonPrimitive(true)))
        s.handle(Desk.event("workspace.updated"))
        desk.await { (record(s)["widget_answers"] as JsonPrimitive).booleanOrNull == true }
    }

    @Test fun aSecondSaveWhileItRunsDoesNothing() = runBlocking {
        val s = store()
        server.delayMs = 400
        val first = CoroutineScope(Dispatchers.IO).async { s.save(mapOf("widget_answers" to FieldValue.Flag(true)), gen(s)) }
        desk.await { desk.requests("PATCH /v1/ai/settings").isNotEmpty() }
        assertEquals(SettingsText.BUSY, s.save(mapOf("widget_collect_email" to FieldValue.Flag(false)), gen(s)))
        assertNull(first.await())
        assertEquals(1, desk.requests("PATCH /v1/ai/settings").size)
    }

    @Test fun aSwitchOfWorkspaceSendsNothing() = runBlocking {
        val s = store()
        workspace = null
        assertEquals(SettingsText.ENDED, s.save(mapOf("widget_answers" to FieldValue.Flag(true)), gen(s)))
        assertTrue(server.writes.isEmpty())
    }
}
