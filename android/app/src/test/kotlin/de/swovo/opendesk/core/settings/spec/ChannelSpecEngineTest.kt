package de.swovo.opendesk.core.settings.spec

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What W5c added to the engine (C0): dotted keys that nest, a reference cleared with an empty string, text bounded in characters or in bytes, a list of free strings. */
class ChannelSpecEngineTest {
    private val page = SpecPage(
        create = listOf(TextField("name", "Name", 60, min = 1), FlagField("help_center.enabled", "Help center", onByDefault = true)),
        edit = listOf(TextField("name", "Name", 60, min = 1), FlagField("help_center.enabled", "Help center"), TextField("help_center.title", "Title", 100)),
    )
    private val base = buildJsonObject {
        put("name", "A")
        put("help_center", buildJsonObject { put("enabled", true); put("title", "t") })
    }

    @Test fun aDottedKeyIsSentNestedAndReadFromItsPath() {
        val diff = SpecDiff.patch(page, base, mapOf("help_center.title" to FieldValue.Text("New")))
        assertTrue(diff.ok)
        assertEquals(buildJsonObject { put("help_center", buildJsonObject { put("title", "New") }) }, diff.body)
        assertEquals(listOf("help_center.title"), diff.keys)
    }

    @Test fun aNestedKeyThatDidNotChangeIsNotSent() {
        val diff = SpecDiff.patch(page, base, mapOf("help_center.enabled" to FieldValue.Flag(true), "help_center.title" to FieldValue.Text("t")))
        assertTrue(diff.body.isEmpty())
        assertTrue(diff.keys.isEmpty())
    }

    @Test fun aDottedKeyNeverLeaksIntoTheBodyAsAFlatKey() {
        val diff = SpecDiff.patch(page, base, mapOf("help_center.enabled" to FieldValue.Flag(false), "help_center.title" to FieldValue.Text("x"), "name" to FieldValue.Text("B")))
        assertEquals(setOf("name", "help_center"), diff.body.keys)
        assertTrue(diff.body.keys.none { '.' in it })
        assertEquals(buildJsonObject { put("enabled", false); put("title", "x") }, diff.body["help_center"])
    }

    @Test fun aCreateNestsToo() {
        val diff = SpecDiff.create(page, mapOf("name" to FieldValue.Text("Acme"), "help_center.enabled" to FieldValue.Flag(true)))
        assertEquals(buildJsonObject { put("name", "Acme"); put("help_center", buildJsonObject { put("enabled", true) }) }, diff.body)
    }

    @Test fun clearsWithEmptyEncodesAnEmptyString() {
        val team = RefField("team_id", "Team", nullable = true, clearsWithEmpty = true)
        assertEquals(JsonPrimitive(""), team.encode(FieldValue.Pick(null)))
        assertNull(team.problem(FieldValue.Pick(null)))
        val plain = RefField("team_id", "Team", nullable = true)
        assertEquals(kotlinx.serialization.json.JsonNull, plain.encode(FieldValue.Pick(null)))
        val teamPage = SpecPage(create = emptyList(), edit = listOf(team))
        val had = buildJsonObject { put("team_id", "t1") }
        assertEquals(buildJsonObject { put("team_id", "") }, SpecDiff.patch(teamPage, had, mapOf("team_id" to FieldValue.Pick(null))).body)
        val none = buildJsonObject { put("team_id", kotlinx.serialization.json.JsonNull) }
        assertTrue("a record with no team that stays without one sends nothing", SpecDiff.patch(teamPage, none, mapOf("team_id" to FieldValue.Pick(null))).body.isEmpty())
    }

    @Test fun aTextCountsCharactersNotBytesWhereGoCountsRunes() {
        val text = TextField("name", "Name", max = 5)
        val five = "😀😀😀😀😀"
        assertNull("five characters of two UTF-16 units each", text.problem(FieldValue.Text(five)))
        assertNotNull(text.problem(FieldValue.Text(five + "😀")))
    }

    @Test fun aBoundInBytesCountsBytes() {
        val text = TextField("secret", "Secret", max = 4, bytes = true)
        assertNull(text.problem(FieldValue.Text("éé")))
        assertNotNull("three two-byte characters are six bytes", text.problem(FieldValue.Text("ééé")))
    }

    @Test fun aListOfFreeStringsIsWholeBoundedAndChecked() {
        val list = StringListField("allowed_origins", "Sites", maxItems = 2, itemMax = 20) { if (it.startsWith("https://")) null else "A site starts with https://." }
        assertTrue(list.whole)
        assertNull(list.problem(FieldValue.Multi(listOf("https://a.io", "https://b.io"))))
        assertNotNull(list.problem(FieldValue.Multi(listOf("https://a.io", "https://b.io", "https://c.io"))))
        assertEquals("A site starts with https://.", list.problem(FieldValue.Multi(listOf("http://a.io"))))
        assertNotNull(list.problem(FieldValue.Multi(listOf("https://" + "a".repeat(20)))))
        assertEquals(JsonArray(listOf(JsonPrimitive("https://a.io"))), list.encode(FieldValue.Multi(listOf("https://a.io"))))
        assertEquals(FieldValue.Multi(listOf("x")), list.decode(JsonArray(listOf(JsonPrimitive("x")))))
        assertFalse(list.accepts(FieldValue.Text("x")))
    }
}
