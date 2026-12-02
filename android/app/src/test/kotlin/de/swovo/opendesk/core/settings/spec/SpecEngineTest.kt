package de.swovo.opendesk.core.settings.spec

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpecFieldTest {
    private val text = TextField("name", "Name", max = 10, min = 1)
    private val flag = FlagField("enabled", "Enabled")
    private val whole = WholeField("minutes", "Minutes", 1..100)
    private val wholeOrNone = WholeField("away", "Away", 0..1440, nullable = true)
    private val real = RealField("threshold", "Threshold", 0.5, 0.99)
    private val pick = PickField("priority", "Priority", listOf("low", "high"))
    private val pickOrAny = PickField("priority", "Priority", listOf("low", "high"), nullable = true)
    private val multi = MultiField("fields", "Fields", listOf("a", "b", "c"), min = 1, max = 2)
    private val ref = RefField("team_id", "Team", nullable = true)
    private val records = RecordsField("rules", "Rules", max = 2) { if (it["id"] == null) "needs an id" else null }

    @Test fun encodeKeepsTheJsonTypeOfItsSpec() {
        assertEquals(JsonPrimitive("Ada"), text.encode(FieldValue.Text("  Ada ")))
        assertTrue("a flag is a boolean", (flag.encode(FieldValue.Flag(true)) as JsonPrimitive).let { !it.isString && it.boolean })
        (whole.encode(FieldValue.Whole(60)) as JsonPrimitive).let { assertFalse("a whole number is never a string", it.isString); assertEquals(60, it.int) }
        (real.encode(FieldValue.Real(0.75)) as JsonPrimitive).let { assertFalse("a real number is never a string", it.isString); assertEquals(0.75, it.double, 0.0) }
        assertEquals(JsonPrimitive("low"), pick.encode(FieldValue.Pick("low")))
        assertEquals(JsonNull, pickOrAny.encode(FieldValue.Pick(null)))
        assertEquals(JsonNull, wholeOrNone.encode(FieldValue.Whole(null)))
        assertEquals(JsonNull, ref.encode(FieldValue.Pick(null)))
        assertEquals(JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b"))), multi.encode(FieldValue.Multi(listOf("a", "b"))))
        assertEquals(JsonArray(listOf(buildJsonObject { put("id", "x") })), records.encode(FieldValue.Records(listOf(buildJsonObject { put("id", "x") }))))
    }

    @Test fun aValueOfAnotherKindIsRefused() {
        for (spec in listOf(text, flag, whole, real, pick, multi, ref, records)) {
            val wrong = listOf<FieldValue>(FieldValue.Text("x"), FieldValue.Flag(true), FieldValue.Whole(1), FieldValue.Real(0.6), FieldValue.Pick("low"), FieldValue.Multi(listOf("a")), FieldValue.Records(emptyList()))
                .filter { !spec.accepts(it) }
            assertTrue("${spec.key} refuses the kinds that are not its own", wrong.size >= 5)
        }
        assertTrue(text.accepts(FieldValue.Text("x")) && flag.accepts(FieldValue.Flag(true)) && whole.accepts(FieldValue.Whole(1)) && real.accepts(FieldValue.Real(0.6)))
        assertTrue(pick.accepts(FieldValue.Pick("low")) && ref.accepts(FieldValue.Pick(null)) && multi.accepts(FieldValue.Multi(emptyList())) && records.accepts(FieldValue.Records(emptyList())))
        assertFalse("a read-only field takes nothing", ReadOnlyField("k", "K").accepts(FieldValue.Text("x")))
    }

    @Test fun decodeIsLenientAndNeverThrows() {
        assertEquals(FieldValue.Text(""), text.decode(JsonPrimitive(5)))
        assertEquals(FieldValue.Text("a"), text.decode(JsonPrimitive("a")))
        assertEquals(FieldValue.Whole(null), whole.decode(JsonPrimitive("12")))
        assertEquals(FieldValue.Whole(12), whole.decode(JsonPrimitive(12)))
        assertEquals(FieldValue.Real(null), real.decode(JsonPrimitive("0.7")))
        assertEquals(FieldValue.Flag(false), flag.decode(JsonPrimitive("true")))
        assertEquals(FieldValue.Pick(null), pickOrAny.decode(JsonNull))
        assertEquals(FieldValue.Multi(listOf("a")), multi.decode(JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive(3)))))
        assertEquals(FieldValue.Records(emptyList()), records.decode(JsonPrimitive("x")))
        assertEquals(FieldValue.Text(""), text.decode(null))
    }

    @Test fun problemsMirrorTheServersRules() {
        assertNotNull(text.problem(FieldValue.Text("   "))); assertNotNull(text.problem(FieldValue.Text("x".repeat(11)))); assertNull(text.problem(FieldValue.Text("x".repeat(10))))
        assertNotNull(TextField("k", "K", 5, pattern = Regex("^[a-z]+$")).problem(FieldValue.Text("A1")))
        assertNotNull(whole.problem(FieldValue.Whole(0))); assertNotNull(whole.problem(FieldValue.Whole(101))); assertNotNull(whole.problem(FieldValue.Whole(null))); assertNull(whole.problem(FieldValue.Whole(100)))
        assertNull(wholeOrNone.problem(FieldValue.Whole(null)))
        assertNotNull(real.problem(FieldValue.Real(0.49))); assertNotNull(real.problem(FieldValue.Real(1.0))); assertNull(real.problem(FieldValue.Real(0.5))); assertNotNull(real.problem(FieldValue.Real(null)))
        assertNotNull(pick.problem(FieldValue.Pick("urgent"))); assertNotNull(pick.problem(FieldValue.Pick(null))); assertNull(pickOrAny.problem(FieldValue.Pick(null)))
        assertNotNull(multi.problem(FieldValue.Multi(emptyList()))); assertNotNull(multi.problem(FieldValue.Multi(listOf("a", "b", "c")))); assertNotNull(multi.problem(FieldValue.Multi(listOf("a", "a")))); assertNotNull(multi.problem(FieldValue.Multi(listOf("z"))))
        assertNotNull(ref.problem(FieldValue.Pick("../x"))); assertNull(ref.problem(FieldValue.Pick("t1"))); assertNull(ref.problem(FieldValue.Pick(null)))
        assertNotNull(records.problem(FieldValue.Records(listOf(JsonObject(emptyMap()))))); assertNotNull(records.problem(FieldValue.Records(List(3) { buildJsonObject { put("id", "x") } })))
    }

    @Test fun adversarialInputStaysFast() {
        val big = "x".repeat(2_000_000)
        val start = System.nanoTime()
        assertNotNull(text.problem(FieldValue.Text(big)))
        assertNotNull(TextField("k", "K", 10, pattern = Regex("^[a-z]+$")).problem(FieldValue.Text(big)))
        assertTrue("linear in the length", (System.nanoTime() - start) < 2_000_000_000L)
    }
}

