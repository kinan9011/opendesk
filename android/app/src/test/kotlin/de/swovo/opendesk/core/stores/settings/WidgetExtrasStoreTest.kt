package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.settings.FileTypes
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.core.stores.settings.channels.ChannelSpecs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The widget's topics, offsets and file types on the model server (`widget/settings.go` `widgetSettingsPatch` 26-52, `cleanTopics` 288, `hd.CleanFileTypes` 131). */
class WidgetExtrasStoreTest : BrandsRig() {
    private fun topic(label: String, id: String? = null, team: String? = null) = buildJsonObject { id?.let { put("id", it) }; put("label", label); put("team_id", team?.let { JsonPrimitive(it) } ?: JsonNull) }
    private fun sent() = bw.bodyOf("PATCH widgets/w1")["settings"]!!.jsonObject
    private fun seed(): de.swovo.opendesk.core.stores.settings.spec.SpecListStore { bw.seedWidget("w1", "Site"); server.teams += "t1"; return store().widgets }

    private fun patches() = desk.requests("PATCH /v1/widgets/w1").size

    @Test fun offsetsAreZeroTo200AndSentAlone() = runBlocking {
        val w = seed()
        assertNull(w.change("w1", mapOf("settings.offset_x" to FieldValue.Whole(40))))
        assertEquals(setOf("offset_x"), sent().keys); assertEquals(1, patches())
        assertNotNull(w.change("w1", mapOf("settings.offset_y" to FieldValue.Whole(201)))); assertNotNull(w.change("w1", mapOf("settings.offset_y" to FieldValue.Whole(-1))))
        assertEquals("nothing left the app for a value outside 0..200", 1, patches())
        assertNull(w.change("w1", mapOf("settings.offset_y" to FieldValue.Whole(200)))); assertEquals(2, patches())
    }

