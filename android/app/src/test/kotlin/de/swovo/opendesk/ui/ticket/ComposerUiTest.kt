package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MemberUser
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.SharedDraft
import de.swovo.opendesk.core.support.MentionToken
import de.swovo.opendesk.core.support.RichSpan
import de.swovo.opendesk.core.support.SpanKind
import de.swovo.opendesk.core.support.VariableToken
import de.swovo.opendesk.core.model.SharedDraftBy
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.stores.AttachmentItem
import de.swovo.opendesk.core.stores.ComposerState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposerUiTest {
    @get:Rule val rule = createComposeRule()
    private val opened = mutableListOf<MessageKind>(); private val texts = mutableListOf<String>(); private val sends = mutableListOf<TicketStatus?>(); private val replyTos = mutableListOf<String>()
    private var sides = 0; private var closed = 0; private var used = 0; private var discarded = 0; private var attached = 0
    private val tos = mutableListOf<List<String>>(); private val ccs = mutableListOf<List<String>>(); private val bccs = mutableListOf<List<String>>()
    private val copies = mutableListOf<Boolean>(); private val replyAlls = mutableListOf<Boolean>(); private var previews = 0

    private val formats = mutableListOf<Triple<SpanKind, Int, Int>>(); private val links = mutableListOf<Triple<Int, Int, String>>(); private val unlinks = mutableListOf<Pair<Int, Int>>()
    private val variablePicks = mutableListOf<Pair<VariableToken, String>>(); private val mentionPicks = mutableListOf<Pair<MentionToken, Member>>(); private var linkAnswer: (String) -> Boolean = { true }

    private fun show(
        state: ComposerState, shared: SharedDraft? = null, statuses: List<TicketStatus> = listOf(TicketStatus.Pending, TicketStatus.OnHold, TicketStatus.Solved),
        recipients: ReplyRecipientsUi? = null, signature: String? = null, answers: AnswersGoToUi? = null,
        variables: Map<String, String> = emptyMap(), members: List<Member> = emptyList(),
    ) = rule.setContent {
        OpendeskTheme {
            Composer(state, shared, statuses, ComposerCallbacks(
                onOpen = { opened += it }, onClose = { closed++ }, onText = { texts += it }, onSend = { sends += it }, onAttach = { attached++ },
                onUseSharedDraft = { used++ }, onDiscardSharedDraft = { discarded++ }, onSide = { sides++ }, onPreview = { previews++ },
                onTo = { tos += it }, onCc = { ccs += it }, onBcc = { bccs += it }, onCopies = { copies += it }, onReplyAll = { replyAlls += it }, onReplyTo = { replyTos += it },
                onFormat = { kind, from, to -> formats += Triple(kind, from, to) }, onLink = { from, to, url -> links += Triple(from, to, url); linkAnswer(url) }, onUnlink = { from, to -> unlinks += from to to },
                onInsertVariable = { token, key -> variablePicks += token to key }, onInsertMention = { token, member -> mentionPicks += token to member },
            ), recipients = recipients, signature = signature, answers = answers, variables = variables, members = members)
        }
    }

    @Test fun oneLineUntilItIsUsedWithTheTwoWaysToStart() {
        show(ComposerState())
        rule.onNodeWithTag("composer-collapsed").assertIsDisplayed()
        rule.onAllNodesWithTag("composer-field").assertCountEquals(0)
        rule.onNodeWithTag("composer-reply").performClick(); rule.onNodeWithTag("composer-note").performClick(); rule.onNodeWithTag("composer-collapsed").performClick()
        assertEquals(listOf(MessageKind.Reply, MessageKind.Note, MessageKind.Reply), opened)
    }

    @Test fun theReplyButtonsStepAsideWhileAReplyIsOpen() {
        show(ComposerState(open = true, text = "hi"))
        rule.onAllNodesWithTag("composer-reply").assertCountEquals(0); rule.onAllNodesWithTag("composer-note").assertCountEquals(0); rule.onAllNodesWithTag("composer-collapsed").assertCountEquals(0)
        rule.onNodeWithTag("composer-field").assertIsDisplayed(); rule.onNodeWithTag("kind-reply").assertIsDisplayed()
    }

    @Test fun sideOpensTheSideConversationAndIsNeverTheSelectedMode() {
        show(ComposerState(open = true))
        rule.onNodeWithTag("kind-side").performClick()
        assertEquals(1, sides)
        assertEquals(emptyList<MessageKind>(), opened)
    }

    @Test fun anImageAttachmentWithAnUnreadableUriStillShowsItsChip() {
        show(ComposerState(open = true, attachments = listOf(AttachmentItem("a", "photo.png", 10, uri = "content://none/1"))))
        rule.onNodeWithTag("attachment-chip-a").assertIsDisplayed()
    }

    @Test fun typingReachesTheStore() {
        show(ComposerState(open = true))
        rule.onNodeWithTag("composer-field").performTextInput("Hello")
        assertEquals("Hello", texts.last())
    }

    @Test fun sendIsOffUntilThereIsSomethingToSend() {
        show(ComposerState(open = true, text = ""))
        rule.onNodeWithTag("composer-send").assertIsNotEnabled()
    }

    @Test fun sendAndSendAndSolve() {
        show(ComposerState(open = true, text = "Done"))
        rule.onNodeWithTag("composer-send").assertIsEnabled().performClick()
        rule.onNodeWithTag("composer-send-status").performClick(); rule.onNodeWithTag("send-status-solved").performClick()
        assertEquals(listOf(null, TicketStatus.Solved), sends)
    }

    // MARK: Send and set status

    @Test fun theSecondHalfOfTheSendCapsuleOpensAMenuOfStatuses() {
        show(ComposerState(open = true, text = "Done"))
        rule.onAllNodesWithTag("send-status-pending").assertCountEquals(0)
        rule.onNodeWithTag("composer-send-status").assertIsDisplayed().assertIsEnabled().performClick()
        rule.onNodeWithTag("send-status-pending").assertIsDisplayed().assertTextEquals("Send and mark pending")
        rule.onNodeWithTag("send-status-on_hold").assertIsDisplayed().assertTextEquals("Send and mark on hold")
        rule.onNodeWithTag("send-status-solved").assertIsDisplayed().assertTextEquals("Send and solve")
        assertEquals("opening the menu sends nothing", emptyList<TicketStatus?>(), sends)
    }

    @Test fun eachStatusOfTheMenuSendsWithThatStatusAndClosesTheMenu() {
        show(ComposerState(open = true, text = "Done"))
        for (status in listOf(TicketStatus.Pending, TicketStatus.OnHold, TicketStatus.Solved)) {
            rule.onNodeWithTag("composer-send-status").performClick()
            val tag = "send-status-" + de.swovo.opendesk.core.model.TicketPatch.wire(status)
            rule.onNodeWithTag(tag).performClick(); rule.waitForIdle()
            rule.onAllNodesWithTag(tag).assertCountEquals(0)
        }
        assertEquals(listOf(TicketStatus.Pending, TicketStatus.OnHold, TicketStatus.Solved), sends)
    }

    @Test fun theMenuOffersOnlyTheStatusesItWasGiven() {
        show(ComposerState(open = true, text = "Done"), statuses = listOf(TicketStatus.OnHold, TicketStatus.Solved))
        rule.onNodeWithTag("composer-send-status").performClick()
        rule.onAllNodesWithTag("send-status-pending").assertCountEquals(0)
        rule.onNodeWithTag("send-status-on_hold").assertIsDisplayed(); rule.onNodeWithTag("send-status-solved").assertIsDisplayed()
    }

    @Test fun theStatusMenuIsOffUntilThereIsSomethingToSend() {
        show(ComposerState(open = true, text = ""))
        rule.onNodeWithTag("composer-send-status").assertIsNotEnabled()
        rule.onNodeWithTag("composer-send").assertIsNotEnabled()
    }

    @Test fun aNoteHasNoStatusMenu() {
        show(ComposerState(open = true, text = "x", kind = MessageKind.Note))
        rule.onAllNodesWithTag("composer-send-status").assertCountEquals(0)
        rule.onNodeWithTag("composer-send").performClick(); assertEquals(listOf<TicketStatus?>(null), sends)
    }

    @Test fun withNoStatusToOfferTheSendCapsuleIsJustSend() {
        show(ComposerState(open = true, text = "x"), statuses = emptyList())
        rule.onAllNodesWithTag("composer-send-status").assertCountEquals(0)
    }

    // MARK: Answers go to

    private val answers = AnswersGoToUi(shown = "me@acme.com", mode = "address", own = "me@acme.com", mailbox = "help@acme.com")

    @Test fun theAnswersRowShowsWhereAnswersGo() {
        show(ComposerState(open = true, text = "x"), answers = answers)
        rule.onNodeWithTag("composer-answers").assertIsDisplayed().assertTextContains("me@acme.com", substring = true)
    }

    @Test fun theAnswersMenuOffersThisAddressAndTheTicketsAddress() {
        show(ComposerState(open = true, text = "x"), answers = answers)
        rule.onNodeWithTag("composer-answers").performClick()
        rule.onNodeWithTag("answers-address").assertIsDisplayed().assertTextContains("me@acme.com", substring = true)
        rule.onNodeWithTag("answers-mailbox").assertIsDisplayed().assertTextContains("help@acme.com", substring = true)
        rule.onNodeWithTag("answers-type").assertIsDisplayed()
        rule.onAllNodesWithTag("answers-custom").assertCountEquals(0)
        rule.onNodeWithTag("answers-mailbox").performClick(); rule.waitForIdle()
        assertEquals(listOf("mailbox"), replyTos)
        rule.onAllNodesWithTag("answers-address").assertCountEquals(0)
    }

    @Test fun aTicketWithoutAnAddressOffersNoTicketAddress() {
        show(ComposerState(open = true, text = "x"), answers = AnswersGoToUi("me@acme.com", "address", "me@acme.com", null))
        rule.onNodeWithTag("composer-answers").performClick()
        rule.onAllNodesWithTag("answers-mailbox").assertCountEquals(0); rule.onNodeWithTag("answers-address").performClick()
        assertEquals(listOf("address"), replyTos)
    }

    @Test fun aTypedAddressIsShownInTheMenuAndKept() {
        show(ComposerState(open = true, text = "x"), answers = AnswersGoToUi("boss@x.com", "boss@x.com", "me@acme.com", "help@acme.com"))
        rule.onNodeWithTag("composer-answers").assertTextContains("boss@x.com", substring = true).performClick()
        rule.onNodeWithTag("answers-custom").assertIsDisplayed().assertTextContains("boss@x.com", substring = true)
    }

    @Test fun anAddressCanBeTypedAndIsUsedWhenItIsOne() {
        show(ComposerState(open = true, text = "x"), answers = answers)
        rule.onNodeWithTag("composer-answers").performClick(); rule.onNodeWithTag("answers-type").performClick()
        rule.onNodeWithTag("answers-input").assertIsDisplayed().performTextInput("Boss@Acme.com")
        rule.onNodeWithTag("answers-use").performClick()
        assertEquals(listOf("Boss@Acme.com"), replyTos)
        rule.onAllNodesWithTag("answers-input").assertCountEquals(0)
    }

    @Test fun somethingThatIsNotAnAddressIsRefusedWithAReasonAndNothingIsSent() {
        show(ComposerState(open = true, text = "x"), answers = answers)
        rule.onNodeWithTag("composer-answers").performClick(); rule.onNodeWithTag("answers-type").performClick()
        rule.onNodeWithTag("answers-input").performTextInput("not-an-address")
        rule.onNodeWithTag("answers-use").performClick()
        rule.onNodeWithTag("answers-error").assertIsDisplayed().assertTextContains("not-an-address", substring = true)
        assertEquals(emptyList<String>(), replyTos); rule.onNodeWithTag("answers-input").assertIsDisplayed()
    }

    @Test fun aNoteHasNoAnswersRow() {
        show(ComposerState(open = true, text = "x", kind = MessageKind.Note), answers = answers)
        rule.onAllNodesWithTag("composer-answers").assertCountEquals(0)
    }

    @Test fun withoutAPersonalAddressThereIsNoAnswersRow() {
        show(ComposerState(open = true, text = "x"))
        rule.onAllNodesWithTag("composer-answers").assertCountEquals(0)
    }

    @Test fun theDraftIsKeptWhenTheBarIsClosed() {
        show(ComposerState(open = true, text = "keep"))
        rule.onNodeWithTag("composer-close").performClick(); assertEquals(1, closed)
    }

    @Test fun aSharedDraftCanBeUsedOrDiscarded() {
        show(ComposerState(), SharedDraft("t1", "<p>d</p>", "d", SharedDraftBy("ai", "Ollie")))
        rule.onNodeWithTag("use-shared-draft").performClick(); rule.onNodeWithTag("discard-shared-draft").performClick()
        assertEquals(1, used); assertEquals(1, discarded)
    }

    @Test fun uploadsAndRefusalsAreShownAsChips() {
        val a = ApiJson.decodeFromString(de.swovo.opendesk.core.model.Attachment.serializer(), """{"id":"a1","filename":"r.pdf"}""")
        show(ComposerState(open = true, text = "x", attachments = listOf(AttachmentItem("l1", "r.pdf", 5, a), AttachmentItem("l2", "setup.exe", 5, error = "This kind of file can't be sent."), AttachmentItem("l3", "big.zip", 5))))
        rule.onNodeWithTag("attachment-chip-l1").assertIsDisplayed(); rule.onNodeWithTag("attachment-chip-l2").assertIsDisplayed()
        rule.onNodeWithTag("composer-send").assertIsNotEnabled() // one is still uploading
        rule.onNodeWithTag("composer-attach").performClick(); assertEquals(1, attached)
    }

    @Test fun anErrorIsShownWithoutTheText() {
        show(ComposerState(open = true, text = "private words", error = "The server is busy."))
        rule.onNodeWithTag("composer-error").assertIsDisplayed()
    }

    @Test fun thePreviewShowsOnlyWhenThereAreVariables() {
        show(ComposerState(open = true, text = "Hi {{customer.name}}"))
        rule.onNodeWithTag("composer-preview").assertIsDisplayed()
    }

    // MARK: Preview

    @Test fun thePreviewShowsForAnyNonEmptyReplyNotOnlyOnesWithVariables() {
        show(ComposerState(open = true, text = "Thanks, we will look into it."))
        rule.onNodeWithTag("composer-preview").assertIsDisplayed().performClick()
        assertEquals(1, previews)
    }

    @Test fun thePreviewIsOffForAnEmptyReply() {
        show(ComposerState(open = true, text = ""))
        rule.onAllNodesWithTag("composer-preview").assertCountEquals(0)
    }

    @Test fun aNoteHasNoPreview() {
        show(ComposerState(open = true, text = "internal", kind = MessageKind.Note))
        rule.onAllNodesWithTag("composer-preview").assertCountEquals(0)
    }

    // MARK: Signature

    @Test fun theSignatureShowsUnderTheFieldOfAReply() {
        show(ComposerState(open = true, text = "Hello"), signature = "Ada Lovelace\nSupport")
        rule.onNodeWithTag("composer-signature").assertIsDisplayed(); rule.onNodeWithText("Ada Lovelace", substring = true).assertIsDisplayed()
    }

    @Test fun aNoteAndAReplyWithoutASignatureShowNone() {
        show(ComposerState(open = true, text = "x", kind = MessageKind.Note), signature = "Ada")
        rule.onAllNodesWithTag("composer-signature").assertCountEquals(0)
    }

    @Test fun aBlankSignatureShowsNothing() {
        show(ComposerState(open = true, text = "x"), signature = "  \n ")
        rule.onAllNodesWithTag("composer-signature").assertCountEquals(0)
    }

    // MARK: To, Cc and Bcc

    private val recipients = ReplyRecipientsUi("bo@x.com", replyAllExtras = listOf("cy@x.com", "di@x.com"))

    @Test fun theToLineShowsTheDefaultRecipient() {
        show(ComposerState(open = true), recipients = recipients)
        rule.onNodeWithTag("composer-to").assertIsDisplayed().assertTextContains("bo@x.com", substring = true)
    }

    @Test fun theToLineShowsWhoWasChosenInstead() {
        show(ComposerState(open = true, to = listOf("o@x.com", "p@x.com")), recipients = recipients)
        rule.onNodeWithTag("composer-to").assertTextContains("o@x.com", substring = true)
    }

    @Test fun noRecipientRowsForANoteOrAChat() {
        show(ComposerState(open = true, kind = MessageKind.Note), recipients = recipients)
        rule.onAllNodesWithTag("composer-to").assertCountEquals(0); rule.onAllNodesWithTag("composer-copies").assertCountEquals(0)
    }

    @Test fun ccAndBccOpenFromTheToggle() {
        show(ComposerState(open = true), recipients = recipients)
        rule.onAllNodesWithTag("recipients-cc").assertCountEquals(0)
        rule.onNodeWithTag("composer-copies").performClick()
        assertEquals(listOf(true), copies)
    }

    @Test fun tappingTheToLineOpensTheFieldsToEditIt() {
        show(ComposerState(open = true), recipients = recipients)
        rule.onNodeWithTag("composer-to").performClick()
        assertEquals(listOf(true), copies)
    }

    @Test fun whenOpenToCcAndBccEachShowTheirAddressesAsChips() {
        show(ComposerState(open = true, showCopies = true, cc = listOf("c@x.com"), bcc = listOf("b@x.com")), recipients = recipients)
        rule.onNodeWithTag("recipients-to").assertIsDisplayed(); rule.onNodeWithTag("recipients-cc").assertIsDisplayed(); rule.onNodeWithTag("recipients-bcc").assertIsDisplayed()
        rule.onNodeWithTag("recipient-chip-to-bo@x.com").assertIsDisplayed(); rule.onNodeWithTag("recipient-chip-cc-c@x.com").assertIsDisplayed(); rule.onNodeWithTag("recipient-chip-bcc-b@x.com").assertIsDisplayed()
    }

    @Test fun aChipIsTakenOffWithATap() {
        show(ComposerState(open = true, showCopies = true, cc = listOf("a@x.com", "b@x.com"), bcc = listOf("z@x.com")), recipients = recipients)
        rule.onNodeWithTag("recipient-chip-cc-a@x.com").performClick(); rule.onNodeWithTag("recipient-chip-bcc-z@x.com").performClick()
        assertEquals(listOf(listOf("b@x.com")), ccs); assertEquals(listOf(emptyList<String>()), bccs)
    }

    @Test fun aTypedAddressBecomesAChipWhenItIsEndedWithAComma() {
        show(ComposerState(open = true, showCopies = true, cc = listOf("a@x.com")), recipients = recipients)
        rule.onNodeWithTag("recipient-input-cc").performTextInput("New@x.com,")
        assertEquals(listOf(listOf("a@x.com", "New@x.com")), ccs)
        rule.onAllNodesWithTag("recipient-error").assertCountEquals(0)
    }

    @Test fun anAddressTypedIntoTheBccIsKeptThereAndNotInTheCc() {
        show(ComposerState(open = true, showCopies = true), recipients = recipients)
        rule.onNodeWithTag("recipient-input-bcc").performTextInput("hidden@x.com ")
        assertEquals(listOf(listOf("hidden@x.com")), bccs); assertEquals(emptyList<List<String>>(), ccs)
    }

    @Test fun somethingThatIsNotAnAddressIsRefusedWithAReason() {
        show(ComposerState(open = true, showCopies = true), recipients = recipients)
        rule.onNodeWithTag("recipient-input-cc").performTextInput("not-an-address,")
        rule.onNodeWithTag("recipient-error").assertIsDisplayed().assertTextContains("not-an-address", substring = true)
        assertEquals(emptyList<List<String>>(), ccs)
    }

    @Test fun anAddedToAddressReachesTheToCallback() {
        show(ComposerState(open = true, showCopies = true), recipients = recipients)
        rule.onNodeWithTag("recipient-input-to").performTextInput("second@x.com,")
        assertEquals(listOf(listOf("bo@x.com", "second@x.com")), tos)
    }

    // MARK: Reply all

    @Test fun replyAllIsOfferedWhenTheLatestEmailNamedOthers() {
        show(ComposerState(open = true), recipients = recipients)
        rule.onNodeWithTag("composer-reply-all").assertIsDisplayed().performClick()
        assertEquals(listOf(true), replyAlls)
    }

    @Test fun replyAllIsNotOfferedWhenThereIsNoOneToAdd() {
        show(ComposerState(open = true), recipients = ReplyRecipientsUi("bo@x.com"))
        rule.onAllNodesWithTag("composer-reply-all").assertCountEquals(0)
    }

    @Test fun replyAllIsOnWhileWhatItAddedIsInTheCcAndTurnsOffWithATap() {
        show(ComposerState(open = true, showCopies = true, cc = listOf("cy@x.com", "di@x.com"), replyAllAdded = listOf("cy@x.com", "di@x.com")), recipients = recipients)
        rule.onNodeWithTag("composer-reply-all").performClick()
        assertEquals(listOf(false), replyAlls)
    }

    // MARK: Formatting

    @Test fun theFormattingRowIsHiddenUntilItsButtonIsUsedAndHidesAgain() {
        show(ComposerState(open = true, text = "Hello"))
        rule.onAllNodesWithTag("composer-format-row").assertCountEquals(0)
        rule.onNodeWithContentDescription("Formatting").performClick()
        rule.onNodeWithTag("composer-format-row").assertIsDisplayed()
        rule.onNodeWithContentDescription("Formatting").performClick()
        rule.onAllNodesWithTag("composer-format-row").assertCountEquals(0)
    }

    @Test fun everyFormattingButtonIsNamedForTalkBack() {
        show(ComposerState(open = true, text = "Hello"))
        rule.onNodeWithTag("composer-format").performClick()
        for (name in listOf("Bold", "Italic", "Underline", "Link", "Bulleted list", "Numbered list")) rule.onNodeWithContentDescription(name).assertIsDisplayed()
    }

    @Test fun theSendCapsuleStaysInReachWhileTheFormattingRowIsOpen() {
        show(ComposerState(open = true, text = "Hello"))
        rule.onNodeWithTag("composer-format").performClick()
        rule.onNodeWithTag("composer-send").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag("composer-send-status").assertIsDisplayed()
    }

    @Test fun eachButtonAppliesItsMarkToTheSelection() {
        show(ComposerState(open = true, text = "Hello brave world"))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(6, 11))
        rule.onNodeWithTag("composer-format").performClick()
        rule.onNodeWithTag("format-bold").performClick(); rule.onNodeWithTag("format-italic").performClick(); rule.onNodeWithTag("format-underline").performClick()
        rule.onNodeWithTag("format-bullet").performClick(); rule.onNodeWithTag("format-numbered").performClick()
        assertEquals(
            listOf(SpanKind.Bold, SpanKind.Italic, SpanKind.Underline, SpanKind.Bullet, SpanKind.Numbered).map { Triple(it, 6, 11) }, formats,
        )
    }

    @Test fun aNoteHasTheSameButtons() {
        show(ComposerState(open = true, text = "Hello", kind = MessageKind.Note))
        rule.onNodeWithTag("composer-format").performClick()
        rule.onNodeWithTag("format-bold").assertIsDisplayed().performClick()
        assertEquals(1, formats.size)
    }

    @Test fun theButtonsShowWhichMarksTheSelectionHas() {
        show(ComposerState(open = true, text = "Hello world", spans = listOf(RichSpan(0, 5, SpanKind.Bold), RichSpan(0, 11, SpanKind.Bullet))))
        rule.onNodeWithTag("composer-format").performClick()
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(0, 5))
        rule.onNodeWithTag("format-bold").assertIsSelected(); rule.onNodeWithTag("format-italic").assertIsNotSelected()
        rule.onNodeWithTag("format-bullet").assertIsSelected(); rule.onNodeWithTag("format-numbered").assertIsNotSelected()
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(6, 11))
        rule.onNodeWithTag("format-bold").assertIsNotSelected()
    }

    @Test fun aMarkWaitingForTheNextTypingShowsAsOn() {
        show(ComposerState(open = true, text = "Hello", pending = mapOf(SpanKind.Italic to true)))
        rule.onNodeWithTag("composer-format").performClick()
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(5))
        rule.onNodeWithTag("format-italic").assertIsSelected()
    }

    @Test fun aLinkIsAskedForAndAppliedToTheSelection() {
        show(ComposerState(open = true, text = "see this"))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(4, 8))
        rule.onNodeWithTag("composer-format").performClick(); rule.onNodeWithTag("format-link").performClick()
        rule.onNodeWithTag("link-input").assertIsDisplayed().performTextInput("example.com")
        rule.onNodeWithTag("link-add").performClick()
        assertEquals(listOf(Triple(4, 8, "example.com")), links)
        rule.onAllNodesWithTag("link-input").assertCountEquals(0)
    }

    @Test fun aRefusedLinkStaysOpenWithTheReasonAndSendsNothingElse() {
        linkAnswer = { false }
        show(ComposerState(open = true, text = "see this"))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(4, 8))
        rule.onNodeWithTag("composer-format").performClick(); rule.onNodeWithTag("format-link").performClick()
        rule.onNodeWithTag("link-input").performTextInput("javascript:alert(1)")
        rule.onNodeWithTag("link-add").performClick()
        rule.onNodeWithTag("link-error").assertIsDisplayed().assertTextContains("https", substring = true)
        rule.onNodeWithTag("link-input").assertIsDisplayed()
    }

    @Test fun theLinkRowClosesWithEscape() {
        show(ComposerState(open = true, text = "see this"))
        rule.onNodeWithTag("composer-format").performClick(); rule.onNodeWithTag("format-link").performClick()
        rule.onNodeWithTag("link-input").assertIsDisplayed()
        @OptIn(ExperimentalTestApi::class) rule.onNodeWithTag("link-input").performKeyInput { pressKey(Key.Escape) }
        rule.onAllNodesWithTag("link-input").assertCountEquals(0)
    }

    @Test fun theLinkButtonOnALinkTakesTheLinkOffInsteadOfAsking() {
        show(ComposerState(open = true, text = "see this", spans = listOf(RichSpan(4, 8, SpanKind.Link, "https://example.com"))))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(5, 6))
        rule.onNodeWithTag("composer-format").performClick(); rule.onNodeWithTag("format-link").assertIsSelected().performClick()
        assertEquals(listOf(5 to 6), unlinks)
        rule.onAllNodesWithTag("link-input").assertCountEquals(0)
    }

    // MARK: Variables and mentions

    private val values = mapOf("contact.name" to "Bo", "contact.first_name" to "Bo", "agent.name" to "Ada", "ticket.number" to "12")
    private val ada = Member(MemberUser("0b1f6d2e-3c4a-4d5e-8f60-7a8b9c0d1e2f", "Ada Lovelace", "ada@example.com"), Role.Agent)
    private val bo = Member(MemberUser("7c9e6679-7425-40de-944b-e07fc1f90ae7", "Bo Peep", "bo@example.com"), Role.Admin)
    private val cy = Member(MemberUser("1b4e28ba-2fa1-11d2-883f-0016d3cca427", "Cy Viewer", "cy@example.com"), Role.Viewer)

    @Test fun twoBracesListTheTicketsVariables() {
        show(ComposerState(open = true, text = "Hi {{"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(5))
        for (key in values.keys) rule.onNodeWithTag("suggest-variable-$key").assertIsDisplayed()
    }

    @Test fun theVariableListNarrowsAsMoreIsTyped() {
        show(ComposerState(open = true, text = "Hi {{ con"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(9))
        rule.onNodeWithTag("suggest-variable-contact.name").assertIsDisplayed(); rule.onNodeWithTag("suggest-variable-contact.first_name").assertIsDisplayed()
        rule.onAllNodesWithTag("suggest-variable-agent.name").assertCountEquals(0)
    }

    @Test fun aVariableRowShowsTheValueItHasForThisTicket() {
        show(ComposerState(open = true, text = "{{"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(2))
        rule.onNodeWithTag("suggest-variable-ticket.number").assertTextContains("12", substring = true)
    }

    @Test fun choosingAVariableHandsItsKeyAndTheTokenBack() {
        show(ComposerState(open = true, text = "Hi {{ con"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(9))
        rule.onNodeWithTag("suggest-variable-contact.name").performClick()
        assertEquals(listOf(VariableToken("con", 3, 9) to "contact.name"), variablePicks)
    }

    @Test fun theCaretDecidesWhichWordIsTheTrigger() {
        show(ComposerState(open = true, text = "Hi {{ con and more"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(18))
        rule.onAllNodesWithTag("suggestions").assertCountEquals(0)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(9))
        rule.onNodeWithTag("suggestions").assertIsDisplayed()
    }

    @Test fun noListWhenThereIsNothingToOffer() {
        show(ComposerState(open = true, text = "{{ zzz"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(6))
        rule.onAllNodesWithTag("suggestions").assertCountEquals(0)
    }

    @Test fun variablesAreNotOfferedInANote() {
        show(ComposerState(open = true, text = "{{", kind = MessageKind.Note), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(2))
        rule.onAllNodesWithTag("suggestions").assertCountEquals(0)
    }

    @Test fun anAtInANoteListsTeammatesButNotViewers() {
        show(ComposerState(open = true, text = "ping @", kind = MessageKind.Note), members = listOf(ada, bo, cy))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(6))
        rule.onNodeWithTag("suggest-member-${ada.id}").assertIsDisplayed(); rule.onNodeWithTag("suggest-member-${bo.id}").assertIsDisplayed()
        rule.onAllNodesWithTag("suggest-member-${cy.id}").assertCountEquals(0)
    }

    @Test fun choosingATeammateHandsTheMemberAndTheTokenBack() {
        show(ComposerState(open = true, text = "ping @b", kind = MessageKind.Note), members = listOf(ada, bo))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(7))
        rule.onAllNodesWithTag("suggest-member-${ada.id}").assertCountEquals(0)
        rule.onNodeWithTag("suggest-member-${bo.id}").performClick()
        assertEquals(listOf(MentionToken("b", 5, 7) to bo), mentionPicks)
    }

    @Test fun anAtInAReplyListsNobody() {
        show(ComposerState(open = true, text = "ping @", kind = MessageKind.Reply), members = listOf(ada, bo))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(6))
        rule.onAllNodesWithTag("suggestions").assertCountEquals(0)
    }

    @Test fun anAtInsideAnAddressListsNobody() {
        show(ComposerState(open = true, text = "mail ada@", kind = MessageKind.Note), members = listOf(ada, bo))
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(9))
        rule.onAllNodesWithTag("suggestions").assertCountEquals(0)
    }

    @Test fun escapeClosesTheListAndItComesBackForTheNextToken() {
        show(ComposerState(open = true, text = "Hi {{ con"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(9))
        rule.onNodeWithTag("suggestions").assertIsDisplayed()
        @OptIn(ExperimentalTestApi::class) rule.onNodeWithTag("composer-field").performKeyInput { pressKey(Key.Escape) }
        rule.onAllNodesWithTag("suggestions").assertCountEquals(0)
    }

    @Test fun theListsRowsAreButtonsWithWordsForTalkBack() {
        show(ComposerState(open = true, text = "{{"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(2))
        rule.onNodeWithContentDescription("Insert {{ contact.name }}").assertIsDisplayed()
    }

    @Test fun theSendCapsuleStaysInReachWhileAListIsOpen() {
        show(ComposerState(open = true, text = "{{"), variables = values)
        rule.onNodeWithTag("composer-field").performTextInputSelection(TextRange(2))
        rule.onNodeWithTag("suggestions").assertIsDisplayed()
        rule.onNodeWithTag("composer-send").assertIsDisplayed()
    }
}
