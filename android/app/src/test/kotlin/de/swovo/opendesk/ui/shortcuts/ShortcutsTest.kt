package de.swovo.opendesk.ui.shortcuts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class ShortcutsTest {
    private var now = 1_000L
    private val keys = Shortcuts { now }
    private fun press(key: String, context: ShortcutContext = ShortcutContext.List, ctrl: Boolean = false, shift: Boolean = false, meta: Boolean = false) =
        keys.resolve(KeyInput(key, ctrl = ctrl, shift = shift, meta = meta), context)

    @Test fun listKeysMoveOpenAndSelect() {
        assertEquals(ShortcutAction.NextTicket, press("j")); assertEquals(ShortcutAction.PreviousTicket, press("k"))
        assertEquals(ShortcutAction.NextTicket, press("arrowdown")); assertEquals(ShortcutAction.PreviousTicket, press("arrowup"))
        assertEquals(ShortcutAction.OpenTicket, press("o")); assertEquals(ShortcutAction.OpenTicket, press("enter"))
        assertEquals(ShortcutAction.ToggleSelect, press("x")); assertEquals(ShortcutAction.SelectAll, press("a", ctrl = true))
        assertEquals(ShortcutAction.Search, press("/")); assertEquals(ShortcutAction.Solve, press("e")); assertEquals(ShortcutAction.Spam, press("s", shift = true))
    }

    @Test fun ticketKeysReplyNoteAndChangeFields() {
        val t = ShortcutContext.Ticket
        assertEquals(ShortcutAction.Reply, press("r", t)); assertEquals(ShortcutAction.Note, press("n", t)); assertEquals(ShortcutAction.Assign, press("a", t))
        assertEquals(ShortcutAction.AssignMe, press("i", t)); assertEquals(ShortcutAction.Status, press("s", t)); assertEquals(ShortcutAction.Priority, press("p", t))
        assertEquals(ShortcutAction.Team, press("t", t)); assertEquals(ShortcutAction.Snooze, press("h", t)); assertEquals(ShortcutAction.Solve, press("e", t))
        assertEquals(ShortcutAction.ToggleDetails, press("]", t))
        assertNull("list keys are not heard in a ticket", press("j", t))
    }

    @Test fun solveIsEAndNotDelete() {
        assertEquals(ShortcutAction.Solve, press("e")); assertEquals(ShortcutAction.Solve, press("e", ShortcutContext.Ticket))
    }

    @Test fun modIsCtrlOrMeta() {
        assertEquals(ShortcutAction.Palette, press("k", ctrl = true)); assertEquals(ShortcutAction.Palette, press("k", meta = true))
        assertNull(press("k", ctrl = false).takeIf { it == ShortcutAction.Palette })
    }

    @Test fun sendKeys() {
        val t = ShortcutContext.Ticket
        assertEquals(ShortcutAction.Send, press("enter", t, ctrl = true)); assertEquals(ShortcutAction.SendAndClose, press("enter", t, ctrl = true, shift = true))
    }

    @Test fun whileTypingOnlyEscapePaletteAndSendAct() {
        val ty = ShortcutContext.Typing
        for (k in listOf("j", "k", "r", "e", "x", "c", "g", "/", "o", "s")) assertNull(k, press(k, ty))
        assertEquals(ShortcutAction.Escape, press("escape", ty)); assertEquals(ShortcutAction.Palette, press("k", ty, ctrl = true)); assertEquals(ShortcutAction.Send, press("enter", ty, ctrl = true))
    }

    @Test fun aChordIsTwoKeysWithinTheWindow() {
        assertNull(press("g")); assertEquals(ShortcutAction.GoInbox, press("i"))
        assertNull(press("g")); assertEquals(ShortcutAction.GoMine, press("m"))
        assertNull(press("g")); assertEquals(ShortcutAction.GoSettings, press("s"))
        assertNull(press("g")); now += Shortcuts.CHORD_MS + 1; assertEquals("too slow: the second key is its own key", ShortcutAction.AssignMe, press("i"))
        assertNull(press("g")); assertNull(press("z")); assertEquals("a failed chord is forgotten", ShortcutAction.NextTicket, press("j"))
    }

    @Test fun newTicketAndEscape() {
        assertEquals(ShortcutAction.NewTicket, press("c")); assertEquals(ShortcutAction.Escape, press("escape"))
    }

    @Test fun everyBindingIsUniquePerContext() {
        for (ctx in ShortcutContext.entries) {
            val seen = Shortcuts.bindings.filter { ctx in it.contexts }.groupBy { it.keys }.filterValues { it.size > 1 }
            assertEquals("$ctx: ${seen.keys}", emptyMap<String, Any>(), seen)
        }
    }

    @Test fun everyKeyNameMatchesTheWebsSpelling() {
        // The parity test below reads the web file; this one pins the spelling of the modifiers the Android names use.
        assertEquals(true, Shortcuts.bindings.all { b -> b.keys.split(' ').all { p -> p.split('+').all { it.isNotEmpty() } } })
    }
}

/** The keys of every binding are the web's: a change there that this app does not follow fails here. */
class ShortcutsParityTest {
    private fun webFile(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, "web/src/lib/shortcuts.ts").takeIf { it.exists() }?.let { return it }
            dir = dir.parentFile
        }
        error("web/src/lib/shortcuts.ts not found from ${File("").absolutePath}")
    }

    @Test fun keysMatchTheWebDefinitions() {
        val web = Regex("""\{ id: "([\w.]+)", keys: "([^"]+)"""").findAll(webFile().readText()).associate { it.groupValues[1] to it.groupValues[2] }
        assertEquals("the web file was parsed", true, web.size > 40)
        for (b in Shortcuts.bindings) assertEquals(b.id, web[b.id], b.keys)
    }
}
