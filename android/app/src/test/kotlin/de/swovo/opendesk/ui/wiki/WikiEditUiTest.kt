package de.swovo.opendesk.ui.wiki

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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiComment
import de.swovo.opendesk.core.model.WikiPage
import de.swovo.opendesk.core.model.WikiRevision
import de.swovo.opendesk.core.model.WikiThread
import de.swovo.opendesk.core.model.WikiTrashedPage
import de.swovo.opendesk.core.net.apiHttpClient
import de.swovo.opendesk.core.stores.SaverState
import de.swovo.opendesk.core.stores.SaverStatus
import de.swovo.opendesk.core.stores.UndoToken
import de.swovo.opendesk.core.stores.WikiDeleteRule
import de.swovo.opendesk.core.stores.WikiDraft
import de.swovo.opendesk.core.stores.WikiPageState
import de.swovo.opendesk.core.support.WikiEmoji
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

class WikiPickerTest {
    @Test fun everyEmojiThePickerOffersIsAValidPageIcon() { WIKI_PICKER_EMOJI.forEach { assertTrue("valid: $it", WikiEmoji.valid(it)) }; assertEquals(WIKI_PICKER_EMOJI.size, WIKI_PICKER_EMOJI.toSet().size) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h3000dp")
class WikiEditUiTest {
    @get:Rule val rule = createComposeRule()
    private val calls = mutableListOf<String>()
    private val env = RichEnv("https://api.example.com".toHttpUrl(), null, apiHttpClient(), RemoteImageGate(), {}, {})
    private val now = java.time.Instant.parse("2026-02-01T00:00:00Z").toEpochMilli()
    private val page = WikiPage("p1", title = "Escalations", bodyHtml = "<p>x</p>")
    private fun saver(status: SaverStatus = SaverStatus.Saved, icon: String = "📄", body: String? = "hello") = SaverState(status, WikiDraft("Escalations", icon, body), 3, page)
    private val editorActions = EditorActions({ calls += "title:$it" }, { calls += "icon:$it" }, { calls += "body:$it" }, { calls += "mine" }, { calls += "theirs" }, { calls += "done" })

    @Test fun theEditorShowsTheStatusAndPassesTitleBodyAndDone() {
        rule.setContent { OpendeskTheme { WikiPageEditor(saver(SaverStatus.Dirty), true, env, editorActions) } }
        rule.onNodeWithText("Unsaved changes").assertIsDisplayed(); rule.onNodeWithTag("wiki-title-field").performTextInput("!"); rule.onNodeWithTag("fmt-bold").performClick(); rule.onNodeWithTag("wiki-done").performClick()
        assertEquals("title:!Escalations", calls[0]); assertTrue(calls[1].startsWith("body:")); assertEquals("done", calls.last())
    }

    @Test fun everyStatusHasItsOwnFixedText() {
        val expect = mapOf(SaverStatus.Saved to "Saved", SaverStatus.Saving to "Saving", SaverStatus.Error to "Couldn't save, trying again", SaverStatus.Conflict to "Someone else changed this page", SaverStatus.Forbidden to "You can't edit this page", SaverStatus.Deleted to "This page is gone")
        var current by mutableStateOf(SaverStatus.Saved)
        rule.setContent { OpendeskTheme { SaveStatusText(current) } }
        for ((status, text) in expect) { current = status; rule.waitForIdle(); rule.onNodeWithText(text).assertIsDisplayed() }
    }

    @Test fun aConflictOffersKeepMineAndUseTheirs() {
        rule.setContent { OpendeskTheme { WikiPageEditor(saver(SaverStatus.Conflict), true, env, editorActions) } }
        rule.onNodeWithTag("wiki-conflict").assertIsDisplayed(); rule.onNodeWithTag("wiki-keep-mine").performClick(); rule.onNodeWithTag("wiki-use-theirs").performClick(); assertEquals(listOf("mine", "theirs"), calls)
    }

    @Test fun noConflictChoiceUnlessThereIsAConflict() { rule.setContent { OpendeskTheme { WikiPageEditor(saver(), true, env, editorActions) } }; rule.onAllNodesWithTag("wiki-conflict").assertCountEquals(0) }

    @Test fun aBodyThatIsNotEditableHasNoBodyEditor() { rule.setContent { OpendeskTheme { WikiPageEditor(saver(body = null), false, env, editorActions) } }; rule.onAllNodesWithTag("body-editor").assertCountEquals(0); rule.onNodeWithTag("wiki-title-field").assertIsDisplayed() }

    @Test fun theIconPickerOffersOnlyEmojiAndANoIconChoice() {
        rule.setContent { OpendeskTheme { WikiPageEditor(saver(), true, env, editorActions) } }
        rule.onNodeWithTag("wiki-icon-button").performClick(); rule.onNodeWithTag("wiki-icon-picker").assertIsDisplayed(); rule.onNodeWithTag("wiki-icon-none").performClick(); assertEquals(listOf("icon:"), calls)
    }

    @Test fun anInvalidIconInTheDraftIsNotDrawnOnTheButton() {
        rule.setContent { OpendeskTheme { WikiPageEditor(saver(icon = "<script>"), true, env, editorActions) } }; rule.onAllNodesWithTag("wiki-icon-button").assertCountEquals(1); rule.onAllNodesWithText("<script>").assertCountEquals(0)
    }

    private fun menu(vararg off: String, favorite: Boolean = false): PageMenuActions {
        fun a(name: String): (() -> Unit)? = if (name in off) null else ({ calls += name })
        return PageMenuActions(favorite, a("favorite"), a("subpage"), a("duplicate"), a("template"), a("move"), { calls += "copy" }, { calls += "history" }, a("article"), false, a("verify"), false, a("follow"), a("trash"), { calls += "web" })
    }

    @Test fun theMenuShowsWhatIsAllowedRunsAnItemAndCloses() {
        var open by mutableStateOf(true)
        rule.setContent { OpendeskTheme { WikiPageMenu(open, { open = false }, menu("trash", "move")) } }
        rule.onNodeWithTag("menu-favorite").assertIsDisplayed(); rule.onAllNodesWithTag("menu-trash").assertCountEquals(0); rule.onAllNodesWithTag("menu-move").assertCountEquals(0)
        rule.onNodeWithTag("menu-duplicate").performClick(); assertEquals(listOf("duplicate"), calls); assertTrue(!open)
    }

    @Test fun whenTheServersRuleForbidsDeleteTheMenuSaysWhyInsteadOfOfferingTrash() {
        rule.setContent { OpendeskTheme { WikiPageMenu(true, {}, PageMenuActions(false, {}, null, null, null, null, {}, {}, null, false, null, false, {}, null, {}, trashReason = "Someone else created this page, so only an admin can delete it.")) } }
        rule.onAllNodesWithTag("menu-trash").assertCountEquals(0); rule.onNodeWithTag("menu-trash-reason").assertIsDisplayed()
    }

    @Test fun theMenuOffersMovingToTheOtherAreaOnlyWhenItIsGiven() {
        rule.setContent { OpendeskTheme { WikiPageMenu(true, {}, PageMenuActions(false, {}, null, null, null, null, {}, {}, null, false, null, false, {}, null, {}, onMoveArea = { calls += "area" }, moveAreaLabel = R.string.wiki_menu_to_pages)) } }
        rule.onNodeWithText("Move to Pages").performClick(); assertEquals(listOf("area"), calls)
    }

    @Test fun theMenuClosesOnDismiss() { var open by mutableStateOf(true); rule.setContent { OpendeskTheme { WikiPageMenu(open, { open = false }, menu()) } }; rule.onNodeWithTag("menu-web").performClick(); assertTrue(!open) }

    @Test fun theNewPageSheetCreatesWithItsKindAndSpaceAndAsubpageHasNoSpaceChoice() {
        val made = mutableListOf<List<Any?>>()
        rule.setContent { OpendeskTheme { NewPageContent(null, listOf("t1" to "Support"), WikiArea.Wiki, false, null, { a, b, c, d -> made += listOf(a, b, c, d) }, { calls += "cancel" }) } }
        rule.onNodeWithTag("new-title").performTextInput("Runbook"); rule.onNodeWithTag("new-kind-database").performClick(); rule.onNodeWithTag("new-space-t1").performClick(); rule.onNodeWithTag("new-create").performClick()
        assertEquals(listOf(listOf("Runbook", "database", "team", "t1")), made)
    }

    @Test fun aSubpageLivesWhereItsParentDoes() {
        rule.setContent { OpendeskTheme { NewPageContent("Runbooks", listOf("t1" to "Support"), WikiArea.Wiki, false, "Couldn't reach the server.", { _, _, _, _ -> }, {}) } }
        rule.onAllNodesWithTag("new-space-workspace").assertCountEquals(0); rule.onNodeWithTag("new-error").assertIsDisplayed()
    }

    @Test fun creatingIsOffWhileOneIsOut() { rule.setContent { OpendeskTheme { NewPageContent(null, emptyList(), WikiArea.Wiki, true, null, { _, _, _, _ -> }, {}) } }; rule.onNodeWithTag("new-create").assertIsNotEnabled() }

    @Test fun historyListsVersionsAndRestoreIsOfferedOnlyToEditors() {
        val revs = listOf(WikiRevision("r1", "Older title", author = UserRef("u1", "Ada"), updatedAt = "2026-01-30T00:00:00Z"))
        rule.setContent { OpendeskTheme { HistoryContent(revs, now, { calls += "restore:$it" }, { calls += "close" }) } }
        rule.onNodeWithText("Older title").assertIsDisplayed(); rule.onNodeWithTag("restore-r1").performClick(); assertEquals(listOf("restore:r1"), calls)
    }

    @Test fun aViewerSeesNoRestoreAndAnEmptyHistoryIsSaid() {
        rule.setContent { OpendeskTheme { HistoryContent(listOf(WikiRevision("r1", "T")), now, null, {}) } }; rule.onAllNodesWithTag("restore-r1").assertCountEquals(0)
    }

    @Test fun anEmptyHistoryIsSaid() { rule.setContent { OpendeskTheme { HistoryContent(emptyList(), now, null, {}) } }; rule.onNodeWithTag("wiki-history-empty").assertIsDisplayed() }

    @Test fun theTrashListsPagesAndDeleteForGoodFollowsTheRule() {
        val items = listOf(WikiTrashedPage("p1", title = "Mine", subpages = 2), WikiTrashedPage("p2", title = "Theirs"), WikiTrashedPage("p3", title = "Nope"))
        rule.setContent { OpendeskTheme { TrashContent(items, { when (it.id) { "p1" -> WikiDeleteRule.Yes; "p2" -> WikiDeleteRule.Page; else -> WikiDeleteRule.No } }, { calls += "restore:$it" }, { calls += "delete:$it" }, {}) } }
        rule.onNodeWithText("2 subpages").assertIsDisplayed(); rule.onNodeWithTag("trash-delete-p1").performClick(); rule.onNodeWithTag("trash-restore-p3").performClick()
        rule.onAllNodesWithTag("trash-delete-p2").assertCountEquals(0); rule.onNodeWithTag("trash-cannot-p2").assertIsDisplayed(); rule.onAllNodesWithTag("trash-delete-p3").assertCountEquals(0); rule.onAllNodesWithTag("trash-cannot-p3").assertCountEquals(0)
        assertEquals(listOf("delete:p1", "restore:p3"), calls)
    }

    @Test fun aRestoreThatDidNotHappenSaysWhy() {
        rule.setContent { OpendeskTheme { TrashContent(listOf(WikiTrashedPage("p1", title = "Mine")), { WikiDeleteRule.Yes }, {}, {}, {}, message = "Restore the page above it first.") } }
        rule.onNodeWithTag("trash-message").assertIsDisplayed()
    }

    @Test fun theTemplatesListOffersEachTemplateToUse() {
        rule.setContent { OpendeskTheme { TemplatesContent(listOf(de.swovo.opendesk.core.model.WikiNode("t1", title = "Incident review", template = true)), { calls += "use:$it" }, { calls += "close" }) } }
        rule.onNodeWithText("Incident review").assertIsDisplayed(); rule.onNodeWithTag("template-use-t1").performClick(); assertEquals(listOf("use:t1"), calls)
    }

    @Test fun anEmptyTrashIsTheSharedEmptyState() { rule.setContent { OpendeskTheme { TrashContent(emptyList(), { WikiDeleteRule.No }, {}, {}, {}) } }; rule.onNodeWithText("The trash is empty").assertIsDisplayed() }

    @Test fun undoRestoresTheTokenOfThePageThatWasTrashedAndCanBeDismissed() {
        val token = UndoToken("p1", WikiArea.Wiki, "acc", "w1")
        rule.setContent { OpendeskTheme { UndoBanner(token, null, { calls += "undo:${it.pageId}" }, { calls += "dismiss" }) } }
        rule.onNodeWithText("Moved to the trash").assertIsDisplayed(); rule.onNodeWithTag("wiki-undo-button").performClick(); rule.onNodeWithTag("wiki-undo-dismiss").performClick(); assertEquals(listOf("undo:p1", "dismiss"), calls)
    }

    @Test fun aMessageAloneHasNoUndoAndNothingShowsWhenThereIsNothing() {
        rule.setContent { OpendeskTheme { UndoBanner(null, "Restore the page above it first.", {}, {}) } }; rule.onAllNodesWithTag("wiki-undo-button").assertCountEquals(0); rule.onNodeWithText("Restore the page above it first.").assertIsDisplayed()
    }

    @Test fun nothingShowsWithNeitherATokenNorAMessage() { rule.setContent { OpendeskTheme { UndoBanner(null, null, {}, {}) } }; rule.onAllNodesWithTag("wiki-undo").assertCountEquals(0) }

    @Test fun theCommentBoxKeepsItsTextAndSendIsOffWhileSendingOrEmpty() {
        var text by mutableStateOf("")
        rule.setContent { OpendeskTheme { CommentComposer(text, { text = it }, false, { calls += "send" }) } }
        rule.onNodeWithTag("wiki-comment-send").assertIsNotEnabled(); rule.onNodeWithTag("wiki-comment-field").performTextInput("hello"); rule.onNodeWithTag("wiki-comment-send").assertIsEnabled().performClick(); assertEquals(listOf("send"), calls); assertEquals("hello", text)
    }

    @Test fun whileOneIsOutSendIsOff() { rule.setContent { OpendeskTheme { CommentComposer("hello", {}, true, {}) } }; rule.onNodeWithTag("wiki-comment-send").assertIsNotEnabled() }

    private fun thread(author: String) = WikiThread("t1", "p1", comments = listOf(WikiComment("c1", "t1", UserRef(author, author), "<p>Hi</p>")))

    @Test fun repliesResolveAndDeleteReachTheOwnerAndDeleteIsForTheAuthorOrAnAdmin() {
        val actions = CommentActions({ t, text, done -> calls += "reply:$t:$text"; done(true) }, { t, r -> calls += "resolve:$t:$r" }, { calls += "delete:$it" }, "me", false)
        rule.setContent { OpendeskTheme { WikiCommentsContent(WikiPageState(threads = listOf(thread("me")), loading = false), env, now, {}, actions = actions) } }
        rule.onNodeWithTag("thread-resolve-t1").performClick(); rule.onNodeWithTag("comment-delete-c1").performClick(); rule.onNodeWithTag("thread-reply-t1").performClick()
        rule.onNodeWithTag("thread-t1-field").performTextInput("ok"); rule.onNodeWithTag("thread-t1-send").performClick()
        assertEquals(listOf("resolve:t1:true", "delete:c1", "reply:t1:ok"), calls)
    }

    @Test fun someoneElsesCommentCannotBeDeletedByAnAgent() {
        val actions = CommentActions({ _, _, _ -> }, { _, _ -> }, {}, "me", false)
        rule.setContent { OpendeskTheme { WikiCommentsContent(WikiPageState(threads = listOf(thread("other")), loading = false), env, now, {}, actions = actions) } }; rule.onAllNodesWithTag("comment-delete-c1").assertCountEquals(0)
    }

    @Test fun anAdminCanDeleteAnyCommentAndAViewerHasNoActionsAtAll() {
        rule.setContent { OpendeskTheme { WikiCommentsContent(WikiPageState(threads = listOf(thread("other")), loading = false), env, now, {}, actions = CommentActions({ _, _, _ -> }, { _, _ -> }, {}, "me", true)) } }; rule.onNodeWithTag("comment-delete-c1").assertIsDisplayed()
    }

    @Test fun aViewerSeesTheThreadsButNoControls() {
        rule.setContent { OpendeskTheme { WikiCommentsContent(WikiPageState(threads = listOf(thread("me")), loading = false), env, now, {}, actions = null) } }; rule.onAllNodesWithTag("thread-reply-t1").assertCountEquals(0); rule.onAllNodesWithTag("thread-resolve-t1").assertCountEquals(0)
    }
}
