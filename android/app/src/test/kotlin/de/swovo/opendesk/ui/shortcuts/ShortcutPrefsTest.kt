package de.swovo.opendesk.ui.shortcuts

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShortcutPrefsTest {
    @After fun reset() { ShortcutPrefs.overrides = emptyMap() }

    @Test fun aMovedKeyActsAndTheDefaultNoLongerDoes() {
        ShortcutPrefs.overrides = mapOf("tickets.solve" to "shift+e")
        val s = Shortcuts()
        assertEquals(ShortcutAction.Solve, s.resolve(KeyInput("e", shift = true), ShortcutContext.List))
        assertNull(s.resolve(KeyInput("e"), ShortcutContext.List))
    }

    @Test fun aShortcutTurnedOffDoesNothing() {
        ShortcutPrefs.overrides = mapOf("tickets.solve" to null)
        assertNull(Shortcuts().resolve(KeyInput("e"), ShortcutContext.List))
        assertEquals("the same key in another context still works", ShortcutAction.Solve, Shortcuts().resolve(KeyInput("e"), ShortcutContext.Ticket))
    }

    @Test fun aChordCanBeMoved() {
        ShortcutPrefs.overrides = mapOf("go.settings" to "x y")
        var now = 1000L
        val s = Shortcuts { now }
        assertNull(s.resolve(KeyInput("x"), ShortcutContext.List)); now += 100
        assertEquals(ShortcutAction.GoSettings, s.resolve(KeyInput("y"), ShortcutContext.List))
        now += 5000
        assertNull("the old chord is gone", s.resolve(KeyInput("g"), ShortcutContext.List).also { now += 100 }.let { s.resolve(KeyInput("s"), ShortcutContext.List) })
    }

    @Test fun nothingIsHeardWhileTyping() {
        ShortcutPrefs.overrides = mapOf("global.new" to "j")
        assertNull(Shortcuts().resolve(KeyInput("j"), ShortcutContext.Typing))
    }

    @Test fun withNoChoicesTheDefaultsHold() {
        assertEquals(ShortcutAction.Solve, Shortcuts().resolve(KeyInput("e"), ShortcutContext.List))
    }
}
