package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Rules about what the sources may contain, checked on the text. They hold the invariants that
 * no single behaviour test can: nothing logs, nothing opens a second web surface, nothing
 * persists a token by another road.
 */
class SourceInvariantsTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val root = File(main, "kotlin/de/swovo/opendesk")
    private val sources: List<File> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    /** The code of a file: comment lines left out, since comments may name what the code must not do. */
    private fun text(file: File) = file.readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }.joinToString("\n")
    private fun rel(file: File) = file.relativeTo(root).path
    private fun offenders(inDirs: List<String>? = null, except: List<String> = emptyList(), match: (String) -> Boolean): List<String> =
        sources.filter { f -> inDirs?.any { rel(f).startsWith(it) } ?: true }
            .filter { f -> except.none { rel(f).endsWith(it) } }
            .filter { match(text(it)) }.map(::rel)

    @Test fun sourcesWereFound() {
        assertTrue("found ${sources.size} sources under ${root.absolutePath}", sources.size > 10)
    }

    @Test fun noRawLogging() {
        val bad = offenders(except = listOf("core/support/AppLog.kt")) { src ->
            Regex("""android\.util\.Log|\bLog\.[dviwe]\(|\bprintln\(|printStackTrace|System\.(out|err)""").containsMatchIn(src)
        }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun neverSetsAnOriginHeader() {
        val bad = offenders { Regex("""["']Origin["']""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noCleartextLiteralsOutsideDebug() {
        val bad = offenders { Regex("""["']http://|["']ws://""").containsMatchIn(it) }
        // The validators name the dev scheme to build and compare it; nothing else may.
        assertEquals(listOf("core/instance/InstanceUrl.kt"), bad.sorted())
    }

    @Test fun cleartextIsPermittedOnlyForTheDevelopmentMachineInDebug() {
        val resources = main.walkTopDown().filter { it.isFile && it.extension == "xml" }.toList()
        assertEquals("the release app has no cleartext rule", emptyList<String>(), resources.filter { it.readText().contains("cleartextTrafficPermitted=\"true\"") }.map { it.name })
        val debug = File(main.parentFile, "debug/res/xml/network_security_config_debug.xml").readText()
        val domains = Regex("""<domain[^>]*>([^<]+)</domain>""").findAll(debug).map { it.groupValues[1] }.toList()
        assertEquals(listOf("localhost", "10.0.2.2"), domains)
        assertTrue(!debug.contains("<base-config"))
        assertTrue(File(main, "AndroidManifest.xml").readText().contains("android:usesCleartextTraffic=\"false\""))
    }

    @Test fun noWebViewOutsideTurnstile() {
        val bad = offenders(except = listOf("ui/turnstile/Turnstile.kt")) { Regex("""WebView|addJavascriptInterface|loadUrl""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun authAndAccountScreensNeverSaveState() {
        val bad = offenders(listOf("ui/auth", "ui/account", "core/session", "core/stores")) { Regex("""rememberSaveable|Parcelable|Bundle|SavedStateHandle|onSaveInstanceState""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun accessTokenIsNotPersisted() {
        // Only the sealed vault and the client's slot touch storage; the access token has no road to either.
        val bad = offenders(except = listOf("core/net/ApiClient.kt")) { Regex("""accessToken[^\n]*(slot|vault|prefs|DataStore|putString|edit\()""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
        val client = text(File(root, "core/net/ApiClient.kt"))
        assertTrue("access token is memory-only", !Regex("""slot\.set\([^)]*access""", RegexOption.IGNORE_CASE).containsMatchIn(client))
    }

    @Test fun noGoogleServicesFileAndNoPlugin() {
        val module = if (File("src/main").isDirectory) File(".") else File("app")
        assertTrue(!File(module, "google-services.json").exists())
        assertTrue(!File(module.parentFile ?: module, "google-services.json").exists())
        assertTrue(!File(module, "build.gradle.kts").readText().contains("google-services"))
    }

    @Test fun firebaseIsOnlyMessaging() {
        val module = (if (File("src/main").isDirectory) File(".") else File("app")).canonicalFile
        val build = File(module, "build.gradle.kts").readText() + File(module.parentFile, "gradle/libs.versions.toml").readText()
        assertTrue(build.contains("firebase-messaging"))
        for (banned in listOf("firebase-analytics", "firebase-bom", "play-services-measurement", "google-services")) assertTrue(banned, !build.contains(banned))
        val manifest = File(main, "AndroidManifest.xml").readText()
        assertTrue(manifest.contains("firebase_analytics_collection_deactivated"))
        assertTrue(manifest.contains("firebase_messaging_auto_init_enabled"))
    }

    @Test fun noFirebaseValueIsCommitted() {
        // The four client values come from the build's environment; none appears in a source or resource file.
        val values = Regex("""AIza[0-9A-Za-z_-]{20,}|\d:\d{6,}:android:[0-9a-f]{10,}""")
        val files = main.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "xml", "kts", "json") }
        assertEquals(emptyList<String>(), files.filter { values.containsMatchIn(it.readText()) }.map { it.name }.toList())
    }

    @Test fun everyManifestComponentDeclaresExported() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        for (tag in listOf("activity", "service", "receiver", "provider")) {
            Regex("""<$tag\b[^>]*>""").findAll(manifest).forEach { m ->
                assertTrue("<$tag> without android:exported: ${m.value}", m.value.contains("android:exported"))
            }
        }
    }
}
