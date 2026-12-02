package de.swovo.opendesk.ui.kb

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbCollection
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.stores.Desk
import de.swovo.opendesk.ui.richhtml.RichEnv
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.RemoteImageGate
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h3000dp")
class KbFormUiTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val env = RichEnv("https://api.example.com".toHttpUrl(), null, apiHttpClient(), RemoteImageGate(), {}, {})
    private val collections = listOf(KbCollection("c1", "Billing"))
    private fun actions(draft: Boolean = false) = FormActions({ calls += "save" }, { calls += "cancel" }, if (draft) ({ calls += "draft" }) else null, { calls += "discard" })
    private val article = KbArticle("a1", "c1", "Refund policy", "refund-policy", "Short", "<h2>Intro</h2><p>Text</p>", KbStatus.Published)

    private fun showArticle(initial: KbArticleForm, restored: Boolean = false, saving: Boolean = false, error: String? = null, draft: Boolean = false) {
        var form = initial
        rule.setContent { OpendeskTheme { var f by remember { mutableStateOf(initial) }; form = f; KbArticleFormContent(f, { f = it; calls += "title:${it.title}|slug:${it.slug}|md:${it.markdown}" }, collections, saving, error, restored, env, "kb:a1", actions(draft)) } }
    }

    @Test fun theSlugFollowsTheTitleAndStopsOnceTheAddressIsEdited() {
        showArticle(KbArticleForm())
        rule.onNodeWithTag("form-title").performTextInput("Getting started"); assertTrue(calls.last().contains("slug:getting-started"))
        rule.onNodeWithTag("form-slug").performTextReplacement("mine"); rule.onNodeWithTag("form-title").performTextInput("!"); assertTrue(calls.last().contains("slug:mine"))
    }

    @Test fun saveIsOfferedOnlyForAFormWithNoProblemsAndNotWhileSaving() {
        showArticle(KbArticleForm()); rule.onNodeWithTag("form-save").assertIsNotEnabled(); rule.onNodeWithText("Give it a title.").assertIsDisplayed()
    }

    @Test fun aValidFormSavesAndCancelsThroughTheOwner() {
        showArticle(KbArticleForm.of(article)); rule.onNodeWithTag("form-save").assertIsEnabled().performClick(); rule.onNodeWithTag("form-cancel").performClick(); assertEquals(listOf("save", "cancel"), calls)
    }

    @Test fun whileSavingTheButtonIsOffAndAFailureIsShownAsFixedText() {
        showArticle(KbArticleForm.of(article), saving = true, error = "Couldn't reach the server."); rule.onNodeWithTag("form-save").assertIsNotEnabled(); rule.onNodeWithTag("form-save-error").assertIsDisplayed()
    }

    @Test fun collectionAndStatusAreChips() {
        showArticle(KbArticleForm.of(article)); rule.onNodeWithTag("form-collection-none").performClick(); rule.onNodeWithTag("form-status-draft").performClick(); assertEquals(2, calls.size)
    }

    @Test fun aBodyTheEditorCannotCarryIsShownReadOnlyWithTheNoteAndNoEditor() {
        showArticle(KbArticleForm.of(article.copy(bodyHtml = "<table><tr><td>x</td></tr></table>")))
        rule.onNodeWithTag("body-uneditable").assertIsDisplayed(); rule.onAllNodesWithTag("body-field").assertCountEquals(0)
    }

    @Test fun aRestoredDraftIsSaidAndCanBeDiscarded() {
        showArticle(KbArticleForm.of(article), restored = true); rule.onNodeWithTag("form-restored").assertIsDisplayed(); rule.onNodeWithTag("form-discard-draft").performClick(); assertEquals(listOf("discard"), calls)
    }

    @Test fun theDraftWithOllieButtonIsOfferedOnlyWhenTheOwnerHasAI() {
        showArticle(KbArticleForm.of(article)); rule.onAllNodesWithTag("form-draft").assertCountEquals(0)
    }

    @Test fun theDraftWithOllieButtonReachesTheOwner() { showArticle(KbArticleForm.of(article), draft = true); rule.onNodeWithTag("form-draft").performClick(); assertEquals(listOf("draft"), calls) }

    @Test fun theBodyEditorFormatsTheSelectionAndPreviewsTheStoredForm() {
        showArticle(KbArticleForm(title = "T", markdown = "hello"))
        rule.onNodeWithTag("fmt-heading").performClick(); assertTrue(calls.last().endsWith("md:# hello"))
        rule.onNodeWithTag("body-preview").performClick(); rule.onNodeWithTag("rich-kb:a1-preview").assertIsDisplayed()
    }

    @Test fun aTextTheEditorGetsFromOutsideReplacesWhatIsShown() {
        var md by mutableStateOf("first")
        rule.setContent { OpendeskTheme { KbBodyEditor(md, {}, env, "kb:x") } }
        rule.onNodeWithTag("body-field").assertIsDisplayed()
        md = "restored draft"; rule.waitForIdle(); rule.onNodeWithText("restored draft").assertIsDisplayed()
    }

    @Test fun anEmptyPreviewSaysSo() {
        rule.setContent { OpendeskTheme { KbBodyEditor("", {}, env, "kb:x") } }; rule.onNodeWithTag("body-preview").performClick(); rule.onNodeWithTag("body-preview-empty").assertIsDisplayed()
    }

    @Test fun theChangelogFormTakesCategoriesWithTheWebsRulesAndShowsTheProblemAsText() {
        var form = ChangelogForm(title = "T")
        rule.setContent { OpendeskTheme { var f by remember { mutableStateOf(form) }; ChangelogFormContent(f, { f = it; form = it }, false, null, false, env, "log:e1", actions()) } }
        rule.onNodeWithTag("form-category-input").performTextInput("Fixes"); rule.onNodeWithTag("form-category-add").performClick(); assertEquals(listOf("Fixes"), form.categories)
        rule.onNodeWithTag("form-category-input").performTextInput("fixes"); rule.onNodeWithTag("form-category-add").performClick(); rule.onNodeWithTag("form-category-problem").assertIsDisplayed(); assertEquals(1, form.categories.size)
        rule.onNodeWithTag("form-category-Fixes").performClick(); assertTrue(form.categories.isEmpty())
    }

    @Test fun anInvalidDateKeepsSaveOffAndSaysWhy() {
        rule.setContent { OpendeskTheme { ChangelogFormContent(ChangelogForm(title = "T", date = "31/03/2026", dateEdited = true), {}, false, null, false, env, "log:e1", actions()) } }
        rule.onNodeWithTag("form-save").assertIsNotEnabled(); rule.onNodeWithText("Dates look like 2026-03-31 and times like 14:30.").assertIsDisplayed()
    }

    @Test fun theCollectionFormSavesANameAndOffersDeleteOnlyForAnExistingOne() {
        val saved = mutableListOf<Pair<String, String>>()
        rule.setContent { OpendeskTheme { CollectionFormContent(KbCollection("c1", "Billing", description = "d"), false, { n, d -> saved += n to d }, { calls += "delete" }, { calls += "cancel" }) } }
        rule.onNodeWithTag("collection-name").performTextReplacement("Payments"); rule.onNodeWithTag("collection-save").performClick(); rule.onNodeWithTag("collection-delete").performClick()
        assertEquals(listOf("Payments" to "d"), saved); assertEquals(listOf("delete"), calls)
    }

    @Test fun aNewCollectionNeedsANameAndHasNoDelete() {
        rule.setContent { OpendeskTheme { CollectionFormContent(null, false, { _, _ -> }, null, {}) } }
        rule.onNodeWithTag("collection-save").assertIsNotEnabled(); rule.onAllNodesWithTag("collection-delete").assertCountEquals(0)
    }

    @Test fun aRecordThatTurnedGoneWhileEditingShowsOnlyThatAndOffersTheTypedTextOnce() {
        rule.setContent { OpendeskTheme { RecordGone("my unsent words") { calls += "copy:$it" } } }
        rule.onNodeWithTag("kb-gone").assertIsDisplayed(); rule.onNodeWithTag("kb-copy-typed").performClick(); assertEquals(listOf("copy:my unsent words"), calls)
    }

    @Test fun aGoneRecordWithNothingTypedOffersNoCopy() { rule.setContent { OpendeskTheme { RecordGone(null) { calls += it } } }; rule.onNodeWithTag("kb-gone").assertIsDisplayed(); rule.onAllNodesWithTag("kb-copy-typed").assertCountEquals(0) }

    @Test fun theDraftSheetNeedsATopicOrATicketAndShowsOnlyFixedNotices() {
        val ticket = Desk.parse(Desk.ticketJson("t1", subject = "Refund request"))
        var topic by mutableStateOf(""); var picked by mutableStateOf(setOf<String>())
        rule.setContent { OpendeskTheme { KbDraftContent(topic, { topic = it }, listOf(ticket), picked, {}, { picked = picked + it }, false, "The AI usage limit has been reached.", { calls += "make" }, { calls += "cancel" }) } }
        rule.onNodeWithTag("draft-make").assertIsNotEnabled(); rule.onNodeWithTag("draft-notice").assertIsDisplayed()
        rule.onNodeWithTag("draft-ticket-t1").performClick(); rule.waitForIdle(); rule.onNodeWithTag("draft-make").assertIsEnabled().performClick(); assertEquals(listOf("make"), calls)
    }
}