    @Test fun topicsAreAtMostEight() = runBlocking {
        val w = seed()
        assertNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records((1..8).map { topic("Topic $it") }))))
        val before = patches()
        assertNotNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records((1..9).map { topic("Topic $it") }))))
        assertEquals("the ninth never left the app", before, patches())
    }

    @Test fun topicLabelsMirrorCleanLabel() = runBlocking {
        val w = seed()
        for (bad in listOf("", "x", "a".repeat(41), "<b>hi</b>", "zero\u200Bwidth", "bell\u0007")) assertNotNull(bad, w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic(bad))))))
        assertEquals("every refusal was made here, before anything was sent", 0, patches())
        assertNull("40 two-byte characters are fine", w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("é".repeat(40)))))))
        assertNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("  Billing   and   invoices  "))))))
        assertNull("Go collapses every run of whitespace first (strings.Fields), so a tab or a newline is a space, not a refusal", w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("tab\there"), topic("a\nb"))))))
        assertEquals(listOf("tab here", "a b"), bw.widgets["w1"]!!["settings"]!!.jsonObject["topics"]!!.jsonArray.map { it.jsonObject["label"]!!.jsonPrimitive.content })
        assertNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("  Billing   and   invoices  "))))))
        assertEquals("the server collapses the spaces", "Billing and invoices", bw.widgets["w1"]!!["settings"]!!.jsonObject["topics"]!!.jsonArray.single().jsonObject["label"]!!.jsonPrimitive.content)
    }

    @Test fun topicIdsAreKeptAndNewOnesOmitted() = runBlocking {
        val w = seed()
        assertNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("Billing", team = "t1"))))))
        val made = bw.widgets["w1"]!!["settings"]!!.jsonObject["topics"]!!.jsonArray.single().jsonObject
        assertFalse("id" in sent()["topics"]!!.jsonArray.single().jsonObject.keys)
        val id = made["id"]!!.jsonPrimitive.content
        assertNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("Billing", id = id, team = "t1"), topic("Sales"))))))
        val twice = sent()["topics"]!!.jsonArray
        assertEquals(id, twice[0].jsonObject["id"]!!.jsonPrimitive.content); assertFalse("id" in twice[1].jsonObject.keys)
    }

    @Test fun aTopicTeamMayBeNullOrATeamAndAnUnknownOneIsRefusedByTheServer() = runBlocking {
        val w = seed()
        assertNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("Billing", team = "t1"), topic("Other"))))))
        val stored = bw.widgets["w1"]!!["settings"]!!.jsonObject["topics"]!!.jsonArray
        assertEquals("t1", stored[0].jsonObject["team_id"]!!.jsonPrimitive.content); assertTrue(stored[1].jsonObject["team_id"] is JsonNull)
        assertNotNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("Billing", team = "nope"))))))
        val before = patches()
        assertNotNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("Billing", team = "../x"))))))
        assertEquals("a team that is not an id never left the app", before, patches())
    }

    @Test fun attachmentTypesAreSentWholeInCatalogOrder() = runBlocking {
        val w = seed()
        assertNull(w.change("w1", mapOf("settings.attachment_types" to FieldValue.Multi(listOf("pdf", "png")))))
        assertEquals(listOf("pdf", "png"), sent()["attachment_types"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("the server keeps catalog order", listOf("png", "pdf"), bw.widgets["w1"]!!["settings"]!!.jsonObject["attachment_types"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun emptyTypesAreSentAsAnEmptyListMeaningAnyFileButPrograms() = runBlocking {
        val w = seed()
        assertNull(w.change("w1", mapOf("settings.attachment_types" to FieldValue.Multi(listOf("png")))))
        assertNull(w.change("w1", mapOf("settings.attachment_types" to FieldValue.Multi(emptyList()))))
        assertEquals(JsonArray(emptyList()), sent()["attachment_types"]); assertTrue(bw.widgets["w1"]!!["settings"]!!.jsonObject["attachment_types"]!!.jsonArray.isEmpty())
    }

    @Test fun anUnknownTypeIsRefusedBeforeItLeavesTheApp() = runBlocking {
        val w = seed()
        assertNotNull(w.change("w1", mapOf("settings.attachment_types" to FieldValue.Multi(listOf("exe")))))
        assertTrue(bw.writes.none { it.startsWith("PATCH widgets/w1") })
    }

    @Test fun theModelServerRefusesWhatGoRefuses() = runBlocking {
        seed()
        suspend fun send(settings: kotlinx.serialization.json.JsonObject) = runCatching { desk.client.patch<kotlinx.serialization.json.JsonObject>("v1/widgets/w1", buildJsonObject { put("settings", settings) }, bound.scope) }
        assertTrue(send(buildJsonObject { put("attachment_types", JsonArray(listOf(JsonPrimitive("exe")))) }).isFailure)
        assertTrue(send(buildJsonObject { put("topics", JsonArray((1..9).map { buildJsonObject { put("label", "Topic $it") } })) }).isFailure)
        assertTrue(send(buildJsonObject { put("topics", JsonArray(listOf(buildJsonObject { put("label", "x") }))) }).isFailure)
        assertTrue(send(buildJsonObject { put("offset_x", 201) }).isFailure)
        assertTrue(send(buildJsonObject { put("offset_x", 10) }).isSuccess)
    }

    @Test fun onlyTheChangedKeysAreSent() = runBlocking {
        val w = seed()
        assertNull(w.change("w1", mapOf("settings.offset_x" to FieldValue.Whole(20), "settings.offset_y" to FieldValue.Whole(33), "settings.attachment_types" to FieldValue.Multi(emptyList()))))
        assertEquals("the stored values are not sent again", setOf("offset_y"), sent().keys)
    }

    @Test fun theSpecsListTheNewFieldsOnTheEditFormOnly() {
        assertTrue(listOf("settings.offset_x", "settings.offset_y", "settings.attachment_types", "settings.topics").all { k -> ChannelSpecs.widgetPage.edit.any { it.key == k } })
        assertTrue("a create sends the name, brand and team only", ChannelSpecs.widgetPage.create.none { it.key.startsWith("settings.") })
        assertEquals(FileTypes.ids, (ChannelSpecs.widgetPage.edit.first { it.key == "settings.attachment_types" } as de.swovo.opendesk.core.settings.spec.MultiField).options)
    }

    @Test fun aLabelIsCollapsedAtEveryUnicodeSpaceLikeGoFields() = runBlocking {
        val w = seed()
        val wide = "a" + "\u2003".repeat(40) + "b"          // 42 characters typed, 3 after the collapse: Go accepts it
        assertNull(w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic(wide), topic("c\u00A0d"), topic("e\u3000\u2028f"))))))
        assertEquals(listOf("a b", "c d", "e f"), bw.widgets["w1"]!!["settings"]!!.jsonObject["topics"]!!.jsonArray.map { it.jsonObject["label"]!!.jsonPrimitive.content })
        assertNotNull("one character after the collapse is still too short", w.change("w1", mapOf("settings.topics" to FieldValue.Records(listOf(topic("\u2003x\u2003"))))))
    }
}
