package de.swovo.opendesk.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source rules behind the semantics audit: what no screen test can see because it is about every control, not a screen. */
class A11ySourceTest {
    private val root = (File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")).let { File(it, "kotlin/de/swovo/opendesk") }
    private val sources = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    private fun rel(f: File) = f.relativeTo(root).path
    private fun code(f: File) = f.readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }

    @Test fun sourcesWereFound() = assertTrue(sources.size > 100)

    @Test fun nothingIsTappedExceptThroughTheSharedTapModifier() {
        val offenders = sources.filter { rel(it) != "ui/components/Tap.kt" }.flatMap { f -> code(f).filter { Regex("""\.clickable\b|\bclickable\(""").containsMatchIn(it) }.map { rel(f) + ": " + it.trim().take(100) } }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun theTapModifierGivesARoleAndTheMinimumSize() {
        val tap = File(root, "ui/components/Tap.kt").readText()
        assertTrue("role = role" in tap && "minimumInteractiveComponentSize()" in tap && "role: Role = Role.Button" in tap)
    }

    @Test fun aCombinedClickAndATogglePassARole() {
        val offenders = sources.flatMap { f -> code(f).filter { (it.contains("combinedClickable(") || it.contains(".toggleable(")) && !it.contains("role =") }.map { rel(f) + ": " + it.trim().take(100) } }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun noScreenTakesAwayTheTouchMinimum() {
        val offenders = sources.filter { f -> code(f).any { it.contains("LocalViewConfiguration") || it.contains("LocalMinimumInteractiveComponentSize") } }.map(::rel)
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun anErrorLineIsALiveRegion() {
        val text = File(root, "ui/auth/AuthComponents.kt").readText()
        assertTrue("fun ErrorText" in text && "liveRegion = LiveRegionMode.Assertive" in text)
    }
}
