package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.support.SnoozePresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class BulkSelectionTest {
    private val rows = List(150) { "t$it" }

    @Test fun selectionCapsAt100() {
        var s = BulkSelection()
        for (r in rows) s = s.toggle(r)
        assertEquals(100, s.count); assertTrue(s.atLimit)
        assertEquals("a 101st pick is ignored", s, s.toggle("t120"))
        assertEquals(100, BulkSelection().selectAll(rows).count)
    }

    @Test fun toggleAddsAndRemoves() {
        val s = BulkSelection().toggle("a").toggle("b")
        assertEquals(setOf("a", "b"), s.ids); assertEquals(setOf("b"), s.toggle("a").ids); assertTrue(s.isActive); assertFalse(BulkSelection().isActive)
    }

    @Test fun removingARowLeavesAllMatching() {
        val s = BulkSelection().toggle("a").matching(true)
        assertTrue(s.allMatching); assertFalse(s.toggle("a").allMatching)
    }

    @Test fun pruneDropsWhatLeftTheList() {
        val s = BulkSelection().toggle("a").toggle("b").matching(true).prune(listOf("b", "c"))
        assertEquals(setOf("b"), s.ids); assertTrue(s.allMatching)
        assertFalse(BulkSelection().toggle("a").matching(true).prune(emptyList()).allMatching)
        val same = BulkSelection().toggle("a"); assertTrue(same === same.prune(listOf("a")))
    }

    @Test fun clearKeepsTheLimit() { assertEquals(5, BulkSelection(max = 5).toggle("a").clear().max) }

    @Test fun snoozePresetsAreInTheFutureAndAtNineInTheLocalZone() {
        val zone = ZoneId.of("Europe/Berlin")
        val now = Instant.parse("2026-11-25T10:30:00Z") // Wednesday 11:30 in Berlin
        val p = SnoozePresets.options(now, zone).associate { it.id to it.until.atZone(zone) }
        assertEquals(now.plusSeconds(3 * 3600), SnoozePresets.options(now, zone)[0].until)
        assertEquals(26, p["tomorrow"]!!.dayOfMonth); assertEquals(9, p["tomorrow"]!!.hour)
        assertEquals(30, p["monday"]!!.dayOfMonth); assertEquals(java.time.DayOfWeek.MONDAY, p["monday"]!!.dayOfWeek); assertEquals(9, p["monday"]!!.hour)
    }
}