class SpecDiffTest {
    private val page = SpecPage(
        create = listOf(TextField("name", "Name", 100, min = 1), TextField("description", "Description", 300), FlagField("enabled", "Enabled"), PickField("priority", "Priority", listOf("low", "high"), nullable = true), MultiField("applies_to", "Applies to", listOf("tickets", "contacts"), min = 1, max = 2)),
        edit = listOf(
            TextField("name", "Name", 100, min = 1), TextField("description", "Description", 300), FlagField("enabled", "Enabled"), WholeField("minutes", "Minutes", 1..100),
            PickField("priority", "Priority", listOf("low", "high"), nullable = true), MultiField("applies_to", "Applies to", listOf("tickets", "contacts"), min = 1, max = 2),
            ReadOnlyField("usage", "Usage"),
        ),
        rules = listOf(SpecRule { base, body -> if (body["priority"] != null && base["locked"] == JsonPrimitive(true)) "A locked policy keeps its priority." else null }),
    )
    private val base = buildJsonObject {
        put("id", "t1"); put("name", "Billing"); put("description", ""); put("enabled", true); put("minutes", 30); put("priority", JsonNull)
        put("applies_to", JsonArray(listOf(JsonPrimitive("tickets")))); put("usage", JsonPrimitive(4)); put("type", "text")
    }

    @Test fun onlyTouchedAndChangedKeys() {
        val d = SpecDiff.patch(page, base, mapOf("name" to FieldValue.Text("Billing"), "description" to FieldValue.Text("New"), "enabled" to FieldValue.Flag(true)))
        assertEquals(buildJsonObject { put("description", "New") }, d.body)
        assertTrue(d.ok)
        assertEquals("nothing touched, nothing sent", JsonObject(emptyMap()), SpecDiff.patch(page, base, emptyMap()).body)
    }

    @Test fun nullOnlyForANullableFieldThatWasCleared() {
        val set = base.toMutableMap().also { it["priority"] = JsonPrimitive("high") }.let(::JsonObject)
        assertEquals(buildJsonObject { put("priority", JsonNull) }, SpecDiff.patch(page, set, mapOf("priority" to FieldValue.Pick(null))).body)
        assertEquals("already none: nothing to clear", JsonObject(emptyMap()), SpecDiff.patch(page, base, mapOf("priority" to FieldValue.Pick(null))).body)
    }

