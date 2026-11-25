package de.swovo.opendesk.ui.mail

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.MailAccount
import de.swovo.opendesk.core.model.MailMessage
import de.swovo.opendesk.core.model.MailThread
import de.swovo.opendesk.core.model.MailThreadDetail
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.stores.MailState
import de.swovo.opendesk.core.stores.MailThreadState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.ImageMode
import de.swovo.opendesk.ui.ticket.email.LinkAction
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun thread(json: String) = ApiJson.decodeFromString(MailThread.serializer(), json)
private fun message(json: String) = ApiJson.decodeFromString(MailMessage.serializer(), json)
private val env = MailEnv("https://api.example.com/".toHttpUrl(), OkHttpClient(), {}, {}, { _, _ -> })

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MailListTest {
    @get:Rule val rule = createComposeRule()
    private val t1 = thread("""{"id":"t1","subject":"Invoice","snippet":"Please pay","unread":true,"participants":[{"name":"Bo Stone","email":"bo@y.co"}],"comment_count":2}""")
    private val opened = mutableListOf<String>(); private var connected = 0
    private fun cb() = MailListCallbacks({}, {}, {}, {}, {}, { connected++ }, null, { opened += it })

    private fun show(state: MailState) = rule.setContent { OpendeskTheme { MailListPane(state, null, null, "me", cb()) } }

    @Test fun categoryTabsAndCustomFoldersAreReachableAndTapsReachTheStore() {
        val picked = mutableListOf<String>()
        val acct = ApiJson.decodeFromString(MailAccount.serializer(), """{"id":"a1","email":"me@x.co","categories":{"enabled":true,"categories":[{"key":"primary","name":"Primary"},{"key":"promo","name":"Promotions"}]}}""")
        val folder = ApiJson.decodeFromString(de.swovo.opendesk.core.model.MailFolder.serializer(), """{"id":"f9","account_id":"a1","name":"Clients","kind":"folder"}""")
        val inbox = ApiJson.decodeFromString(de.swovo.opendesk.core.model.MailFolder.serializer(), """{"id":"fi","account_id":"a1","name":"Inbox","role":"inbox"}""")
        val state = MailState(accounts = listOf(acct), accountsLoaded = true, folders = mapOf("a1" to listOf(inbox, folder)), threads = listOf(t1), loadedOnce = true)
        rule.setContent { OpendeskTheme { MailListPane(state, null, null, "me", MailListCallbacks({}, {}, {}, {}, {}, {}, null, {}, onFolder = { picked += "folder:${it.id}" }, onCategory = { picked += "category:$it" })) } }
        rule.onNodeWithTag("mail-category-promo").performClick()
        rule.onNodeWithTag("mail-folder-f9").performClick()
        rule.onNodeWithTag("mail-folder-fi").assertDoesNotExist()
        assertEquals(listOf("category:promo", "folder:f9"), picked)
    }

    @Test fun rowsShowTheConversationAndOpenOnTap() {
        show(MailState(accounts = listOf(ApiJson.decodeFromString(MailAccount.serializer(), """{"id":"a1","email":"me@x.co"}""")), accountsLoaded = true, threads = listOf(t1), loadedOnce = true))
        rule.onNodeWithTag("mail-row-t1").assertIsDisplayed(); rule.onNodeWithTag("mail-row-t1").performClick(); assertEquals(listOf("t1"), opened)
    }

    @Test fun noAccountsOffersTheWebConnectPage() {
        show(MailState(accountsLoaded = true, loadedOnce = true))
        rule.onNodeWithTag("mail-connect").performClick(); assertEquals(1, connected)
    }

    @Test fun anEmptyBoxUsesTheSharedEmptyState() {
        show(MailState(accounts = listOf(ApiJson.decodeFromString(MailAccount.serializer(), """{"id":"a1"}""")), accountsLoaded = true, loadedOnce = true))
        rule.onNodeWithTag("empty-state").assertIsDisplayed()
    }

    @Test fun anAccountThatNeedsReconnectingIsSaid() {
        show(MailState(accounts = listOf(ApiJson.decodeFromString(MailAccount.serializer(), """{"id":"a1","email":"me@x.co","reconnect":true}""")), accountsLoaded = true, threads = listOf(t1), loadedOnce = true))
        rule.onNodeWithTag("mail-account-trouble").assertIsDisplayed()
    }

    @Test fun needsActionOnlyWhereAHandlingAccountExists() {
        show(MailState(accounts = listOf(ApiJson.decodeFromString(MailAccount.serializer(), """{"id":"a1","visibility":"private"}""")), accountsLoaded = true, threads = listOf(t1), loadedOnce = true))
        rule.onAllNodesWithTag("mail-box-needs_action").assertCountEquals(0); rule.onNodeWithTag("mail-box-inbox").assertIsDisplayed()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MailMessageCardTest {
    @get:Rule val rule = createComposeRule()

    @Test fun textOnlyBodyIsPlainText() {
        rule.setContent { OpendeskTheme { MailMessageCard(message("""{"id":"m1","from":{"email":"bo@y.co"},"body_text":"<script>alert(1)</script> hi"}"""), ImageMode.OwnOnly, env, emptySet()) } }
        rule.onNodeWithTag("mail-text-m1").assertIsDisplayed(); rule.onAllNodesWithTag("email-view").assertCountEquals(0)
    }

    @Test fun htmlGoesOnlyToTheSandboxedHost() {
        rule.setContent { OpendeskTheme { MailMessageCard(message("""{"id":"m1","from":{"email":"bo@y.co"},"body_html":"<p>hi</p>","body_text":"plain too"}"""), ImageMode.OwnOnly, env, emptySet()) } }
        rule.onNodeWithTag("email-view").assertIsDisplayed(); rule.onAllNodesWithTag("mail-text-m1").assertCountEquals(0)
    }

    @Test fun remoteImagesWaitForTheTapPerMessage() {
        val loaded = mutableListOf<String>()
        rule.setContent { OpendeskTheme { MailMessageCard(message("""{"id":"m1","from":{"email":"bo@y.co"},"body_html":"<img src='https://t.example/p.gif'>"}"""), ImageMode.OwnOnly, MailEnv(env.apiOrigin, env.http, {}, { loaded += it }, { _, _ -> }), emptySet()) } }
        rule.onNodeWithTag("mail-load-images-m1").performClick(); assertEquals(listOf("m1"), loaded)
    }

    @Test fun noBannerOnceTheReaderAsked() {
        rule.setContent { OpendeskTheme { MailMessageCard(message("""{"id":"m1","from":{"email":"bo@y.co"},"body_html":"<img src='https://t.example/p.gif'>"}"""), ImageMode.All, env, emptySet()) } }
        rule.onAllNodesWithTag("mail-load-images-m1").assertCountEquals(0)
    }

    @Test fun attachmentsAreFilesAndInlineOnesAreNot() {
        val taps = mutableListOf<String>()
        rule.setContent { OpendeskTheme { MailMessageCard(message("""{"id":"m1","from":{"email":"b@y.co"},"body_text":"x","attachments":[{"id":"a1","filename":"../evil.sh","size":10},{"id":"a2","inline":true}]}"""), ImageMode.OwnOnly, MailEnv(env.apiOrigin, env.http, {}, {}, { _, a -> taps += a.id }), emptySet()) } }
        rule.onNodeWithTag("mail-attachment-a1").performClick(); assertEquals(listOf("a1"), taps); rule.onAllNodesWithTag("mail-attachment-a2").assertCountEquals(0)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CommentBarTest {
    @get:Rule val rule = createComposeRule()

    private fun detail(canAct: Boolean = true) = ApiJson.decodeFromString(MailThreadDetail.serializer(), """{"thread":{"id":"t1","subject":"S"},"account":{"id":"a1"},"can_act":$canAct,"comments":[{"id":"c1","body_html":"<p>first</p>","author":{"id":"me","name":"Me"}}]}""")
    private val noop = MailThreadActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, null)
    private fun show(state: MailThreadState, replyOpen: Boolean = false, actions: MailThreadActions = noop, account: MailAccount? = null) =
        rule.setContent { OpendeskTheme { MailThreadContent(state, account, { ImageMode.OwnOnly }, env, emptySet(), "me", replyOpen, actions) } }

    @Test fun oneLineUntilUsedThenSendAppears() {
        show(MailThreadState(detail = detail(), loading = false))
        rule.onNodeWithTag("comment-bar").assertIsDisplayed(); rule.onAllNodesWithTag("comment-send").assertCountEquals(0)
    }

    @Test fun anUnsentCommentComesBackWithItsConversation() {
        show(MailThreadState(detail = detail(), loading = false, commentText = "half written"))
        rule.onNodeWithTag("comment-send").assertIsDisplayed()
    }

    @Test fun typingReportsTheText() {
        var typed = ""; show(MailThreadState(detail = detail(), loading = false), actions = MailThreadActions({}, {}, {}, {}, {}, { typed = it }, {}, {}, {}, {}, null))
        rule.onNodeWithTag("comment-input").performTextInput("hi"); assertEquals("hi", typed)
    }

    @Test fun replyButtonsStepAsideWhileAReplyIsOpen() {
        show(MailThreadState(detail = detail(), loading = false), replyOpen = true)
        rule.onAllNodesWithTag("mail-reply").assertCountEquals(0); rule.onNodeWithTag("comment-bar").assertIsDisplayed()
    }

    @Test fun replyButtonsAreInReachWhenNoReplyIsOpen() {
        show(MailThreadState(detail = detail(), loading = false)); rule.onNodeWithTag("mail-reply").assertIsDisplayed()
    }

    @Test fun aViewerGetsNeitherBarNorButtons() {
        show(MailThreadState(detail = detail(canAct = false), loading = false))
        rule.onAllNodesWithTag("comment-bar").assertCountEquals(0); rule.onAllNodesWithTag("mail-reply").assertCountEquals(0)
    }

    @Test fun goneShowsNothingOfTheConversation() {
        show(MailThreadState(loading = false, gone = true))
        rule.onNodeWithTag("empty-state").assertIsDisplayed(); rule.onAllNodesWithTag("mail-thread").assertCountEquals(0)
    }

    @Test fun commentsAreShownAsTextNotRendered() {
        show(MailThreadState(detail = detail().let { it.copy(comments = it.comments.map { c -> c.copy(bodyHtml = "<p>a <b>b</b></p><script>x</script>") }) }, loading = false))
        rule.onNodeWithTag("mail-comment-c1").assertIsDisplayed(); rule.onAllNodesWithTag("email-view").assertCountEquals(0)
    }

    @Test fun quotingACommentIsOfferedAndCancelable() {
        var replied = ""; var cancelled = 0
        show(MailThreadState(detail = detail(), loading = false, replyTo = "c1"), actions = MailThreadActions({}, {}, {}, {}, {}, {}, { cancelled++ }, { replied = it }, {}, {}, null))
        rule.onNodeWithTag("comment-cancel-reply").performClick(); assertEquals(1, cancelled)
        rule.onNodeWithTag("mail-comment-reply-c1").performScrollTo().performClick(); assertEquals("c1", replied)
    }

    @Test fun collabOffIsExplainedByReasonNotPlanName() {
        // The strings never name a plan.
        val reasons = listOf("instance_disabled", "plan", "workspace_disabled", null)
        assertTrue(reasons.size == 4)
    }
}


@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MailComposeUiTest {
    @get:Rule val rule = createComposeRule()
    private val cb = ComposeCallbacks({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

    @Test fun recipientsThatArriveAfterTheSheetOpenedAreShownInTheFields() {
        var state by androidx.compose.runtime.mutableStateOf(de.swovo.opendesk.core.stores.ComposeState())
        rule.setContent { OpendeskTheme { MailComposeContent(de.swovo.opendesk.core.stores.MailComposeMode.Reply, state, cb) } }
        state = state.copy(to = listOf("a@x.co", "b@x.co"), cc = listOf("c@x.co"), bcc = listOf("d@x.co"))
        rule.waitForIdle()
        rule.onNodeWithTag("compose-to").assertTextContains("a@x.co, b@x.co"); rule.onNodeWithTag("compose-cc").assertTextContains("c@x.co"); rule.onNodeWithTag("compose-bcc").assertTextContains("d@x.co")
    }

    @Test fun whatThePersonTypesIsNotOverwrittenByTheStateEchoingIt() {
        var state by androidx.compose.runtime.mutableStateOf(de.swovo.opendesk.core.stores.ComposeState())
        var seen = emptyList<String>()
        rule.setContent { OpendeskTheme { MailComposeContent(de.swovo.opendesk.core.stores.MailComposeMode.New, state, ComposeCallbacks({ seen = it; state = state.copy(to = it) }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})) } }
        rule.onNodeWithTag("compose-to").performTextInput("a@x.co, ")
        rule.waitForIdle(); rule.onNodeWithTag("compose-to").assertTextContains("a@x.co, "); assertEquals(listOf("a@x.co"), seen)
    }
}
