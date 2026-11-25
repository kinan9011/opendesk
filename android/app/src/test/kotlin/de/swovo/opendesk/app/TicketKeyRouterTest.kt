package de.swovo.opendesk.app

import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketPatch
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.ticket.TicketActionsController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TicketKeyRouterTest {
    private val row = Desk.parse(Desk.ticketJson("t1"))
    private val patches = mutableListOf<Pair<String, TicketPatch>>()
    private val opened = mutableListOf<String>()
    private var openId: String? = null
    private val composerSeen = mutableListOf<ShortcutAction>()
    private var composerTakes = false
    private val controllerPatches = mutableListOf<TicketPatch>()
    private val controller = TicketActionsController({ controllerPatches += it }, { row }, { "me" })

    private fun router(rows: Map<String, Ticket> = mapOf("t1" to row), me: String? = "me") = TicketKeyRouter(
        openTicketId = { openId }, composerKeys = { { a -> composerSeen += a; composerTakes } }, controller = { controller },
        rowFor = { rows[it] }, patchRow = { r, p -> patches += r.id to p }, meId = { me }, openTicket = { opened += it },
    )

    @Test fun solveSpamAndAssignMeChangeTheRowUnderTheCursor() {
        val r = router()
        assertTrue(r.handle(ShortcutAction.Solve, "t1")); assertTrue(r.handle(ShortcutAction.Spam, "t1")); assertTrue(r.handle(ShortcutAction.AssignMe, "t1"))
        assertEquals(listOf("t1" to TicketPatch(status = TicketStatus.Solved), "t1" to TicketPatch(spam = true), "t1" to TicketPatch.assign("me")), patches)
    }

    @Test fun solveOnASolvedRowReopensIt() {
        router(mapOf("t1" to row.copy(status = TicketStatus.Solved))).handle(ShortcutAction.Solve, "t1")
        assertEquals(TicketPatch(status = TicketStatus.Open), patches.single().second)
    }

    @Test fun replyAndSnoozeOnARowOpenTheTicketWithTheActionWaiting() {
        val r = router()
        assertTrue(r.handle(ShortcutAction.Reply, "t1")); assertTrue(r.handle(ShortcutAction.Snooze, "t1"))
        assertEquals(listOf("t1", "t1"), opened)
        assertEquals(listOf(ShortcutAction.Reply, ShortcutAction.Snooze), r.takePending())
        assertEquals("each is handed out once", emptyList<ShortcutAction>(), r.takePending())
    }

    @Test fun theOpenTicketTakesItsOwnKeysFirstThenTheDialogs() {
        openId = "t1"
        val r = router()
        composerTakes = true
        assertTrue(r.handle(ShortcutAction.Reply, "t1")); assertEquals(listOf(ShortcutAction.Reply), composerSeen)
        composerTakes = false
        assertTrue(r.handle(ShortcutAction.Status, "t1"))
        assertEquals(emptyList<Pair<String, TicketPatch>>(), patches); assertEquals(0, opened.size)
        assertTrue(r.handle(ShortcutAction.Solve, "t1")); assertEquals(listOf(TicketPatch(status = TicketStatus.Solved)), controllerPatches)
    }

    @Test fun unknownRowsActionsOrNoTargetFallThrough() {
        val r = router()
        assertFalse(r.handle(ShortcutAction.Solve, null)); assertFalse(r.handle(ShortcutAction.Solve, "nope")); assertFalse(r.handle(ShortcutAction.Status, "t1"))
        assertFalse(router(me = null).handle(ShortcutAction.AssignMe, "t1"))
        assertEquals(0, patches.size)
    }
}
