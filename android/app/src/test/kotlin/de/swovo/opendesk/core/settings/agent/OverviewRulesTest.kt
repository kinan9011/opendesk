package de.swovo.opendesk.core.settings.agent

import de.swovo.opendesk.core.settings.SettingsCatalog
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.core.model.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OverviewRulesTest {
    private val today = LocalDate.of(2026, 3, 10)

    @Test fun rangeIsInclusiveOfToday() {
        assertEquals("2026-03-04" to "2026-03-10", OverviewRules.dates(OverviewRules.Range.Week, today))
        assertEquals("2026-02-09" to "2026-03-10", OverviewRules.dates(OverviewRules.Range.Month, today))
    }

    @Test fun rangeNeverExceedsTheServersYear() {
        for (r in OverviewRules.Range.entries) {
            val (from, to) = OverviewRules.dates(r, today)
            val span = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(from), LocalDate.parse(to)) + 1
            assertEquals(r.days.toLong(), span)
            assertTrue("the server takes at most 367 days", span <= 367)
        }
    }

    @Test fun everySetupIdMapsToACatalogPageOrNone() {
        assertEquals(setOf("ai_on", "identity", "knowledge", "tools", "playground", "widget", "answers_on", "email_answers"), OverviewRules.stepIds)
        for (id in OverviewRules.stepIds) assertNotNull(OverviewRules.step(id)!!.page)
        assertNull(OverviewRules.step("something_new")); assertNull(OverviewRules.step("<script>"))
    }

    @Test fun everyStepPageIsInTheMenuOfAnAdminWithAiOn() {
        val menu = SettingsCatalog.menu(SettingsContext(Role.Admin, aiOn = true)).toSet()
        for (id in OverviewRules.stepIds) assertTrue(id, OverviewRules.step(id)!!.page!!.id in menu)
    }

    @Test fun rateOfZeroConversationsIsADash() {
        assertEquals("–", OverviewRules.percent(0, 0)); assertEquals("60%", OverviewRules.percent(6, 10)); assertEquals("33%", OverviewRules.percent(1, 3))
    }

    @Test fun improveValidatorsCountCharactersAfterTrim() {
        assertNotNull(OverviewRules.improveProblem("  ab  ", "x")); assertNotNull(OverviewRules.improveProblem("abc", "   "))
        assertNull(OverviewRules.improveProblem("  abc  ", " y "))
        assertNull("4000 two-byte characters", OverviewRules.improveProblem("é".repeat(4000), "ö".repeat(4000)))
        assertNotNull(OverviewRules.improveProblem("é".repeat(4001), "a"))
        assertNull("an emoji is one character", OverviewRules.improveProblem("😀".repeat(4000), "a"))
    }

    @Test fun toolNamesAreSplitAtTheDoubleUnderscore() { assertEquals("shop · lookup_order", OverviewRules.toolName("shop__lookup_order")) }
}
