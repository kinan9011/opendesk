package de.swovo.opendesk.core.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class IdsTest {
    @Test fun plainIdsPass() {
        assertTrue(Ids.ok("a1_B-2")); assertTrue(Ids.ok("x".repeat(64)))
    }

    @Test fun everythingElseIsRefused() {
        for (bad in listOf("", ".", "..", "a/b", "a b", "a%2Fb", "x".repeat(65), "a?b=1", "é", "a\nb")) assertFalse(bad, Ids.ok(bad))
        assertFalse(Ids.ok(null))
    }

    @Test fun lengthLimitIsSixtyFour() {
        assertTrue(Ids.ok("x".repeat(64))); assertFalse(Ids.ok("x".repeat(65)))
    }

    @Test fun requireReturnsTheIdOrRefusesWithoutEchoingIt() {
        assertEquals("ok-1", Ids.require("ok-1"))
        try { Ids.require("../secret"); fail() } catch (e: IllegalArgumentException) { assertFalse(e.message!!.contains("secret")) }
    }
}
