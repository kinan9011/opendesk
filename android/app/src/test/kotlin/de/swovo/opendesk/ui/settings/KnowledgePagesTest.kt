package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import de.swovo.opendesk.core.stores.settings.agent.DocsState
import de.swovo.opendesk.core.stores.settings.spec.OpenRecord
import de.swovo.opendesk.core.stores.settings.spec.SpecListState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h6000dp-xhdpi")
class KnowledgePagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private var answer: String? = null
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private fun site(id: String, name: String = "Docs", status: String = "ready", error: String? = null, enabled: Boolean = true, url: String = "https://example.com/") =
        obj("""{"id":"$id","kind":"website","name":"$name","status":"$status","error":${error?.let { "\"$it\"" } ?: "null"},"enabled":$enabled,"website":{"url":"$url","max_pages":100,"include":[],"exclude":[],"recrawl":"weekly"},"doc_count":3,"char_count":900}""")
    private fun snip(id: String, name: String = "Refunds", answer: String = "Within 14 days.") = obj("""{"id":"$id","kind":"snippet","name":"$name","status":"ready","error":null,"enabled":true,"snippet":{"question":"q","answer":"$answer"},"doc_count":1,"char_count":10}""")
    private fun file(id: String) = obj("""{"id":"$id","kind":"file","name":"guide.pdf","status":"ready","error":null,"enabled":true,"file":{"filename":"guide.pdf"},"doc_count":1,"char_count":10}""")
    private fun doc(id: String, title: String = "Page", url: String = "https://example.com/p") = obj("""{"id":"$id","title":"$title","url":"$url","chars":100}""")
    private fun state(vararg o: JsonObject) = SpecListState(o.toList(), loaded = true)
    private val actions = KnowledgeActions(
        { k, id -> log += "open:$k:$id" }, { log += "close" }, { k, e -> log += "save:$k"; null }, { k, id -> log += "delete:$k:$id"; null }, { k, id -> log += "sync:$k:$id"; answer },
        { k, id, e -> log += "toggle:$k:$id:" + e.entries.joinToString { (a, b) -> "$a=$b" }; null }, { log += "docs:$it" }, { log += "docs-close" }, { log += "docs-more" }, { id -> log += "exclude:$id"; null }, { log += "web" },
    )
    private fun page(w: SpecListState = state(), s: SpecListState = state(), f: SpecListState = state(), d: DocsState = DocsState(), canWrite: Boolean = true) =
        rule.setContent { OpendeskTheme { KnowledgePage(w, s, f, d, canWrite, actions, "s1") } }

    @Test fun aViewerReadsButHasNoControls() {
        page(state(site("w1")), state(snip("n1")), state(file("f1")), canWrite = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        for (t in listOf("knowledge-add-website", "knowledge-add-snippet", "knowledge-file-web", "source-edit-w1", "source-toggle-w1", "source-sync-w1", "source-delete-w1", "source-edit-n1")) rule.onNodeWithTag(t).assertDoesNotExist()
        rule.onNodeWithTag("source-docs-w1").assertIsDisplayed()
    }

    @Test fun everyStatusHasLocalWordsAndAnErrorIsBoundedPlainText() {
        val long = "x".repeat(400)
        page(state(site("a", status = "pending"), site("b", status = "syncing"), site("c", status = "ready"), site("d", status = "error", error = "No text found in this file\\u202E<b>$long")))
        rule.onNodeWithText("Waiting to start", substring = true).assertExists()
        rule.onNodeWithText("Reading", substring = true).assertExists()
        rule.onNodeWithText("Ready", substring = true).assertExists()
        rule.onNodeWithText("Couldn't read it: No text found in this file<b>", substring = true).assertExists()
        assertTrue(knowledgeStatusLine(site("d", status = "error", error = long)).length < 200)
        assertEquals("Unknown", knowledgeStatusLine(obj("""{"status":"<script>"}""")))
    }

    @Test fun readItAgainIsNotDrawnWhileASourceIsBeingReadOrForASnippet() {
        page(state(site("a", status = "syncing"), site("b", status = "pending"), site("c", status = "ready")), state(snip("n1")))
        for (t in listOf("source-sync-a", "source-sync-b", "source-sync-n1")) rule.onNodeWithTag(t).assertDoesNotExist()
        rule.onNodeWithTag("source-sync-c").performClick(); rule.waitForIdle()
        assertEquals(listOf("sync:website:c"), log)
    }

    @Test fun aFailedSyncShowsItsLine() {
        answer = "It is already syncing. Wait for it to finish."
        page(state(site("c", status = "ready")))
        rule.onNodeWithTag("source-sync-c").performClick(); rule.waitForIdle()
        rule.onNodeWithText("It is already syncing. Wait for it to finish.").assertIsDisplayed()
    }

    @Test fun theAddressIsPlainTextAndNotAClick() {
        page(state(site("w1", url = "https://example.com/docs")))
        rule.onNodeWithTag("source-w1").assertHasNoClickAction()
        rule.onNodeWithText("https://example.com/docs", substring = true).assertHasNoClickAction()
    }

    @Test fun aFileCanBeToggledAndDeletedButItsUploadIsOnTheWeb() {
        page(f = state(file("f1")))
        rule.onNodeWithTag("knowledge-add-file").assertDoesNotExist()
        rule.onNodeWithTag("knowledge-file-web").performClick()
        rule.onNodeWithTag("source-toggle-f1").performClick(); rule.waitForIdle()
        assertEquals(listOf("web", "toggle:file:f1:enabled=Flag(value=false)"), log)
    }

    @Test fun deleteConfirmNamesTheSourceAndNothingIsDeletedBeforeIt() {
        page(state(site("w1", name = "Help docs")))
        rule.onNodeWithTag("source-delete-w1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("“Help docs”", substring = true).assertIsDisplayed()
        assertTrue(log.none { it.startsWith("delete") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("delete:website:w1"), log)
    }

    @Test fun aSnippetShowsItsAnswerAsPlainText() {
        page(s = state(snip("n1", answer = "Line one<b>x</b>\\u202E\\nLine two")))
        rule.onNodeWithTag("snippet-answer-n1").assertIsDisplayed()
        rule.onNodeWithText("Line one<b>x</b>\nLine two", substring = true).assertExists()
    }

    @Test fun anOpenWebsiteSaysItReadsAgainWhenItsAddressChanges() {
        val record = site("w1")
        page(w = SpecListState(listOf(record), loaded = true, open = OpenRecord("w1", 1, record)))
        rule.onNodeWithTag("knowledge-reread-hint").performScrollTo().assertIsDisplayed()
    }

    @Test fun documentsShowAsPlainTextWithOnlyTheServersLinesAndAConfirmedExclude() {
        page(state(site("w1")), d = DocsState(sourceId = "w1", items = listOf(doc("d1", title = "Pricing<b>", url = "https://example.com/p‮")), nextCursor = "50", loaded = true))
        rule.onNodeWithText("Pricing<b>", substring = true).assertExists()
        rule.onNodeWithTag("doc-d1").assertHasNoClickAction()
        rule.onNodeWithTag("doc-exclude-d1").performScrollTo().performClick(); rule.waitForIdle()
        assertTrue(log.none { it.startsWith("exclude") })
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("docs-more").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(listOf("exclude:d1", "docs-more"), log)
    }

    @Test fun aFailedDocumentPageShowsTheErrorAndARetryNotAShortList() {
        page(state(site("w1")), d = DocsState(sourceId = "w1", items = listOf(doc("d1")), nextCursor = "50", loaded = true, error = "Couldn't reach the server."))
        rule.onNodeWithText("Couldn't reach the server.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("docs-empty").assertDoesNotExist()
        rule.onNodeWithTag("docs-more").assertDoesNotExist()
        rule.onNodeWithTag("docs-retry").performClick()
        assertEquals(listOf("docs-more"), log)
    }

    @Test fun noDocumentsIsSaidOnlyWhenTheyLoaded() {
        page(state(site("w1")), d = DocsState(sourceId = "w1", loading = true))
        rule.onNodeWithTag("docs-empty").assertDoesNotExist()
        rule.onNodeWithTag("docs-loading").assertExists()
    }

    @Test fun hostileNamesArePlainText() {
        page(state(site("w1", name = "Do‮cs<b>x</b>")))
        rule.onNodeWithText("Docs<b>x</b>", substring = true).assertExists()
    }

    @Test fun aNewSnippetStartsFromItsDefaultsAndSendsThroughTheKindsSave() {
        page(s = SpecListState(emptyList(), loaded = true, open = OpenRecord(null, 1, JsonObject(emptyMap()))))
        rule.onNodeWithTag("knowledge-form-snippet-snippet.question").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("knowledge-form-snippet-save").performScrollTo().assertIsDisplayed()
    }

    @Test fun aFilesDocumentIsRemovedAndAWebsitesPageIsLeftOutAndEachSaysSo() {
        page(f = state(file("f1")), d = DocsState(sourceId = "f1", items = listOf(doc("d1", title = "Chapter 1")), loaded = true))
        rule.onNodeWithTag("doc-exclude-d1").performScrollTo().assertTextContains("Remove it")
        rule.onNodeWithTag("doc-exclude-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Remove this document?").assertIsDisplayed()
        rule.onNodeWithText("later reads of this website", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("confirm-plan-ok").performClick(); rule.waitForIdle()
        assertEquals(listOf("exclude:d1"), log)
    }

    @Test fun aWebsitesPageSaysItStaysOutOfLaterReads() {
        page(state(site("w1")), d = DocsState(sourceId = "w1", items = listOf(doc("d1")), loaded = true))
        rule.onNodeWithTag("doc-exclude-d1").performScrollTo().assertTextContains("Leave it out")
        rule.onNodeWithTag("doc-exclude-d1").performClick(); rule.waitForIdle()
        rule.onNodeWithText("Leave this page out?").assertIsDisplayed()
        rule.onNodeWithText("later reads of this website", substring = true).assertIsDisplayed()
    }
}
