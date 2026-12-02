package de.swovo.opendesk.core.settings.spec

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** W5d A0: a JSON object the server replaces whole (a bot's look): sent complete or not at all, and never mixed with the dotted keys beside it. */
class FieldSpecObjectTest {
    private val look = ObjectField("look", "Look") { if (it["shape"] == JsonPrimitive("bad")) "That shape isn't one of the list." else null }
    private val page = SpecPage(
        create = listOf(TextField("name", "Name", 40, min = 1), look),
        edit = listOf(TextField("name", "Name", 40, min = 1), look, TextField("personality.tone", "Tone", 200)),
    )
    private fun lookOf(shape: String, eyes: String) = buildJsonObject { put("shape", shape); put("eyes", eyes); put("fill", buildJsonObject { put("color", "#c9bcff") }) }
    private val base = buildJsonObject { put("name", "Ollie"); put("look", lookOf("blob", "pills")); put("personality", buildJsonObject { put("tone", "friendly") }) }

    @Test fun anObjectFieldIsSentWholeOrNotAtAll() {
        assertTrue(look.whole)
        val changed = SpecDiff.patch(page, base, mapOf("look" to FieldValue.Obj(lookOf("blob", "happy"))))
        assertTrue(changed.ok)
        assertEquals(buildJsonObject { put("look", lookOf("blob", "happy")) }, changed.body)
        assertEquals("every key of the look goes, not only the one that changed", 3, (changed.body["look"] as JsonObject).size)
        val same = SpecDiff.patch(page, base, mapOf("look" to FieldValue.Obj(lookOf("blob", "pills"))))
        assertTrue(same.body.isEmpty())
        assertTrue(same.keys.isEmpty())
    }

    @Test fun aNestedKeyBesideAnObjectFieldIsNotMixedIn() {
        val diff = SpecDiff.patch(page, base, mapOf("look" to FieldValue.Obj(lookOf("circle", "pills")), "personality.tone" to FieldValue.Text("warm")))
        assertEquals(setOf("look", "personality"), diff.body.keys)
        assertEquals(lookOf("circle", "pills"), diff.body["look"])
        assertEquals(buildJsonObject { put("tone", "warm") }, diff.body["personality"])
        assertTrue(diff.body.keys.none { '.' in it })
    }

    @Test fun anObjectFieldDecodesAMissingOrWrongTypedValueAsEmpty() {
        assertEquals(FieldValue.Obj(JsonObject(emptyMap())), look.decode(null))
        assertEquals(FieldValue.Obj(JsonObject(emptyMap())), look.decode(JsonPrimitive("x")))
        assertEquals(FieldValue.Obj(JsonObject(emptyMap())), look.decode(JsonArray(emptyList())))
        assertEquals(FieldValue.Obj(lookOf("blob", "pills")), look.decode(lookOf("blob", "pills")))
        assertTrue(look.isEmpty(look.decode(null)))
        assertFalse(look.accepts(FieldValue.Text("x")))
        assertTrue(look.accepts(FieldValue.Obj(JsonObject(emptyMap()))))
    }

    @Test fun theCheckFeedsTheProblemsOfADiffAndNothingIsSent() {
        val diff = SpecDiff.patch(page, base, mapOf("look" to FieldValue.Obj(lookOf("bad", "pills"))))
        assertEquals(listOf("That shape isn't one of the list."), diff.problems)
        assertEquals(1, SpecDiff.create(page, mapOf("name" to FieldValue.Text("Bot"), "look" to FieldValue.Obj(lookOf("bad", "pills")))).problems.size)
    }

    @Test fun aCreateCarriesTheDrawnObjectAndOnlyThatOne() {
        val diff = SpecDiff.create(page, mapOf("name" to FieldValue.Text("Bot"), "look" to FieldValue.Obj(lookOf("blob", "pills"))))
        assertTrue(diff.ok)
        assertEquals(buildJsonObject { put("name", "Bot"); put("look", lookOf("blob", "pills")) }, diff.body)
        assertNull(diff.problems.firstOrNull())
    }
}
