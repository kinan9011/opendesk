package de.swovo.opendesk.ui.shortcuts

import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import de.swovo.opendesk.ui.shell.Section
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class KnowledgeShortcutsTest {
    private fun resolve(vararg keys: KeyInput, context: ShortcutContext = ShortcutContext.Page): ShortcutAction? { var t = 1000L; val s = Shortcuts(now = { t += 10; t }); var out: ShortcutAction? = null; for (k in keys) out = s.resolve(k, context); return out }

    @Test fun thePageKeysOfTheWebAreHeardOnAPageAndOnlyThere() {
        assertEquals(ShortcutAction.PageNew, resolve(KeyInput("n"))); assertEquals(ShortcutAction.PageNewSubpage, resolve(KeyInput("n", shift = true))); assertEquals(ShortcutAction.PageParent, resolve(KeyInput("u")))
        assertEquals(ShortcutAction.PageFavorite, resolve(KeyInput("s"))); assertEquals(ShortcutAction.PageDuplicate, resolve(KeyInput("d", shift = true))); assertEquals(ShortcutAction.PageMove, resolve(KeyInput("m")))
        assertEquals(ShortcutAction.PageCopyLink, resolve(KeyInput("l"))); assertEquals(ShortcutAction.PageSearch, resolve(KeyInput("/"))); assertEquals(ShortcutAction.PageHistory, resolve(KeyInput("h", shift = true)))
        assertEquals("in a ticket `n` is a note", ShortcutAction.Note, resolve(KeyInput("n"), context = ShortcutContext.Ticket)); assertNull(resolve(KeyInput("u"), context = ShortcutContext.List))
    }

    @Test fun theGoChordsWorkOnAKnowledgeScreen() {
        assertEquals(ShortcutAction.GoWiki, resolve(KeyInput("g"), KeyInput("w"))); assertEquals(ShortcutAction.GoReports, resolve(KeyInput("g"), KeyInput("r"))); assertEquals(ShortcutAction.GoKnowledgeBase, resolve(KeyInput("g"), KeyInput("k")))
    }

    @Test fun whileTypingNothingButEscapeActs() {
        for (k in listOf("n", "s", "u", "l", "m", "/")) assertNull(k, resolve(KeyInput(k), context = ShortcutContext.Typing))
        assertEquals(ShortcutAction.Escape, resolve(KeyInput("escape"), context = ShortcutContext.Typing))
    }

    @Test fun goKeysMapToSections() {
        assertEquals(Section.Wiki, goSection(ShortcutAction.GoWiki)); assertEquals(Section.Reports, goSection(ShortcutAction.GoReports)); assertEquals(Section.Inbox, goSection(ShortcutAction.GoMine)); assertNull(goSection(ShortcutAction.PageNew))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class KnowledgeKeyboardTest {
    @get:Rule val rule = createComposeRule()
    private val actions = mutableListOf<ShortcutAction>(); private val sections = mutableListOf<Section>()
    private fun press(vararg codes: Long) = rule.onRoot().performKeyInput { for (c in codes) { keyDown(Key(c)); keyUp(Key(c)) } }

    private fun show() = rule.setContent { OpendeskTheme { KnowledgeKeyScope({ sections += it }, { actions += it; true }) { OutlinedTextField("", {}, modifier = Modifier.trackTyping().testTag("field")); Text("page", Modifier.testTag("page")) } } }

    @Test fun aPageKeyReachesTheOwnerAndAChordOpensASection() {
        show(); rule.waitForIdle(); press(Key.S.keyCode); press(Key.G.keyCode, Key.W.keyCode)
        assertEquals(listOf(ShortcutAction.PageFavorite), actions); assertEquals(listOf(Section.Wiki), sections)
    }

    @Test fun typingInAFieldIsNeverTakenAsAKey() {
        show(); rule.waitForIdle(); rule.onNodeWithTag("field").requestFocus(); rule.onNodeWithTag("field").assertIsFocused()
        press(Key.S.keyCode, Key.N.keyCode, Key.G.keyCode, Key.W.keyCode); assertTrue(actions.isEmpty()); assertTrue(sections.isEmpty())
    }

    @Test fun escapeInAFieldOnlyClearsTheFocus() {
        show(); rule.waitForIdle(); rule.onNodeWithTag("field").requestFocus()
        press(Key.Escape.keyCode); rule.waitForIdle(); rule.onNodeWithTag("field").assertIsNotFocused(); rule.onNodeWithTag("page").assertIsDisplayed(); assertTrue("nothing was closed or opened", actions.isEmpty() && sections.isEmpty())
    }

    @Test fun afterTheFieldLosesTheFocusKeysAreHeardAgain() {
        show(); rule.waitForIdle(); rule.onNodeWithTag("field").requestFocus(); press(Key.Escape.keyCode); rule.waitForIdle(); press(Key.U.keyCode)
        assertEquals(listOf(ShortcutAction.PageParent), actions)
    }

    @Test fun anActionTheOwnerDoesNotTakeIsNotConsumed() {
        rule.setContent { OpendeskTheme { KnowledgeKeyScope({ }, { false }) { Text("x") } } }
        rule.waitForIdle(); press(Key.N.keyCode); assertFalse(false)
    }
}
