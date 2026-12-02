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
        val bad = offenders(listOf("ui/ticket", "ui/inbox", "ui/notifications", "core/stores", "core/files", "app", "ui/kb", "ui/wiki", "ui/reports", "ui/richhtml")) { Regex("""Bundle|SavedStateHandle|Parcelable|onSaveInstanceState""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
        val allowed = mapOf("ui/inbox/InboxHost.kt" to Regex("""rememberSaveable \{ mutableStateOf\((selectedTicket)\) \}"""), "ui/ticket/TicketPane.kt" to Regex("""rememberSaveable \{ mutableStateOf\(false\) \}"""),
            // Knowledge screens remember which list they show (an enum name), never a title, a body, a query or typing.
            "app/KnowledgeSection.kt" to Regex("""rememberSaveable \{ mutableStateOf\((KbMode\.Articles\.name|de\.swovo\.opendesk\.core\.model\.WikiArea\.Wiki\.name)\) \}"""),
            // Settings remember which page is open (its catalog id), never a form, a name or a secret.
            "app/SettingsSection.kt" to Regex("""rememberSaveable \{ mutableStateOf<String\?>\(null\) \}"""))
        val saved = sources.filter { rel(it).startsWith("ui/ticket") || rel(it).startsWith("ui/inbox") || rel(it).startsWith("ui/notifications") || rel(it).startsWith("app") || rel(it).startsWith("ui/kb") || rel(it).startsWith("ui/wiki") || rel(it).startsWith("ui/reports") || rel(it).startsWith("ui/richhtml") }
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
        val bad = offenders(listOf("ui/inbox", "ui/ticket", "ui/notifications", "ui/components", "ui/shortcuts", "ui/mail", "ui/directory", "ui/assistant", "ui/spaces", "ui/settings")) { Regex("""\bCheckbox\(|TriStateCheckbox|NumberPicker|android\.widget\.Spinner|AlertDialog|DatePickerDialog|\bSwitch\(""").containsMatchIn(it) }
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
        val env = text(File(root, "app/AppEnvironment.kt"))
        assertTrue("PublicOnlyDns" in env && "env.publicHttp {" in container && "AttachmentFiles(env.attachmentsDir, publicHttp)" in container)
        assertTrue("http = container.publicHttp" in section && "container.http" !in section)
    }

    @Test fun theContainerWiresTheRepairedBehaviours() {
        val container = text(File(root, "app/AppContainer.kt"))
        // A ticket that went 404 or to the trash leaves the list; a composer is saved under its own account before it is dropped.
        assertTrue("onGone = { gone -> inbox.remove(gone) }" in container)
        // One bounded flush for every composer, thread and compose sheet (LeaveFlush, repair B11); each is still saved under its own account.
        assertTrue("LeaveFlush.run(2_000, composers.values.map { c -> suspend { c.flushForLeave() } }" in container && "known = { acc -> session.state.value.accounts.any { it.id == acc.id } }" in container)
        // A cold wake waits for the launch before it picks the account of a push.
        assertTrue("PushDelivery.resolveAccount(container.session, payload)" in text(File(root, "core/push/FcmService.kt")))
    }

    // MARK: W3 (Ollie, Collab mail, directory, Spaces)

    @Test fun mailWritesRunInTheContainerScopeAndASpaceRowClearsItsPendingScope() {
        // A write in flight is not cancelled by leaving the screen (an action, a comment delete, a send); the screen's own scope serves loads only.
        val mail = text(File(root, "app/MailSection.kt"))
        assertTrue("act = { a, id -> container.scope.launch {" in mail)
        assertTrue("fun run(block: suspend () -> Unit) { container.scope.launch {" in mail)
        assertTrue("onSend = { container.scope.launch { if (store.send().await()) container.closeMailCompose() } }" in mail)
        // The mail list reaches its folders, labels and category tabs.
        assertTrue("onFolder = container.mail::setFolder, onCategory = container.mail::setCategory" in mail)
        // The scope a same-workspace Space row applies is not kept for the next restart.
        assertTrue("container.pendingMailScope?.let(container.mail::setScope); container.pendingMailScope = null" in text(File(root, "app/SpacesSection.kt")))
    }

    @Test fun aSwitchOfWorkspaceForgetsWhatBelongedToTheWorkspaceLeft() {
        // A switch fires onReady and not onLeave: the directory, open mail conversations, the compose sheet and Ollie restart there.
        val container = text(File(root, "app/AppContainer.kt"))
        val ready = container.substringAfter("session.onReady = { membership ->").substringBefore("session.onLeave")
        for (call in listOf("directory.reset()", "dropWorkspaceScopedMail()", "assistant.clear()")) assertTrue("onReady runs $call", call in ready)
    }

    @Test fun theGoKeysReachEverySectionTheyAreBoundTo() {
        val inbox = text(File(root, "app/Sections.kt"))
        for (go in listOf("GoMail" to "Mail", "GoContacts" to "Contacts", "GoKnowledgeBase" to "KnowledgeBase", "GoWiki" to "Wiki", "GoReports" to "Reports", "GoSettings" to "Settings"))
            assertTrue("${go.first} reaches ${go.second}", "ShortcutAction.${go.first} -> onSection(de.swovo.opendesk.ui.shell.Section.${go.second})" in inbox)
    }

    @Test fun mailIsNeverPersisted() {
        // Mail is memory only; the one thing kept is a typed comment or message, in the sealed draft store under its account.
        val dirs = listOf("core/model/Collab.kt", "core/stores/MailStore.kt", "core/stores/MailThreadStore.kt", "core/stores/MailComposeStore.kt", "ui/mail", "app/MailSection.kt", "app/MailKeyboard.kt", "core/stores/EverywhereStore.kt")
        val bad = offenders(dirs) { Regex("""\bPrefs\b|SealedStore|DataStore|SharedPreferences|SavedStateHandle|Bundle|Parcelable|onSaveInstanceState|rememberSaveable|java\.io\.File""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun mailAndAiNeverImportWebView() {
        val bad = offenders(listOf("ui/mail", "ui/assistant", "ui/directory", "ui/spaces", "core/stores", "core/support/SafeMarkdown.kt", "app/MailSection.kt", "app/AssistantHost.kt", "app/DirectorySection.kt", "app/SpacesSection.kt")) {
            Regex("""android\.webkit|\bWebView\(|WebViewClient|addJavascriptInterface|evaluateJavascript|\bloadUrl\(|\bloadData""").containsMatchIn(it)
        }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun onlyTheApprovalCardCallsDecide() {
        // The decision route has one door, and the two buttons of the approval card are the only callers of it.
        val callers = sources.flatMap { f -> text(f).lines().filter { Regex("""\.decide\(\w+, (true|false)\)""").containsMatchIn(it) }.map { rel(f) to it } }
        assertTrue("found the callers", callers.isNotEmpty())
        for ((file, line) in callers) assertTrue("$file: $line", file == "app/AssistantHost.kt" && (line.contains("onApprove") || line.contains("onDecline")))
        val route = sources.filter { text(it).contains("v1/assistant/actions/") }.map { rel(it) }
        assertEquals(listOf("core/stores/AssistantStore.kt"), route)
    }

    @Test fun aiTextNeverReachesHtmlSinks() {
        val bad = offenders(listOf("ui/assistant", "ui/ticket/OllieCard.kt", "core/stores/AssistantStore.kt", "core/stores/TicketAi.kt", "core/support/SafeMarkdown.kt")) { Regex("""fromHtml|\bloadData|\bWebView\(|AnnotatedString\.fromHtml|HtmlCompat""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noAiOrMailOrDirectoryTextInSavedState() {
        val bad = offenders(listOf("ui/assistant", "ui/mail", "ui/directory", "ui/spaces", "app/AssistantHost.kt", "app/MailSection.kt", "app/DirectorySection.kt", "app/SpacesSection.kt")) { Regex("""rememberSaveable|Bundle|SavedStateHandle|Parcelable|onSaveInstanceState""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
        // The one saved value of the new list screens is the open id.
        val host = text(File(root, "ui/components/ListDetailHost.kt")).lines().filter { it.contains("rememberSaveable") && !it.trim().startsWith("import") }.map { it.trim() }
        assertEquals(listOf("var openId by rememberSaveable { mutableStateOf(selected) }"), host)
    }

    @Test fun directoryEditsNeverPersist() {
        val bad = offenders(listOf("core/stores/DirectoryEdits.kt", "core/stores/DirectoryDetails.kt", "core/stores/DirectoryList.kt", "ui/directory")) { Regex("""\bPrefs\b|SealedStore|DataStore|SharedPreferences|DraftStore""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noEmDashesInStringsOrCode() {
        val strings = File(main, "res/values/strings.xml").readText()
        assertTrue("no em dash in strings.xml", !strings.contains('\u2014'))
        val bad = sources.filter { f -> text(f).lines().any { it.contains('\u2014') } }.map(::rel)
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noPlanNamesInSources() {
        val bad = offenders { Regex("""(?i)\b(pro|team|business|enterprise|starter|free|collab)\s+plan\b""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
        assertTrue(!File(main, "res/values/strings.xml").readText().contains(Regex("""(?i)\b(pro|team|business|enterprise|starter|free|collab)\s+plan\b""")))
    }

    @Test fun theStreamIsNeverSentAgainByTheTransport() {
        assertTrue(text(File(root, "core/net/ApiClient.kt")).contains("retryOnConnectionFailure(false)"))
    }

    @Test fun contentFromAMessageOrTheModelNeverBuildsAnIntentOrPath() {
        // Names and labels are only shown: an intent or a path is built from validated ids and LinkPolicy only.
        val bad = offenders(listOf("ui/assistant", "ui/mail", "ui/directory", "ui/spaces")) { Regex("""Intent\(|Uri\.parse|toUri\(|startActivity""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    /**
     * A test is a plain, bounded piece of code: it names no machine's home directory, writes nothing outside the build directories, and leaves no
     * thread that sleeps for minutes and then dumps or interrupts (the unit tests share one JVM and one Robolectric main thread, so such a thread
     * ends up inside another test). Checked on the text of the test tree, this file excepted.
     */
    @Test fun noTestNamesAHomeDirectoryOrLeavesAWatchdogThread() {
        val tests = (File("src/test").takeIf { it.isDirectory } ?: File("app/src/test")).walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "SourceInvariantsTest.kt" }.toList()
        assertTrue("found the tests", tests.size > 100)
        val bad = mutableListOf<String>()
        for (f in tests) {
            val code = f.readLines().filterNot { it.trim().startsWith("//") || it.trim().startsWith("*") || it.trim().startsWith("/*") }.joinToString("\n")
            if ("\"/home/" in code || "/home/" + "kinan" in code) bad += f.name + ": a home directory path"
            if (Regex("""getenv\("HOME"\)|user\.home""").containsMatchIn(code)) bad += f.name + ": reads the home directory"
            if ("getAllStackTraces" in code) bad += f.name + ": dumps every thread's stack"
            if (Regex("""\.interrupt\(\)""").containsMatchIn(code)) bad += f.name + ": interrupts a thread"
            if (Regex("""Thread\.sleep\((\d[\d_]*)\)""").findAll(code).any { it.groupValues[1].replace("_", "").toLong() >= 10_000 }) bad += f.name + ": sleeps 10 seconds or more"
            if (Regex("""File\("/[^"]*"\)[^\n]*\.(writeText|writeBytes|appendText|mkdirs|delete|deleteRecursively)""").containsMatchIn(code)) bad += f.name + ": writes to an absolute path"
        }
        assertEquals(emptyList<String>(), bad)
    }

    /** The Firebase values a test stands in are settable from the module's tests and nowhere in the shipped code: `internal`, and no main file sets it. */
    @Test fun theFcmTestHookIsInternalAndNothingInMainSetsIt() {
        val file = File(root, "core/push/FirebaseBootstrap.kt").readText()
        assertTrue("override is internal", Regex("""internal\s+(@Volatile\s+)?var override: FcmConfig\?""").containsMatchIn(file) || Regex("""@Volatile\s+internal\s+var override: FcmConfig\?""").containsMatchIn(file))
        val setters = offenders(except = listOf("core/push/FirebaseBootstrap.kt")) { Regex("""FcmConfig\.override|\.override\s*=""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), setters)
    }
}
