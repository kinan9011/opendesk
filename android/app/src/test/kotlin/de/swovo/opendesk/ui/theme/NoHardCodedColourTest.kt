package de.swovo.opendesk.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Colour comes from the design system. A literal colour outside `ui/theme` is allowed only where the colour is the content
 * (a QR code is black on white, a wiki canvas card carries its stored colour, a bot look's swatches are the look's
 * colours), each named here with its reason; and a text colour is one of the text roles of `ContrastTest`, never a
 * colour that fails 4.5:1 (the muted decoration colour, the status fills and the plain danger fill).
 */
class NoHardCodedColourTest {
    private val root = (File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")).let { File(it, "kotlin/de/swovo/opendesk") }
    private val sources = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    private fun rel(f: File) = f.relativeTo(root).path
    private fun code(f: File) = f.readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }

    private val literal = Regex("""Color\(0[xX][0-9A-Fa-f]{6,8}\)|Color\.(Red|Green|Blue|Black|White|Gray|Yellow|Cyan|Magenta)\b""")

    /** file -> why a literal colour is the content there. */
    private val allowed = mapOf(
        "ui/settings/QrCode.kt" to "a QR code must be dark modules on a light ground to scan, in either theme",
        "ui/auth/ProviderMarks.kt" to "a sign-in provider's logo is drawn in the colours its brand fixes",
        "ui/wiki/WikiCanvas.kt" to "a canvas card is drawn in the colour its page stores",
    )

    @Test fun sourcesWereFound() = assertTrue(sources.size > 100)

    @Test fun noLiteralColourOutsideTheDesignSystemExceptTheNamedOnes() {
        val offenders = sources.filter { !rel(it).startsWith("ui/theme/") && code(it).any { l -> literal.containsMatchIn(l) } }.map(::rel).filter { it !in allowed }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun everyAllowedFileStillNeedsItsLiteral() {
        for (file in allowed.keys) assertTrue("$file no longer holds a literal colour: remove it from the allowance", code(File(root, file)).any { literal.containsMatchIn(it) })
    }

    @Test fun noTextIsDrawnInAColourThatFailsFourAndAHalf() {
        val bad = Regex("""Text\(.*\bcolor = [\w.()]*\b(fg4|ok|warn|danger)\b(?!Fg|Text)""")
        val offenders = sources.filter { !rel(it).startsWith("ui/theme/") }.flatMap { f -> code(f).filter { bad.containsMatchIn(it) }.map { rel(f) + ": " + it.trim().take(120) } }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun theToneColoursOfAPillAreTheTextRoles() {
        val text = File(root, "ui/components/Components.kt").readText()
        assertTrue("Tone.Ok -> c.okText" in text && "Tone.Warn -> c.warnText" in text)
    }

    @Test fun placeholdersAndDividersAreNotTheMutedDecorationColour() {
        for (f in listOf("ui/auth/AuthComponents.kt", "ui/inbox/InboxList.kt", "ui/auth/AuthHost.kt", "ui/wiki/WikiPage.kt")) {
            val offenders = code(File(root, f)).filter { Regex("""(Text\(|placeholder).*fg4""").containsMatchIn(it) }
            assertEquals("$f", emptyList<String>(), offenders)
        }
    }
}