    @Test fun aNonNullableFieldNeverEncodesNull() {
        val d = SpecDiff.patch(page, base, mapOf("minutes" to FieldValue.Whole(null), "name" to FieldValue.Text("")))
        assertTrue(d.body.isEmpty()); assertEquals(2, d.problems.size); assertFalse(d.ok)
    }

    @Test fun aWholeCollectionIsNeverPartial() {
        val d = SpecDiff.patch(page, base, mapOf("applies_to" to FieldValue.Multi(listOf("tickets", "contacts"))))
        assertEquals("the whole list, not the added value", JsonArray(listOf(JsonPrimitive("tickets"), JsonPrimitive("contacts"))), d.body["applies_to"])
        assertEquals("the same list sends nothing", JsonObject(emptyMap()), SpecDiff.patch(page, base, mapOf("applies_to" to FieldValue.Multi(listOf("tickets")))).body)
    }

    @Test fun aValueOfAnotherKindIsAProblemAndNeverInTheBody() {
        val d = SpecDiff.patch(page, base, mapOf("minutes" to FieldValue.Text("60"), "enabled" to FieldValue.Whole(1)))
        assertTrue(d.body.isEmpty()); assertEquals(2, d.problems.size)
    }

    @Test fun readOnlyAndUnknownKeysAreNeverSent() {
        val d = SpecDiff.patch(page, base, mapOf("usage" to FieldValue.Whole(9), "type" to FieldValue.Text("long_text"), "id" to FieldValue.Text("x")))
        assertTrue("usage, type and id are not editable", d.body.isEmpty() && d.problems.isEmpty())
    }

    @Test fun aCombinationTheServerRefusesIsNeverSent() {
        val locked = base.toMutableMap().also { it["locked"] = JsonPrimitive(true) }.let(::JsonObject)
        val d = SpecDiff.patch(page, locked, mapOf("priority" to FieldValue.Pick("high")))
        assertEquals(listOf("A locked policy keeps its priority."), d.problems)
    }

    @Test fun aBaseOfTheWrongTypeIsEmptyAndNotSentUntilTouched() {
        val odd = buildJsonObject { put("name", 5); put("minutes", "ten"); put("enabled", "yes") }
        assertTrue(SpecDiff.patch(page, odd, emptyMap()).body.isEmpty())
        assertEquals(buildJsonObject { put("minutes", 10) }, SpecDiff.patch(page, odd, mapOf("minutes" to FieldValue.Whole(10))).body)
    }

    @Test fun createKeepsFlagsAndOmitsEmptyOptionals() {
        val d = SpecDiff.create(page, mapOf("name" to FieldValue.Text(" Bug "), "description" to FieldValue.Text(""), "enabled" to FieldValue.Flag(false), "priority" to FieldValue.Pick(null), "applies_to" to FieldValue.Multi(listOf("tickets"))))
        assertEquals(buildJsonObject { put("name", "Bug"); put("enabled", false); put("applies_to", JsonArray(listOf(JsonPrimitive("tickets")))) }, d.body)
        assertTrue(d.ok)
    }

    // Round 2 E (NIT-6): a choice the server fills when it is left out ("Automatic") is left out of the body, with no problem; a choice with no default still is one.
    @Test fun anAutomaticChoiceIsLeftOutOfACreateAndNeverAProblem() {
        val colour = PickField("color", "Colour", listOf("red", "teal"), autoLabel = "Automatic")
        val name = TextField("name", "Name", max = 10, min = 1)
        val page = SpecPage(create = listOf(name, colour), edit = emptyList())
        val auto = SpecDiff.create(page, mapOf("name" to FieldValue.Text("Bug"), "color" to FieldValue.Pick(null)))
        assertTrue(auto.ok); assertEquals(buildJsonObject { put("name", "Bug") }, auto.body)
        assertEquals(buildJsonObject { put("name", "Bug"); put("color", "teal") }, SpecDiff.create(page, mapOf("name" to FieldValue.Text("Bug"), "color" to FieldValue.Pick("teal"))).body)
        val plain = SpecDiff.create(SpecPage(create = listOf(name, PickField("priority", "Priority", listOf("low", "high"))), edit = emptyList()), mapOf("name" to FieldValue.Text("Bug"), "priority" to FieldValue.Pick(null)))
        assertFalse("a choice with no automatic option left empty is still a problem", plain.ok)
    }

    @Test fun createNeedsWhatTheServerNeeds() {
        val d = SpecDiff.create(page, mapOf("name" to FieldValue.Text("  ")))
        assertFalse(d.ok)
        assertEquals("only what the server has no default for is needed", listOf("Name is needed."), SpecDiff.create(page, emptyMap()).problems)
    }
}
