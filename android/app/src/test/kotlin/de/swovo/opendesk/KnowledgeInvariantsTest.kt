package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Rules about the knowledge base, wiki and reports sources, checked on the text (the invariants no single behaviour test can hold). */
class KnowledgeInvariantsTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val root = File(main, "kotlin/de/swovo/opendesk")
    private val sources: List<File> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    private fun text(file: File) = file.readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }.joinToString("\n")
    private fun rel(file: File) = file.relativeTo(root).path
    private val screens = listOf("ui/kb", "ui/wiki", "ui/reports", "ui/richhtml")
    private val stores = Regex("""core/stores/(Kb|Wiki|Knowledge|Reports|Changelog)""")
    private fun offenders(inDirs: List<String>, match: (String) -> Boolean) = sources.filter { f -> inDirs.any { rel(f).startsWith(it) } || stores.containsMatchIn(rel(f)) && "core/stores" in inDirs }.filter { match(text(it)) }.map(::rel)

    @Test fun theKnowledgeScreensCarryNoSavedState() {
        assertEquals(emptyList<String>(), offenders(screens) { Regex("""rememberSaveable|Bundle|SavedStateHandle|Parcelable""").containsMatchIn(it) })
    }

    @Test fun noWebViewOrScriptInTheKnowledgeSurfaces() {
        // The one document view is the email host; the knowledge sources only use it.
        assertEquals(emptyList<String>(), offenders(screens + "core/stores") { Regex("""\bWebView\b|addJavascriptInterface|evaluateJavascript|loadUrl\(|javaScriptEnabled\s*=\s*true|WebChromeClient""").containsMatchIn(it) })
        val glue = text(File(root, "app/KnowledgeSection.kt"))
        assertTrue(!Regex("""\bWebView\b|addJavascriptInterface|evaluateJavascript|loadUrl\(""").containsMatchIn(glue))
    }

    @Test fun contentFromKnowledgeNeverBuildsAnIntentOrPath() {
        // A title, a slug or a body is only shown. Links and addresses go through LinkPolicy, InAppLinks and validated ids.
        assertEquals(emptyList<String>(), offenders(screens) { Regex("""Intent\(|Uri\.parse|toUri\(|startActivity""").containsMatchIn(it) })
    }

    @Test fun reportsComputeNothingFromTickets() {
        val store = text(File(root, "core/stores/ReportsStore.kt"))
        assertTrue("no ticket list is read", "v1/tickets" !in store)
        assertEquals(emptyList<String>(), offenders(listOf("ui/reports")) { Regex("""\bsumOf\(|\.average\(|\.sum\(\)|\.count \{""").containsMatchIn(it) } + (if (Regex("""\bsumOf\(|\.average\(|\.sum\(\)""").containsMatchIn(store)) listOf("core/stores/ReportsStore.kt") else emptyList()))
    }

    @Test fun aSwitchOfWorkspaceForgetsKnowledge() {
        val container = text(File(root, "app/AppContainer.kt"))
        val ready = container.substringAfter("session.onReady = { membership ->").substringBefore("session.onLeave")
        assertTrue("onReady drops what belonged to the workspace left", "knowledge.dropWorkspaceScoped()" in ready)
        assertTrue("and clears the documents the reader asked images for", "docGate.clear()" in ready)
    }

    @Test fun theContainerFlushesKnowledgeThroughTheOneBoundedLeaveFlush() {
        val container = text(File(root, "app/AppContainer.kt"))
        val leave = container.substringAfter("session.onLeave = {").substringBefore("scope.launch { lookups.state.collect")
        assertTrue("LeaveFlush.run(2_000" in leave && "knowledge.flushJobs()" in leave.substringAfter("LeaveFlush.run(2_000").substringBefore("assistant.clear()"))
        assertTrue("knowledge.reset()" in leave); assertTrue("knowledgeRequest.value = null" in leave)
        assertTrue("realtime events reach the hub", "knowledge.handle(update)" in container)
    }

    @Test fun noRunBlockingInKnowledgeStores() {
        assertEquals(emptyList<String>(), offenders(listOf("core/stores")) { "runBlocking" in it })
    }

    @Test fun knowledgeStoresKeepNothingExceptTheSealedDraftStore() {
        assertEquals(emptyList<String>(), offenders(listOf("core/stores")) { Regex("""DataStore|SharedPreferences|\bPrefs\b|java\.io\.File|FileOutputStream|openFileOutput|SQLite|Room""").containsMatchIn(it) })
    }

    @Test fun everyRequestOfAKnowledgeStoreNamesItsWorkspaceExplicitly() {
        // `api.get(` and friends without a workspace argument would take whatever is open now; the stores pass the binding's scope.
        for (name in listOf("KbStore", "ChangelogStore", "ReportsStore", "WikiStore", "WikiDatabaseStore")) {
            val src = text(File(root, "core/stores/$name.kt"))
            val calls = Regex("""(client|api)\.(get|post|send)\b""").findAll(src).count()
            val scoped = Regex("""\.scope\b|workspace\s*=\s*\w+\.scope""").findAll(src).count()
            assertTrue("$name: $calls calls, $scoped scoped", calls > 0 && scoped >= calls)
        }
    }

    @Test fun theOwnOriginPrefixesAreExactlyTheDocumentedOnes() {
        val policy = text(File(root, "ui/ticket/email/EmailRequestPolicy.kt"))
        val prefixes = Regex("""encodedPath\.startsWith\("([^"]+)"\)""").findAll(policy).map { it.groupValues[1] }.toList()
        assertEquals(listOf("/v1/attachments/", "/v1/collab/attachments/"), prefixes)
    }

    @Test fun theKnowledgeSectionsPassNoTextToTheLog() {
        assertTrue(!Regex("""AppLog\.""").containsMatchIn(text(File(root, "app/KnowledgeSection.kt"))))
    }

    @Test fun aKnowledgeLinkIsConsumedOnceAndOnlyForTheOpenWorkspace() {
        val glue = text(File(root, "app/KnowledgeSection.kt"))
        assertEquals("each of the three screens takes its own request once", 3, Regex("""container\.knowledgeRequest\.value = null""").findAll(glue).count())
        assertEquals(3, Regex("""forWorkspace\(workspaceKey\)""").findAll(glue).count())
        val activity = text(File(root, "MainActivity.kt"))
        assertTrue("a pending link becomes a stamped request only once the account is open", "PendingLink.Decision.Open" in activity && "KnowledgeRequest(it, d)" in activity)
        for (file in listOf("app/NotificationsSection.kt", "MainActivity.kt")) assertTrue("$file stamps what it asks for", "KnowledgeRequest(" in text(File(root, file)))
    }

    @Test fun theHubIsRestartedByTheScreensAndTheSessionCallbackWhicheverRunsFirst() {
        val container = text(File(root, "app/AppContainer.kt"))
        assertTrue("ensureKnowledge()" in container.substringAfter("knowledge.dropWorkspaceScoped()").substringBefore("dropWorkspaceScopedMail()"))
        assertTrue("every screen asks for the hub on a workspace change", text(File(root, "app/KnowledgeSection.kt")).contains("LaunchedEffect(workspaceKey) { ready = container.ensureKnowledge() }"))
    }

    @Test fun knowledgeWritesRunInTheContainerScope() {
        // Leaving a screen must not cancel a save, a delete or a draft in flight: the screens start them in the container's scope.
        for (file in listOf("app/KbEditing.kt", "app/KnowledgeSection.kt")) {
            val lines = text(File(root, file)).lines()
            lines.forEachIndexed { i, line ->
                if (Regex("""\.(save|delete|createCollection|updateCollection|deleteCollection|draft|trash|undo|deleteForever|setFavorite|move|create|duplicate)\(""").containsMatchIn(line) && !line.contains("fun ") && !line.trim().startsWith("import")) {
                    val context = lines.subList(maxOf(0, i - 3), i + 1).joinToString(" ")
                    assertTrue("$file:${i + 1} starts a write outside container.scope: ${line.trim().take(120)}", "container.scope.launch" in context)
                }
            }
        }
    }

    @Test fun theWikiScreenHandlesEveryPageKeyItBindsAndKeepsOneSearchState() {
        val glue = text(File(root, "app/KnowledgeSection.kt"))
        for (action in listOf("PageNew", "PageNewSubpage", "PageParent", "PageFavorite", "PageDuplicate", "PageMove", "PageCopyLink", "PageSearch", "PageHistory")) assertTrue("$action is handled", "ShortcutAction.$action ->" in glue)
        assertTrue("one search state, reset by an area change", "var query by remember(workspaceKey, area)" in glue)
        assertTrue("a place of a link is consumed with the request", "WikiPlace.parse(d.place)" in glue)
    }

    @Test fun anUpdateNeverSendsTheStoredBodyBack() {
        val form = text(File(root, "ui/kb/KbFormState.kt"))
        assertTrue("originalHtml is only shown, never an input", !Regex("""bodyHtml\s*=.*originalHtml""").containsMatchIn(form))
    }
}
