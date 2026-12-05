package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.UserRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SendHoldTest {
    private val ada = UserRef("me", "Ada")
    private val here = HeldOrigin("acc1", "w1")
    private fun reply(text: String = "Hi") = OutgoingMessage(MessageKind.Reply, "<p>$text</p>", text, status = TicketStatus.Solved)
    private fun note() = OutgoingMessage(MessageKind.Note, "<p>n</p>", "n")
    private fun restore(text: String = "Hi") = Restore(MessageKind.Reply, text, emptyList(), emptyList(), null, emptyList(), null, null, null, false, TicketStatus.Solved, emptyList(), emptyList())

    private class Rig(val scope: TestScope, val fail: Boolean = false) {
        val delivered = mutableListOf<HeldSend>(); val undone = mutableListOf<HeldSend>(); val failed = mutableListOf<HeldSend>()
        val hold = SendHold(scope.backgroundScope, { scope.currentTime }, deliver = { h -> delivered += h; !fail }, onUndone = { undone += it }, onFailed = { failed += it })
    }

    private fun TestScope.rig(fail: Boolean = false) = Rig(this, fail)

    @Test fun zeroSecondsSendsAtOnceAndHoldsNothing() = runTest {
        val r = rig()
        assertFalse(r.hold.submit("t1", reply(), restore(), ada, here, 0))
        runCurrent()
        assertEquals(1, r.delivered.size); assertTrue(r.hold.held.value.isEmpty())
    }

    @Test fun aNoteIsNeverHeldWhateverTheSetting() = runTest {
        val r = rig()
        assertFalse(r.hold.submit("t1", note(), restore(), ada, here, 30))
        runCurrent()
        assertEquals(1, r.delivered.size); assertTrue(r.hold.held.value.isEmpty())
    }

    @Test fun nothingIsSentBeforeTheHoldEnds() = runTest {
        val r = rig()
        assertTrue(r.hold.submit("t1", reply(), restore(), ada, here, 5))
        runCurrent(); assertEquals(0, r.delivered.size)
        advanceTimeBy(4_999); runCurrent()
        assertEquals("one millisecond short of five seconds", 0, r.delivered.size); assertEquals(1, r.hold.held.value.size)
    }

    @Test fun theReplyGoesOutExactlyWhenTheHoldEndsAndIsNotHeldAnyMore() = runTest {
        val r = rig()
        r.hold.submit("t1", reply(), restore(), ada, here, 5)
        advanceTimeBy(5_000); runCurrent()
        assertEquals(1, r.delivered.size); assertTrue(r.hold.held.value.isEmpty()); assertEquals("t1", r.delivered[0].ticketId)
        advanceTimeBy(60_000); runCurrent()
        assertEquals("sent once", 1, r.delivered.size)
    }

    @Test fun oneSecondAndTheLongestHoldAreBothHonoured() = runTest {
        val r = rig()
        r.hold.submit("t1", reply("a"), restore("a"), ada, here, 1)
        advanceTimeBy(999); runCurrent(); assertEquals(0, r.delivered.size)
        advanceTimeBy(1); runCurrent(); assertEquals(1, r.delivered.size)
        r.hold.submit("t1", reply("b"), restore("b"), ada, here, 30)
        advanceTimeBy(29_999); runCurrent(); assertEquals(1, r.delivered.size)
        advanceTimeBy(1); runCurrent(); assertEquals(2, r.delivered.size)
    }

    @Test fun theHoldKnowsWhenItEndsSoTheCountdownCanShowIt() = runTest {
        val r = rig()
        r.hold.submit("t1", reply(), restore(), ada, here, 10)
        val h = r.hold.held.value.single()
        assertEquals(10, h.seconds); assertEquals(currentTime + 10_000, h.releaseAtMs)
    }

    @Test fun undoSendsNothingAndGivesBackTheWholeComposerState() = runTest {
        val r = rig()
        val full = Restore(MessageKind.Reply, "Hello **Bo**", emptyList(), listOf("c@x.com"), listOf("bo@x.com"), listOf("b@x.com"), "m2", null, "sales@x.com", true, TicketStatus.Pending, emptyList(), emptyList())
        r.hold.submit("t1", reply("Hello"), full, ada, here, 5)
        val id = r.hold.held.value.single().id
        advanceTimeBy(2_000); runCurrent()
        val back = r.hold.undo(id)
        assertEquals(full, back?.restore); assertEquals(listOf(back), r.undone)
        advanceTimeBy(60_000); runCurrent()
        assertEquals("nothing was ever sent", 0, r.delivered.size); assertTrue(r.hold.held.value.isEmpty())
    }

    @Test fun undoWhenNothingIsHeldIsANoOp() = runTest {
        val r = rig()
        assertNull(r.hold.undo("nope")); assertTrue(r.undone.isEmpty())
    }

    @Test fun undoAfterTheReplyWentCannotTakeItBackOrSendItTwice() = runTest {
        val r = rig()
        r.hold.submit("t1", reply(), restore(), ada, here, 5)
        val id = r.hold.held.value.single().id
        advanceTimeBy(5_000); runCurrent()
        assertNull(r.hold.undo(id)); assertTrue(r.undone.isEmpty()); assertEquals(1, r.delivered.size)
    }

    @Test fun aSecondUndoDoesNothing() = runTest {
        val r = rig()
        r.hold.submit("t1", reply(), restore(), ada, here, 5)
        val id = r.hold.held.value.single().id
        r.hold.undo(id); assertNull(r.hold.undo(id)); assertEquals(1, r.undone.size)
    }

    @Test fun holdsAreIndependent() = runTest {
        val r = rig()
        r.hold.submit("t1", reply("a"), restore("a"), ada, here, 5)
        advanceTimeBy(3_000)
        r.hold.submit("t2", reply("b"), restore("b"), ada, here, 5)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(listOf("t1"), r.delivered.map { it.ticketId })
        advanceTimeBy(3_000); runCurrent()
        assertEquals(listOf("t1", "t2"), r.delivered.map { it.ticketId })
    }

    @Test fun aSendThatFailsIsReportedSoItIsNotLostSilently() = runTest {
        val r = rig(fail = true)
        r.hold.submit("t1", reply(), restore(), ada, here, 5)
        advanceTimeBy(5_000); runCurrent()
        assertEquals(1, r.failed.size); assertTrue(r.hold.held.value.isEmpty())
    }

    @Test fun flushSendsEveryMatchingHoldAtOnceAndLeavesTheOthers() = runTest {
        val r = rig()
        val other = HeldOrigin("acc1", "w2")
        r.hold.submit("t1", reply("a"), restore("a"), ada, here, 30)
        r.hold.submit("t2", reply("b"), restore("b"), ada, other, 30)
        r.hold.flush { it.origin == here }
        assertEquals(listOf("t1"), r.delivered.map { it.ticketId }); assertEquals(listOf("t2"), r.hold.held.value.map { it.ticketId })
        advanceTimeBy(30_000); runCurrent()
        assertEquals(listOf("t1", "t2"), r.delivered.map { it.ticketId })
    }

    @Test fun flushingAnAccountSendsItsHoldsAsThatAccountAndWorkspace() = runTest {
        val r = rig()
        val bob = HeldOrigin("acc2", "w9")
        r.hold.submit("t1", reply("a"), restore("a"), ada, here, 30)
        r.hold.submit("t5", reply("b"), restore("b"), ada, bob, 30)
        r.hold.flush { true }
        assertEquals(setOf(here to "t1", bob to "t5"), r.delivered.map { it.origin to it.ticketId }.toSet())
        assertTrue(r.hold.held.value.isEmpty())
        advanceTimeBy(60_000); runCurrent()
        assertEquals("the timers did not send them a second time", 2, r.delivered.size)
    }

    @Test fun flushOfAHoldThatFailsIsReported() = runTest {
        val r = rig(fail = true)
        r.hold.submit("t1", reply(), restore(), ada, here, 30)
        r.hold.flush { true }
        assertEquals(1, r.failed.size)
    }
}
