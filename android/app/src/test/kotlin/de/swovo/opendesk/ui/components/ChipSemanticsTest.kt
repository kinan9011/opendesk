package de.swovo.opendesk.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A chip that can be on or off says which, in words a screen reader speaks; a chip that is only a button says nothing of the kind. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChipSemanticsTest {
    @get:Rule val rule = createComposeRule()

    private fun selectedOf(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected)

    @Test fun aChoiceChipPublishesWhetherItIsOnAndFollowsTheTap() {
        var on by androidx.compose.runtime.mutableStateOf(false)
        rule.setContent { OpendeskTheme { Chip("Unread", on, { on = !on }, tag = "c") } }
        assertEquals(false, selectedOf("c"))
        rule.onNodeWithTag("c").performClick()
        assertEquals(true, selectedOf("c"))
    }

    @Test fun anActionChipIsAButtonWithNoSelectedState() {
        rule.setContent { OpendeskTheme { ActionChip("Solve", {}, tag = "a") } }
        assertNull(selectedOf("a"))
        assertEquals(androidx.compose.ui.semantics.Role.Button, rule.onNodeWithTag("a").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
    }

    @Test fun noChipIsCalledWithAConstantFalseSelection() {
        // A chip that is never selected is an action: it must be an ActionChip, or TalkBack would say "not selected" on a plain button.
        val root = File("src/main/kotlin").takeIf { it.isDirectory } ?: File("app/src/main/kotlin")
        val offenders = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().filter { Regex("""\bChip\(.*, (false|true), """).containsMatchIn(it) && !it.contains("fun Chip") && !it.contains("ActionChip(") }.map { f.name + ": " + it.trim().take(90) }
        }.toList()
        assertEquals("use ActionChip for a chip that is only a button", emptyList<String>(), offenders)
    }

    /** The thumb gets 48 dp; the eye gets a chip. The touch target, the layout footprint and the drawn pill are separate sizes. */
    @Test fun aChipIsDrawnSmallerThanItsTouchTargetWhichStaysAtLeast48dp() {
        rule.setContent { OpendeskTheme { androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.testTag("row")) { Chip("Unread", false, {}, tag = "c"); ActionChip("Solve", {}, tag = "a") } } }
        val density = androidx.compose.ui.unit.Density(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>())
        for (tag in listOf("c", "a")) assertTrue("$tag: touch bounds are at least 48 dp tall", rule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot.height / density.density >= 47.9f)
        assertTrue("the row keeps the 48 dp footprint the chips have always had", rule.onNodeWithTag("row").fetchSemanticsNode().boundsInRoot.height / density.density >= 47.9f)
        val pills = rule.onAllNodesWithTag("chip-pill", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("one pill per chip", 2, pills.size)
        for (p in pills) assertTrue("the pill is drawn at its own size, under 40 dp: ${p.boundsInRoot.height / density.density}", p.boundsInRoot.height / density.density < 40f && p.boundsInRoot.height > 0f)
    }
}
