package de.swovo.opendesk.app

import de.swovo.opendesk.core.model.MailAction
import de.swovo.opendesk.ui.shortcuts.KeyInput
import de.swovo.opendesk.ui.shortcuts.ShortcutAction
import de.swovo.opendesk.ui.shortcuts.ShortcutContext
import de.swovo.opendesk.ui.shortcuts.Shortcuts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailKeyboardTest {
    private val ids = listOf("t1", "t2", "t3")
    private var open: String? = null
    private val acts = mutableListOf<Pair<MailAction, String>>()
    private val composed = mutableListOf<Pair<ShortcutAction, String>>()
    private var starred = setOf<String>()
    private var closed = 0
    private val keys = MailKeyboard({ ids }, { open }, { open = it; }, { it in starred }, { true }, { a, id -> acts += a to id }, { a, id -> composed += a to id }, {}, { closed++; open = null }, { _, _ -> })

    @Test fun jAndKMoveTheCursorAndEnterOpens() {
        keys.handle(ShortcutAction.MailNext); keys.handle(ShortcutAction.MailNext); assertEquals("t2", keys.cursor)
        keys.handle(ShortcutAction.MailPrevious); keys.handle(ShortcutAction.MailPrevious); assertEquals("t1", keys.cursor)
        keys.handle(ShortcutAction.MailOpen); assertEquals("t1", open)
    }

    @Test fun anActionAfterATapGoesToTheTappedRow() {
        keys.handle(ShortcutAction.MailNext); keys.opened("t3")          // the person tapped another row
        keys.handle(ShortcutAction.MailArchive); assertEquals(listOf(MailAction.Archive to "t3"), acts)
    }

    @Test fun theOpenConversationWinsOverTheCursor() {
        keys.opened("t1"); open = "t2"; keys.handle(ShortcutAction.MailTrash); assertEquals(listOf(MailAction.Trash to "t2"), acts)
    }

    @Test fun starTogglesByTheCurrentState() {
        keys.opened("t1"); keys.handle(ShortcutAction.MailStar); starred = setOf("t1"); keys.handle(ShortcutAction.MailStar)
        assertEquals(listOf(MailAction.Star to "t1", MailAction.Unstar to "t1"), acts)
    }

    @Test fun nothingActsWithoutATarget() { assertTrue(keys.handle(ShortcutAction.MailSpam)); assertTrue(acts.isEmpty()) }

    @Test fun replyKeysGoToTheTarget() {
        keys.opened("t2"); keys.handle(ShortcutAction.MailReply); keys.handle(ShortcutAction.MailForward)
        assertEquals(listOf(ShortcutAction.MailReply to "t2", ShortcutAction.MailForward to "t2"), composed)
    }

    @Test fun otherActionsAreNotMine() { assertFalse(keys.handle(ShortcutAction.Solve)) }

    @Test fun movingWhileAConversationIsOpenOpensTheNeighbour() {
        keys.opened("t1"); open = "t1"; keys.handle(ShortcutAction.MailNext); assertEquals("t2", open)
    }
}

class MailShortcutsTest {
    private val keys = Shortcuts { 1_000L }
    private fun press(key: String, context: ShortcutContext = ShortcutContext.Mail, ctrl: Boolean = false, shift: Boolean = false) = keys.resolve(KeyInput(key, ctrl = ctrl, shift = shift), context)

    @Test fun theWebsMailKeys() {
        assertEquals(ShortcutAction.MailNext, press("j")); assertEquals(ShortcutAction.MailArchive, press("e")); assertEquals(ShortcutAction.MailTrash, press("#")); assertEquals(ShortcutAction.MailSpam, press("!"))
        assertEquals(ShortcutAction.MailStar, press("s")); assertEquals(ShortcutAction.MailUnread, press("u", shift = true)); assertEquals(ShortcutAction.MailRead, press("i", shift = true))
        assertEquals(ShortcutAction.MailReply, press("r")); assertEquals(ShortcutAction.MailReplyAll, press("a")); assertEquals(ShortcutAction.MailForward, press("f"))
        assertEquals(ShortcutAction.MailComment, press("c", shift = true)); assertEquals(ShortcutAction.MailSearch, press("/"))
    }

    @Test fun mailKeysAreNotHeardInTheTicketListNorWhileTyping() {
        assertEquals(ShortcutAction.NextTicket, press("j", ShortcutContext.List)); assertNull(press("e", ShortcutContext.Typing)); assertNull(press("#", ShortcutContext.Typing))
    }

    @Test fun escapeWhileTypingOnlyClearsFocusAndInTheListClosesTheConversation() {
        assertEquals("the shared Escape, which the host answers by leaving the field", ShortcutAction.Escape, press("escape", ShortcutContext.Typing))
        assertEquals(ShortcutAction.MailEscape, press("escape", ShortcutContext.Mail))
    }

    @Test fun ollieIsHeardEverywhereIncludingWhileTypingAndGoMailIsAChord() {
        assertEquals(ShortcutAction.Ollie, press("j", ShortcutContext.Typing, ctrl = true)); assertEquals(ShortcutAction.Ollie, press("j", ShortcutContext.List, ctrl = true))
        assertNull(press("g", ShortcutContext.Mail)); assertEquals(ShortcutAction.GoMail, press("a", ShortcutContext.Mail))
    }
}
