package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A claim in the contract about the demo, accessibility or the release names the tests that back it, and those tests exist. The Play kit says only what the app does. */
class DocsClaimsTest {
    private val repo = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "contracts/native.md").exists() }
    private val tests = File(repo, "android/app/src/test").walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f -> Regex("""(?m)^(?:abstract |open )?class (\w+Test)\b""").findAll(f.readText()).map { it.groupValues[1] } + f.nameWithoutExtension }.toSet()
    private val native = File(repo, "contracts/native.md").readText()
    private val section = native.substringAfter("### Demo, accessibility and release on Android").substringBefore("## Web Push (browsers)")

    @Test fun everyBulletOfTheSectionNamesTestsAndTheyExist() {
        val bullets = section.lines().filter { it.startsWith("- **") }.filterNot { it.startsWith("- **Not built") }
        assertTrue(bullets.size >= 6)
        for (b in bullets) {
            val named = Regex("""\[tests: ([^\]]+)]""").find(b)?.groupValues?.get(1)?.split(", ") ?: error("no [tests: ...] in: ${b.take(60)}")
            for (t in named) assertTrue("$t is a test class of this project", t in tests)
        }
    }

    @Test fun theDeviationsFromTheWebPaletteAreListedExactly() {
        assertTrue("fg3" in section && "okText" in section && "warnText" in section && "#606060" in section && "#A0A0A0" in section)
    }

    @Test fun thePlayKitIsCompleteHasNoEmDashAndItsClaimsCiteExistingFiles() {
        val play = File(repo, "android/play")
        val files = listOf("listing-en-US.md", "data-safety.md", "content-rating.md", "privacy-policy.md", "permissions.md", "screenshots.md", "review-notes.md", "release-notes-template.md")
        for (f in files) assertTrue("$f exists", File(play, f).isFile)
        for (f in files + listOf("../README.md")) assertFalse("$f has an em dash", File(play, f).readText().contains('—'))
        val listing = File(play, "listing-en-US.md").readText()
        fun part(h: String) = listing.substringAfter(h).substringBefore("\n## ").trim()
        assertTrue("title", part("## Title (30 characters at most)").length <= 30)
        assertTrue("short description", part("## Short description (80 characters at most)").length <= 80)
        assertTrue("full description", part("## Full description (4000 characters at most)").length <= 4000)
        val safety = File(play, "data-safety.md").readText()
        val cited = Regex("`((?:app/src|android/app/src)[^`]+)`").findAll(safety).map { it.groupValues[1].removePrefix("android/") }.toSet()
        assertTrue(cited.size >= 8)
        for (c in cited) assertTrue("$c exists", File(repo, "android/$c").exists())
        // Every row of every table ends in its source: a file that exists, or "none" where nothing backs the answer (it is then a claim of absence).
        val rows = safety.lines().filter { it.startsWith("|") && !it.startsWith("| ---") }.drop(0).filterNot { it.startsWith("| data type") || it.startsWith("| question") }
        assertTrue("the tables have rows", rows.size >= 10)
        for (row in rows) {
            val source = row.trim().trimEnd('|').substringAfterLast("|").trim()
            val paths = Regex("`([^`]+)`").findAll(source).map { it.groupValues[1] }.toList()
            assertTrue("a row without a source: ${row.take(70)}", source == "none" || paths.isNotEmpty())
            for (p in paths) assertTrue("$p (row: ${row.take(50)}) exists", File(repo, "android/$p").exists() || File(repo, "android/app/src/test/kotlin/de/swovo/opendesk/$p").exists())
        }
        for (test in Regex("`(\\w+Test)`").findAll(safety).map { it.groupValues[1] }) assertTrue("$test (named in data-safety.md) is a test class", test in tests)
        for (f in files) assertFalse("$f claims a TalkBack run that did not happen", Regex("(?i)with TalkBack|tested with TalkBack|TalkBack-tested|verified with TalkBack").containsMatchIn(File(play, f).readText()))
        assertEquals("the privacy page exists", true, File(repo, "site/src/pages/privacy.astro").isFile)
        assertTrue("https://opendesk.sh/privacy" in File(play, "privacy-policy.md").readText())
    }

    @Test fun theReadmeRunbookMarksWhatIsOutsideTheRepository() {
        val readme = File(repo, "android/README.md").readText()
        assertTrue("BLOCKED_ENVIRONMENT" in readme && "ANDROID_KEYSTORE_BASE64" in readme && "PLAY_SERVICE_ACCOUNT_JSON" in readme && "FCM_API_KEY" in readme)
        assertFalse("no google-services.json is ever added", Regex("""(?i)add\s+`?google-services\.json""").containsMatchIn(readme.replace("Do not add `google-services.json`", "")))
    }
}
