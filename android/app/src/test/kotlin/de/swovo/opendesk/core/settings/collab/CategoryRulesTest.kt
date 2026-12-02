package de.swovo.opendesk.core.settings.collab

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CategoryRulesTest {
    private fun c(name: String, key: String? = null, color: String = "gray", desc: String = "") = Category(key, name, desc, color)
    private fun on(vararg list: Category) = CategorySet(true, list.toList())
    private val two = on(c("Primary", "primary"), c("Updates", "updates"))

    @Test fun countsAreTwoToTenWhenEnabled() {
        assertNull(CategoryRules.problem(two))
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"))))
        assertNull(CategoryRules.problem(on(c("Primary", "primary"), *(1..9).map { c("N$it") }.toTypedArray())))
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), *(1..10).map { c("N$it") }.toTypedArray())))
        assertNull("a set that is off has nothing to check", CategoryRules.problem(CategorySet(false, emptyList())))
    }

    @Test fun primaryFirstOnce() {
        assertNotNull(CategoryRules.problem(on(c("Updates", "updates"), c("Primary", "primary"))))
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), c("Other", "primary"))))
        assertNull("a new first row is primary, the server names it", CategoryRules.problem(on(c("Main"), c("Updates"))))
    }

    @Test fun namesUniqueCaseInsensitive() {
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), c("Updates"), c("updates"))))
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), c("Up  dates"), c("up dates"))))
    }

    @Test fun nameLimitIsFortyCharactersNoLinks() {
        assertNull(CategoryRules.nameProblem("é".repeat(40))); assertNotNull(CategoryRules.nameProblem("é".repeat(41)))
        assertNotNull(CategoryRules.nameProblem("   ")); assertNotNull(CategoryRules.nameProblem("see https://x.test"))
    }

    @Test fun keyRegexMirrorsGo() {
        assertNull(CategoryRules.problem(on(c("Primary", "primary"), c("Ok", "a_b-9"))))
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), c("Bad", "Bad Key"))))
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), c("Long", "x".repeat(41)))))
    }

    @Test fun colourListMirrorsGo() { assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), c("X", color = "mauve")))) }

    @Test fun descriptionIsBoundedNotRefused() {
        val long = on(c("Primary", "primary", desc = "d".repeat(500)), c("Updates", "updates"))
        assertNull(CategoryRules.problem(long))
        assertEquals(300, CategoryRules.body(long)["categories"]!!.jsonArray[0].jsonObject["description"]!!.jsonPrimitive.content.length)
    }

    @Test fun disabledSendsNoCategories() {
        val b = CategoryRules.body(CategorySet(false, two.categories))
        assertEquals(setOf("enabled"), b.keys)
    }

    @Test fun keysAreKeptForExistingRowsAndOmittedForNewOnes() {
        val b = CategoryRules.body(on(c("Primary", "primary"), c("Brand new")))
        val l = b["categories"]!!.jsonArray
        assertEquals("primary", l[0].jsonObject["key"]!!.jsonPrimitive.content); assertFalse("key" in l[1].jsonObject.keys)
    }

    @Test fun lockedIsSentOnlyWhenGiven() {
        assertFalse("locked" in CategoryRules.body(two).keys); assertEquals("true", CategoryRules.body(two, true)["locked"]!!.jsonPrimitive.content)
    }

    @Test fun movingNeverTouchesPrimaryAndStaysInside() {
        val l = listOf(c("P", "primary"), c("A"), c("B"), c("C"))
        assertEquals(listOf("P", "B", "A", "C"), CategoryRules.move(l, 2, -1).map { it.name })
        assertEquals("primary never moves", l, CategoryRules.move(l, 1, -1)); assertEquals(l, CategoryRules.move(l, 0, 1)); assertEquals(l, CategoryRules.move(l, 3, 1))
        assertFalse(CategoryRules.canMoveUp(l, 1)); assertTrue(CategoryRules.canMoveUp(l, 2)); assertFalse(CategoryRules.canMoveDown(l, 3)); assertTrue(CategoryRules.canMoveDown(l, 1)); assertFalse(CategoryRules.canMoveDown(l, 0))
    }

    @Test fun anAnswerIsParsedWithTeamsInOrder() {
        val o = kotlinx.serialization.json.Json.parseToJsonElement("""{"workspace":{"enabled":true,"locked":true,"categories":[{"key":"primary","name":"Primary","color":"zzz"}]},"teams":[{"team_id":"b","team_name":"B","position":1,"enabled":true,"categories":[]},{"team_id":"a","team_name":"A","position":0,"enabled":false,"categories":[]},{"team_id":"../x","position":2}],"presets":[{"key":"social","name":"Social"}],"sorting":"ai"}""").jsonObject
        val s = CategoryRules.parse(o)
        assertTrue(s.locked); assertEquals(listOf("a", "b"), s.teams.map { it.teamId }); assertEquals("gray", s.workspace!!.categories.single().color); assertEquals("ai", s.sorting); assertEquals("Social", s.presets.single().name)
    }

    @Test fun aRepeatedKeyIsRefusedHereLikeAServerThatRefusesIt() {
        assertNotNull(CategoryRules.problem(on(c("Primary", "primary"), c("Alerts", "updates"), c("More", "updates"))))
        assertNull(CategoryRules.problem(on(c("Primary", "primary"), c("Alerts", "updates"), c("More", null), c("Other", null))))
    }
}
