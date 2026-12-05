package de.swovo.opendesk.demo

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import de.swovo.opendesk.app.InboxSection
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * M1: every control the ticket screen draws, tapped for real over the demo backend. The details pane, a message card, the composer
 * and the inbox's bulk bar are driven through the real screen. Each tap that reaches the server must find its route (an unserved
 * route answers 404, which the ticket store reads as "the ticket is gone"), and the ticket stays on screen unless the tap is the one
 * that merges or deletes it. [seen] is every actionable node ever drawn in those areas; the walk ends by failing for one that was
 * never tapped and is not named in [NO_ROUTE] with the reason it needs no request.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h900dp-xhdpi")
class DemoTicketControlsWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    private val seen = linkedSetOf<String>()
    private val tapped = linkedSetOf<String>()
    @After fun end() { if (::walk.isInitialized) walk.close() }

    private val ids = Regex("-(msg|tkt|thr|con|att|tag|usr|mbx|team|sr)-[\\w-]+$")
    private val scopes = listOf("details", "composer", "bulk-bar", "thread")
    private val overlay = listOf("pick-", "confirm-", "thread-", "note-", "merge-", "field-")

    /** A control family: an option of a picker is one control, and a message's header is one whoever wrote it. */
    private fun family(key: String) = when {
        key.startsWith("pick-") -> "pick-*"
        key.startsWith("text:") && key !in listOf("text:Status", "text:Priority", "text:Assignee", "text:Team", "text:Labels") -> "message-header"
        else -> key
    }

    /** A control's name: its tag (without the data id in it) or the first text it shows. */
    private fun keyOf(n: SemanticsNode): String? {
        val tag = n.config.getOrNull(SemanticsProperties.TestTag)
        val text = n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        return (tag ?: text?.let { "text:$it" })?.replace(ids, "-*")?.let(::family)
    }

    /** A moment of frames: the screens run a spinner the test clock never calls idle, so waitForIdle would wait for ever. */
    private fun idle() { rule.mainClock.advanceTimeBy(300) }

    private fun observe() {
        idle()
        for (s in scopes) for (n in rule.onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(s))).fetchSemanticsNodes()) keyOf(n)?.let { seen += it }
        for (n in rule.onAllNodes(hasClickAction()).fetchSemanticsNodes()) keyOf(n)?.takeIf { k -> overlay.any { k.startsWith(it) } || k == "bulk-all" }?.let { seen += it }
    }

    private fun present(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    private fun awaitTag(tag: String) {
        try { walk.until(rule, what = "tag $tag") { rule.mainClock.advanceTimeByFrame(); present(tag) } } catch (e: AssertionError) {
            val drawn = rule.onAllNodes(hasClickAction()).fetchSemanticsNodes().mapNotNull { keyOf(it) }
            throw AssertionError("${e.message}; actionable nodes drawn: $drawn", e)
        }
    }
    private fun settle(what: String, condition: () -> Boolean) = walk.until(rule, what = what, condition = condition)
    private fun type(tag: String, text: String) { awaitTag(tag); observe(); rule.onNodeWithTag(tag).performTextInput(text); tapped += family(tag) }
    private fun ticket() = walk.container.ticket.value!!.state.value
    private fun tickets() = walk.container.inbox.state.value.tickets

    private fun click(node: androidx.compose.ui.test.SemanticsNodeInteraction, name: String, scroll: Boolean = false) { if (scroll) node.performScrollTo(); node.performClick(); tapped += family(name); idle() }

    private fun tap(tag: String) {
        awaitTag(tag); observe()
        // The thread is a lazy list, newest at the end: bring the message's own control into view the way a person scrolls to it.
        if (listOf("edit-", "delete-", "retract-").any { tag.startsWith(it) }) rule.onNodeWithTag("thread").performScrollToNode(hasTestTag(tag))
        tapNow(tag)
    }

    private fun tapNow(tag: String) { click(rule.onAllNodesWithTag(tag).onFirst(), tag.replace(ids, "-*"), scroll = tag.startsWith("quick-") || (tag.startsWith("bulk-") && tag !in listOf("bulk-all", "bulk-clear", "bulk-count"))) }

    private fun tapText(text: String, within: String = "details") {
        val m = hasClickAction() and hasText(text) and hasAnyAncestor(hasTestTag(within))
        walk.until(rule, what = "text $text in $within") { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
        observe(); click(rule.onAllNodes(m).onFirst(), "text:$text", scroll = within == "details")
    }

    private fun tapStarting(prefix: String, name: String) {
        val m = SemanticsMatcher("a node tagged $prefix…") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }
        walk.until(rule, what = "a node tagged $prefix") { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
        observe(); click(rule.onAllNodes(m).onFirst(), name)
    }

    private fun nothingBroke(step: String) {
        assertEquals("unserved after $step", emptyList<String>(), walk.unservedVisible())
        assertFalse("the ticket went away after $step", present("ticket-gone"))
    }

    @Test fun everyControlOfTheTicketScreenIsTappedOverTheStrictBackendAndNothingIsUnserved() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { InboxSection(walk.container) } }
        walk.until(rule, what = "the list") { present("ticket-row-tkt-2") }
        rule.onNodeWithTag("ticket-row-tkt-2").performClick()
        awaitTag("thread"); awaitTag("details")
        detailsPane()
        messageAndComposer()
        bulkBar()
        mergeThenDelete()
        val missing = seen.filter { it !in tapped && it !in NO_ROUTE.keys }
        assertEquals("drawn controls no step taps (add a step or name why it needs no request in NO_ROUTE)", emptyList<String>(), missing)
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }

    private fun detailsPane() {
        // Each picker: open, choose, the patch is served and the ticket follows.
        tapText("Status"); awaitTag("picker"); tap("pick-Pending")
        settle("pending") { ticket().ticket?.status?.name == "Pending" }; nothingBroke("status")
        tapText("Priority"); awaitTag("picker"); tap("pick-Urgent")
        settle("urgent") { ticket().ticket?.priority?.name == "Urgent" }; nothingBroke("priority")
        tapText("Assignee"); awaitTag("picker"); tap("pick-none")
        settle("unassigned") { ticket().ticket?.assignee == null }; nothingBroke("assignee")
        tapText("Team"); awaitTag("picker"); tap("pick-none"); nothingBroke("team")
        tap("quick-assign-me"); settle("assigned") { ticket().ticket?.assignee?.id == DemoSeed.USER_ID }; nothingBroke("assign me")
        tap("quick-solve"); settle("solved") { ticket().ticket?.status?.isDone == true }; nothingBroke("solve")
        tap("quick-reopen"); settle("reopened") { ticket().ticket?.status?.isDone == false }; nothingBroke("reopen")
        tap("quick-spam"); settle("spam") { ticket().ticket?.spam == true }; nothingBroke("spam")
        tap("quick-spam"); settle("not spam") { ticket().ticket?.spam == false }; nothingBroke("not spam")
        // A side conversation, a note edit and a merge open a dialog with a text field; those go through the store below.
        observe()
        // Labels stay open after a tap: the last picker of the walk.
        tapText("Labels"); awaitTag("picker")
        val label = walk.container.lookups.state.value.tags.first { t -> ticket().ticket?.tags?.none { it.id == t.id } == true }
        tap("pick-${label.id}"); settle("label added") { ticket().ticket?.tags?.any { it.id == label.id } == true }
        nothingBroke("labels")
    }

    private fun messageAndComposer() {
        // A chat reply of mine goes out and can be taken back.
        tap("composer-collapsed"); awaitTag("composer-field")
        type("composer-field", "A chat answer from me."); tap("composer-send")
        settle("the reply") { ticket().messages.any { it.bodyText == "A chat answer from me." && !it.isLocal } }; nothingBroke("reply")
        val mine = ticket().messages.first { it.bodyText == "A chat answer from me." }
        tap("retract-${mine.id}"); awaitTag("confirm"); tap("confirm-ok")
        settle("taken back") { ticket().messages.first { it.id == mine.id }.isNote }; nothingBroke("retract")
        // A note: add, edit, delete.
        tap("composer-note"); awaitTag("composer-field"); type("composer-field", "A private thought."); tap("composer-send")
        settle("the note") { ticket().messages.any { it.bodyText == "A private thought." && !it.isLocal } }
        val note = ticket().messages.first { it.bodyText == "A private thought." }
        observe(); storeLevel(note)
        settle("edited") { ticket().messages.first { it.id == note.id }.bodyText.contains("Edited.") }; nothingBroke("edit note")
        tap("delete-${note.id}"); awaitTag("confirm"); tap("confirm-ok")
        settle("deleted") { ticket().messages.none { it.id == note.id && it.deletedAt == null } }; nothingBroke("delete note")
        // The rest of the composer and a message's own header.
        tap("composer-collapsed"); awaitTag("composer-field")
        type("composer-field", "Hello {{ticket.number}}")
        // Formatting (the toggle is new): the row opens and every button is tapped. A mark with no selection waits for typing, a list covers the line and a
        // second tap takes it off, and a link asks for an address, which the empty one is refused for. Nothing is requested; what goes out is the send below.
        tap("composer-format"); awaitTag("composer-format-row")
        for (button in listOf("format-bold", "format-italic", "format-underline")) tap(button)
        tap("format-bullet"); tap("format-bullet"); tap("format-numbered"); tap("format-numbered")
        tap("format-link"); awaitTag("link-input"); type("link-input", "javascript:alert(1)"); tap("link-add"); awaitTag("link-error"); tap("format-link"); nothingBroke("formatting")
        tap("composer-preview"); awaitTag("reply-preview"); tap("preview-done"); nothingBroke("preview")
        tap("composer-saved-replies"); awaitTag("picker")
        walk.container.lookups.state.value.savedReplies.firstOrNull()?.let { tap("pick-${it.id}") }
        nothingBroke("saved replies")
        tap("composer-attach"); nothingBroke("attach")
        for (m in ticket().messages.filter { it.deletedAt == null }.take(2)) tapText(m.authorName, "message-${m.id}")
        tap("kind-note"); tap("kind-reply")
        tap("composer-send-status"); awaitTag("send-status-solved"); tap("send-status-solved"); settle("sent and solved") { ticket().ticket?.status?.isDone == true && ticket().messages.any { it.bodyText.startsWith("Hello ") && !it.isLocal } }; nothingBroke("send and solve")
        tap("composer-collapsed"); tap("composer-close"); nothingBroke("composer")
        tap("quick-reopen"); settle("reopened") { ticket().ticket?.status?.isDone == false }; nothingBroke("reopen after send and solve")
    }

    /**
     * A dialog with a text field never lets Robolectric's main looper idle (a bare Dialog with a BasicTextField hangs setContent), so
     * the screen cannot be driven past opening one. What those four dialogs end in is the store call the screen makes, run on the
     * same container: a side conversation (start, reply, close, reopen) and a note's edit. They are named in [NO_ROUTE] for that reason.
     */
    private fun storeLevel(note: de.swovo.opendesk.core.model.Message) {
        val store = walk.container.ticket.value!!
        val me = store.state.value.ticket!!.assignee!!
        offMain("the side conversation and the note edit") {
            val thread = store.startThread(listOf("partner@elsewhere.example"), emptyList(), "Question for the vendor", "<p>Can you check this?</p>", true, emptyList())
            store.replyInThread(thread.id, "<p>Following up.</p>", me)
            store.setThread(thread, de.swovo.opendesk.core.model.ThreadStatus.Closed)
            store.setThread(thread.copy(status = de.swovo.opendesk.core.model.ThreadStatus.Closed), de.swovo.opendesk.core.model.ThreadStatus.Open)
            store.editNote(note, "<p>A private thought. Edited.</p>")
        }
        assertEquals("a thread started once", 1, walk.backend.hits.count { it == "POST tickets/tkt-2/threads" })
        nothingBroke("store-level dialogs")
    }

    /** Runs a store call off the main thread (the stores hop to it, and the test's main thread is the one that pumps the looper) and waits with the rule. */
    private fun offMain(what: String, block: suspend () -> Unit) {
        val done = java.util.concurrent.atomic.AtomicReference<Result<Unit>?>(null)
        @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Default) { done.set(runCatching { block() }) }
        walk.until(rule, what = what) { done.get() != null }
        done.get()!!.getOrThrow()
    }

    /** A long press opens the row's menu (Select is its first row); once tickets are picked a long press adds the next. */
    private fun select(vararg ids: String) {
        for (id in ids) {
            rule.onNodeWithTag("ticket-row-$id").performTouchInput { longClick() }
            idle()
            if (present("row-menu-select")) tap("row-menu-select")
        }
        awaitTag("bulk-bar")
    }
    /** The bar clears its selection when the request has answered; its chips ignore taps until then. */
    private fun bulkDone() {
        try { settle("the bulk request to finish") { !present("bulk-bar") } } catch (e: AssertionError) {
            val texts = rule.onAllNodes(SemanticsMatcher("any text") { it.config.getOrNull(SemanticsProperties.Text) != null }).fetchSemanticsNodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            throw AssertionError("${e.message}; texts on screen: $texts", e)
        }
        bulkSent.add(walk.backend.hits.count { it == "POST tickets/bulk" })
    }
    private val bulkSent = mutableListOf<Int>()
    private fun reselect(vararg ids: String) { if (!present("bulk-bar")) select(*ids) }

    private fun bulkBar() {
        // The default list is the person's own few tickets: the wider "All open" folder has enough to select from.
        tapNow("header-menu"); awaitTag("scope-picker"); tapNow("scope-folder:open")
        walk.until(rule, what = "the open folder's rows") { rule.onAllNodes(SemanticsMatcher("a ticket row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("ticket-row-") == true }).fetchSemanticsNodes().size >= 6 }
        // The rows drawn (a lazy list draws what fits), minus the open ticket: five of them, disjoint for each step.
        val rows = rule.onAllNodes(SemanticsMatcher("a ticket row") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("ticket-row-") == true }).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag].removePrefix("ticket-row-") }.filter { it != "tkt-2" }
        assertTrue("the list draws five other tickets: $rows", rows.size >= 5)
        val a = rows[0]; val b = rows[1]; val c = rows[2]; val d = rows[3]; val g = rows[4]
        // One ticket each (the two-ticket and all-matching forms are the backend tests'): a solve, an assign, the pickers on c, its status last, a spam, a delete.
        select(a)
        tap("bulk-solve"); settle("solved") { tickets().none { it.id == a } }; bulkDone(); nothingBroke("bulk solve")
        select(b)
        tap("bulk-assign-me"); settle("assigned") { tickets().first { it.id == b }.assignee?.id == DemoSeed.USER_ID }; bulkDone(); nothingBroke("bulk assign me")
        for ((chip, pick) in listOf("bulk-priority" to "pick-High", "bulk-assignee" to "pick-none", "bulk-team" to "pick-none")) {
            reselect(c); tap(chip); awaitTag("picker"); tap(pick); bulkDone(); nothingBroke(chip)
        }
        reselect(c); tap("bulk-label"); awaitTag("picker"); tap("pick-${walk.container.lookups.state.value.tags.first().id}"); bulkDone(); nothingBroke("bulk label")
        reselect(c); tap("bulk-status"); awaitTag("picker"); tap("pick-Pending"); settle("pending") { tickets().none { it.id == c } }; bulkDone(); nothingBroke("bulk status")
        select(d); tap("bulk-spam"); bulkDone(); val marked = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        offMain("the spam flag read back") { marked.set(walk.container.session.api.get<de.swovo.opendesk.core.model.Ticket>("v1/tickets/$d").spam) }
        assertEquals("the ticket $d was marked as spam on the server (rows $rows, bulk requests after each step $bulkSent)", true, marked.get()); nothingBroke("bulk spam")
        select(g); if (present("bulk-all")) { tap("bulk-all"); tap("bulk-all") }
        tap("bulk-clear"); settle("cleared") { !present("bulk-bar") }
        select(g); tap("bulk-delete"); awaitTag("confirm"); tap("confirm-ok")
        settle("deleted") { tickets().none { it.id == g } }; nothingBroke("bulk delete")
    }

    private fun mergeThenDelete() {
        // Merge the open ticket into another: its search field is in a dialog, so the store merges, and the list follows.
        // Picking the "All open" folder closed the pane: open the ticket again.
        rule.onNodeWithTag("ticket-row-tkt-2").performClick(); awaitTag("details")
        walk.until(rule, what = "the first ticket's details") { ticket().ticket?.id == "tkt-2" }
        observe()
        val into = tickets().first { it.id != "tkt-2" }
        offMain("the merge") { walk.container.ticket.value!!.merge(into) }
        settle("the merged ticket to leave the list") { tickets().none { it.id == "tkt-2" } }
        assertEquals(emptyList<String>(), walk.unservedVisible())
        // Open another ticket and delete it.
        val next = tickets().first { it.id != "tkt-2" }
        rule.onNodeWithTag("ticket-row-${next.id}").performClick(); awaitTag("details")
        walk.until(rule, what = "the ticket's details") { ticket().ticket?.id == next.id }
        tap("quick-delete"); awaitTag("confirm"); tap("confirm-ok")
        settle("the deleted ticket to leave the list") { tickets().none { it.id == next.id } }
        // Last: a snoozed ticket wakes on a timer in the small piece that shows it. With the clock running by itself that timer never lets
        // the test idle, and a stopped clock stops scrolling, so this is the final step and nothing is fetched after it.
        val third = tickets().first()
        rule.onNodeWithTag("ticket-row-${third.id}").performClick(); awaitTag("details")
        walk.until(rule, what = "the third ticket's details") { ticket().ticket?.id == third.id }
        tap("quick-snooze"); awaitTag("picker"); tap("pick-later")
        rule.mainClock.autoAdvance = false
        settle("snoozed") { ticket().ticket?.snoozedUntil != null }
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }

    companion object {
        /** Drawn actionable nodes with no request behind them. */
        val NO_ROUTE = mapOf(
            "composer-reply" to "opens the composer; local",
            "kind-side" to "opens the side conversation sheet, whose requests are the side conversation steps; local",
            "ticket-details-toggle" to "shows or hides the pane; local",
            "chip-status" to "opens the status picker, whose pick is tapped from the details row; local",
            "chip-priority" to "opens the priority picker, whose pick is tapped from the details row; local",
            "chip-assignee" to "opens the assignee picker, whose pick is tapped from the details row; local",
            "chip-team" to "opens the team picker, whose pick is tapped from the details row; local",
            "chip-add-label" to "opens the label picker, whose pick is tapped in the labels step; local",
            "ticket-back-icon" to "closes the pane on a compact screen; local",
            "composer-from" to "opens the picker of addresses a reply goes out from; local",
            "thread-cancel" to "closes the new-thread form; local",
            "confirm-cancel" to "closes a confirmation; local",
            "note-cancel" to "closes the note editor; local",
            "thread-history" to "a tick box inside the new-thread form; local",
            "new-thread-chip" to "opens a dialog with text fields; the request is the store's startThread (storeLevel)",
            "quick-merge" to "opens a dialog with a search field; the request is the store's merge (mergeThenDelete)",
            "edit-*" to "opens a dialog with a text field; the request is the store's editNote (storeLevel)",
            "thread-*" to "opens a dialog with a text field; the requests are the store's replyInThread and setThread (storeLevel)",
        )
    }
}
