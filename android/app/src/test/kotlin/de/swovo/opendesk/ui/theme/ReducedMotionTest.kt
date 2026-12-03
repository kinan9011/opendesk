package de.swovo.opendesk.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.ui.components.Busy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Motion: the system's "remove animations" setting is honoured, and nothing in the app moves by itself outside the platform's own animations. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReducedMotionTest {
    @get:Rule val rule = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val root = File("src/main").takeIf { it.isDirectory }?.let { File(it, "kotlin/de/swovo/opendesk") } ?: File("app/src/main/kotlin/de/swovo/opendesk")

    @Test fun theSettingIsReadFromTheSystemsAnimatorScale() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertTrue(reduceMotion(context))
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        assertEquals(false, reduceMotion(context))
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0.5f)
        assertEquals("a shorter animation is not no animation", false, reduceMotion(context))
    }

    @Test fun theThemeProvidesTheSystemSettingToEveryScreen() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var seen: Boolean? = null
        rule.setContent { OpendeskTheme { seen = LocalReduceMotion.current } }
        rule.waitForIdle()
        assertEquals(true, seen)
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    @Test fun theBusyIndicatorIsNamedAnnouncedAndStaticWhenMotionIsReduced() {
        rule.setContent { CompositionLocalProvider(LocalReduceMotion provides true) { Busy(Modifier.testTag("busy")) } }
        val node = rule.onNodeWithTag("busy").fetchSemanticsNode()
        assertEquals(listOf("Loading"), node.config.getOrNull(SemanticsProperties.ContentDescription))
        assertNotNull(node.config.getOrNull(SemanticsProperties.LiveRegion))
        // A still ring is only a picture of waiting: it must not tell TalkBack a percentage ("Loading, 65 percent").
        assertEquals(androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate, node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
    }

    @Test fun theBusyIndicatorSpinsWhenMotionIsAllowed() {
        rule.setContent { CompositionLocalProvider(LocalReduceMotion provides false) { Busy(Modifier.testTag("busy")) } }
        val node = rule.onNodeWithTag("busy").fetchSemanticsNode()
        assertEquals(listOf("Loading"), node.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("a spinning ring is indeterminate too", androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate, node.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo))
    }

    @Test fun noScreenDrawsItsOwnSpinnerOrStartsItsOwnAnimation() {
        val sources = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        val code = { f: File -> f.readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } } }
        val spinner = sources.filter { it.name != "Busy.kt" }.flatMap { f -> code(f).filter { it.contains("CircularProgressIndicator(") || it.contains("LinearProgressIndicator(") }.map { f.name + ": " + it.trim().take(80) } }
        assertEquals("use Busy() (one place decides what a busy mark does when motion is reduced)", emptyList<String>(), spinner)
        val own = Regex("""animate\w*AsState|AnimatedVisibility|AnimatedContent|rememberInfiniteTransition|animateContentSize|Crossfade|\btween\(|\bspring\(|updateTransition|Animatable\(""")
        val offenders = sources.filter { it.name != "Busy.kt" && it.name != "Motion.kt" && it.name != "SwipeActions.kt" }.flatMap { f -> code(f).filter { own.containsMatchIn(it) }.map { f.name + ": " + it.trim().take(80) } }
        assertEquals("a new animation must honour LocalReduceMotion (use Motion.kt) and be added here", emptyList<String>(), offenders)
    }
}
