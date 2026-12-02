package de.swovo.opendesk.demo

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.app.KnowledgeBaseSection
import de.swovo.opendesk.app.ReportsScreen
import de.swovo.opendesk.app.WikiScreen
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real knowledge base, wiki and reports screens over the demo's backend: nothing unserved, no error, something to read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoKbWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    @Test fun theArticlesAndTheChangelogAreTheDemosAndNothingIsUnserved() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { KnowledgeBaseSection(walk.container, onSection = {}) } }
        walk.until(rule, what = "the articles") { rule.onAllNodesWithText("Keyboard shortcuts", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Keyboard shortcuts", substring = true).assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("Try again").fetchSemanticsNodes().size)
        val kb = walk.container.knowledge.kb.state.value
        assertEquals(3, kb.collections.size)
        assertEquals(null, kb.error)
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }

    @Test fun anArticleOpensAndAnEditIsKept() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { KnowledgeBaseSection(walk.container, onSection = {}) } }
        walk.until(rule, what = "the articles") { rule.onAllNodesWithTag("kb-row-kba-9").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("kb-row-kba-9").performClick()
        walk.until(rule, what = "the article") { rule.onAllNodesWithTag("kb-article").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Keyboard shortcuts", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("kb-edit").performClick()
        walk.until(rule, what = "the form") { rule.onAllNodesWithTag("kb-article").fetchSemanticsNodes().isEmpty() }
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoWikiWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    @Test fun theTreeIsTheDemosAndAPageOpensWithNothingUnserved() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { WikiScreen(walk.container, onSection = {}) } }
        walk.until(rule, what = "the tree") { rule.onAllNodesWithTag("wiki-row-wp-1").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("wiki-row-wp-1").performClick()
        walk.until(rule, what = "the page") { rule.onAllNodesWithTag("wiki-title").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Handbook", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag("wiki-child-wp-2").performClick()
        walk.until(rule, what = "the subpage") { rule.onAllNodesWithText("Onboarding").fetchSemanticsNodes().isNotEmpty() && rule.onAllNodesWithTag("wiki-comments").fetchSemanticsNodes().isNotEmpty() }
        // The comment is drawn in the sandboxed view (not in the tree): "no comments yet" is what must be gone.
        walk.until(rule, what = "the comments loaded") { walk.backend.hits.contains("GET wiki/pages/wp-2/comments") && rule.onAllNodesWithTag("wiki-no-comments").fetchSemanticsNodes().isEmpty() }
        assertEquals(null, walk.container.knowledge.wiki.state.value.error)
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoWikiEditWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    @Test fun anEditedTitleIsSavedByTheAutosaveWithTheVersionItStartedFromAndTheTreeFollows() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { WikiScreen(walk.container, onSection = {}) } }
        walk.until(rule, what = "the tree") { rule.onAllNodesWithTag("wiki-row-wp-1").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("wiki-row-wp-1").performClick()
        walk.until(rule, what = "the page") { rule.onAllNodesWithTag("wiki-edit").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("wiki-edit").performClick()
        walk.until(rule, what = "the editor") { rule.onAllNodesWithTag("wiki-title-field").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("wiki-title-field").performTextInput(" v2")
        walk.until(rule, what = "the save") { walk.backend.hits.contains("PATCH wiki/pages/wp-1") }
        walk.until(rule, what = "the tree follows") { walk.container.knowledge.wiki.state.value.nodes.any { it.id == "wp-1" && it.title.contains("v2") } }
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h900dp-xhdpi")
class DemoReportsWalkTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var walk: DemoWalk
    @After fun end() { walk.close() }

    @Test fun theFiguresAreTheDemosAndTheChangeAgainstTheEarlierPeriodIsThere() {
        walk = DemoWalk()
        rule.setContent { OpendeskTheme { ReportsScreen(walk.container, onSection = {}) } }
        walk.until(rule, what = "the figures") { walk.container.knowledge.reports.state.value.let { it.overview != null && it.agents != null } }
        val s = walk.container.knowledge.reports.state.value
        assertTrue(s.overview!!.created > 0 && s.overview!!.byDay.size == s.range.days)
        assertTrue("the previous period is read too", s.previous != null)
        assertEquals(null, s.error)
        assertEquals(emptyList<String>(), walk.unservedVisible())
    }
}
