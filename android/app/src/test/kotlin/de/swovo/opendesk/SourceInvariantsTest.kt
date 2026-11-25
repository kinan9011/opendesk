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

    @Test fun noWebViewOutsideTurnstileAndTheEmailView() {
        val allowed = listOf("ui/turnstile/Turnstile.kt", "ui/ticket/email/")
        val bad = offenders(except = emptyList()) { Regex("""WebView|addJavascriptInterface|loadUrl""").containsMatchIn(it.replace("EmailWebView", "")) }
            .filter { f -> allowed.none { f.startsWith(it) } }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun theEmailWebViewIsTheOnlyOneBesidesTurnstile() {
        // The message view never runs script, never loads a URL itself and never exposes an object to a page.
        val email = sources.filter { rel(it).startsWith("ui/ticket/email/") }
        assertTrue(email.isNotEmpty())
        val bad = email.filter { Regex("""addJavascriptInterface|evaluateJavascript|loadUrl\(|javaScriptEnabled\s*=\s*true|WebChromeClient|allowFileAccess\s*=\s*true|allowContentAccess\s*=\s*true""").containsMatchIn(text(it)) }.map(::rel)
        assertEquals(emptyList<String>(), bad)
        // Every other WebView in the app is Turnstile's.
        val others = sources.filter { !rel(it).startsWith("ui/ticket/email/") && rel(it) != "ui/turnstile/Turnstile.kt" }.filter { Regex("""WebView""").containsMatchIn(text(it).replace("EmailWebView", "")) }.map(::rel)
        assertEquals(emptyList<String>(), others)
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

    @Test fun noActionViewForFiles() {
        // A file is shared or saved, never opened by an app picked from what it claims to be.
        val bad = offenders(inDirs = listOf("core/files", "ui/ticket", "ui/inbox", "app")) { Regex("""ACTION_VIEW""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noTemplateFillingInTheClient() {
        // contracts/templates.md: `{{ }}` is filled by the server alone; the client only ever detects it to offer a preview.
        val bad = offenders { Regex("""replace(All)?\([^)]*\{\{|Regex\([^)]*\\\{\\\{""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noTicketTextInSavedState() {
        // A customer's words never ride a Bundle or a saved state; the two places that remember a screen keep an id or a switch only.
        val bad = offenders(listOf("ui/ticket", "ui/inbox", "ui/notifications", "core/stores", "core/files", "app")) { Regex("""Bundle|SavedStateHandle|Parcelable|onSaveInstanceState""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
        val allowed = mapOf("ui/inbox/InboxHost.kt" to Regex("""rememberSaveable \{ mutableStateOf\((selectedTicket)\) \}"""), "ui/ticket/TicketPane.kt" to Regex("""rememberSaveable \{ mutableStateOf\(false\) \}"""))
        val saved = sources.filter { rel(it).startsWith("ui/ticket") || rel(it).startsWith("ui/inbox") || rel(it).startsWith("ui/notifications") || rel(it).startsWith("app") }
        for (file in saved) {
            val calls = text(file).lines().filter { it.contains("rememberSaveable") && !it.trim().startsWith("import") }.map { it.trim() }
            val ok = allowed[rel(file)]
            for (call in calls) assertTrue("${rel(file)}: $call", ok != null && ok.containsMatchIn(call))
        }
    }

    @Test fun appLogTakesConstantsOnly() {
        val bad = offenders(except = listOf("core/support/AppLog.kt")) { Regex("""AppLog\.warn\((?!AppLog\.Event\.)""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noNativeCheckboxOrSpinnerOrAlert() {
        val bad = offenders(listOf("ui/inbox", "ui/ticket", "ui/notifications", "ui/components", "ui/shortcuts")) { Regex("""\bCheckbox\(|TriStateCheckbox|NumberPicker|android\.widget\.Spinner|AlertDialog|DatePickerDialog|\bSwitch\(""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun notificationsAreBuiltFromTheAppsOwnStringsOnly() {
        val code = text(File(root, "core/push/PushNotifications.kt")) + text(File(root, "core/push/PushActions.kt")) + text(File(root, "core/push/PushActionReceiver.kt"))
        for (word in listOf("bodyText", "bodyHtml", "subject", "lastMessagePreview", "RemoteInput.getResultsFromIntent(intent)?.getString")) assertTrue(word, word !in code)
    }

    @Test fun theProviderAndTheReceiverAreNotExported() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        val provider = Regex("""<provider\b[^>]*>""").findAll(manifest).map { it.value }.toList()
        assertEquals(1, provider.size); assertTrue(provider.single(), "android:exported=\"false\"" in provider.single() && "android:grantUriPermissions=\"true\"" in provider.single())
        val paths = File(main, "res/xml/file_paths.xml").readText()
        assertEquals("only the saved attachments are shared", 1, Regex("""<cache-path""").findAll(paths).count()); assertTrue("attachments/" in paths)
    }

    @Test fun contentFetchesGoThroughThePublicOnlyResolver() {
        val container = text(File(root, "app/AppContainer.kt")); val section = text(File(root, "app/TicketSection.kt"))
        assertTrue("PublicOnlyDns" in container && "AttachmentFiles(java.io.File(context.cacheDir, \"attachments\"), publicHttp)" in container)
        assertTrue("http = container.publicHttp" in section && "container.http" !in section)
    }

    @Test fun theContainerWiresTheRepairedBehaviours() {
        val container = text(File(root, "app/AppContainer.kt"))
        // A ticket that went 404 or to the trash leaves the list; a composer is saved under its own account before it is dropped.
        assertTrue("onGone = { gone -> inbox.remove(gone) }" in container)
        assertTrue("composers.values.forEach { it.flushForLeave() }" in container && "known = { acc -> session.state.value.accounts.any { it.id == acc.id } }" in container)
        // A cold wake waits for the launch before it picks the account of a push.
        assertTrue("PushDelivery.resolveAccount(container.session, payload)" in text(File(root, "core/push/FcmService.kt")))
    }
}
