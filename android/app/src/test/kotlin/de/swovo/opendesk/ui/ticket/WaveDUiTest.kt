package de.swovo.opendesk.ui.ticket

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.ReplyDraft
import de.swovo.opendesk.core.model.ReplySchedule
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.WhatsAppButton
import de.swovo.opendesk.core.model.WhatsAppTemplate
import de.swovo.opendesk.core.model.WhatsAppWindow
import de.swovo.opendesk.core.stores.ComposerState
import de.swovo.opendesk.core.stores.HeldOrigin
import de.swovo.opendesk.core.stores.HeldSend
import de.swovo.opendesk.core.stores.OutgoingMessage
import de.swovo.opendesk.core.stores.Restore
import de.swovo.opendesk.core.support.WhatsAppTemplates
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WaveDUiTest {
    @get:Rule val rule = createComposeRule()
    private val berlin = ZoneId.of("Europe/Berlin")

    // MARK: Schedule control in the send menu

    private var laters = 0; private val sends = mutableListOf<TicketStatus?>(); private var templates = 0

    private fun bar(state: ComposerState, canSchedule: Boolean = true, statuses: List<TicketStatus> = listOf(TicketStatus.Solved), whatsapp: WhatsAppBarUi? = null, block: String? = null) = rule.setContent {
        OpendeskTheme {
            Composer(state, null, statuses, ComposerCallbacks(onSend = { sends += it }, onSendLater = { laters++ }, onTemplates = { templates++ }), canSchedule = canSchedule, whatsapp = whatsapp, sendBlock = block)
        }
    }

    @Test fun theSendMenuOffersSendLaterForAReply() {
        bar(ComposerState(open = true, text = "Hi"))
        rule.onNodeWithTag("composer-send-status").performClick()
        rule.onNodeWithTag("send-later").assertIsDisplayed().performClick()
        assertEquals(1, laters); assertEquals(emptyList<TicketStatus?>(), sends)
    }

    @Test fun sendLaterIsThereEvenWhenTheWorkspaceOffersNoStatusToSet() {
        bar(ComposerState(open = true, text = "Hi"), statuses = emptyList())
        rule.onNodeWithTag("composer-send-status").performClick()
        rule.onNodeWithTag("send-later").assertIsDisplayed()
        rule.onAllNodesWithTag("send-status-solved").assertCountEquals(0)
    }

    @Test fun aNoteHasNoSendMenuAndSoCannotBeScheduled() {
        bar(ComposerState(open = true, text = "n", kind = MessageKind.Note))
        rule.onAllNodesWithTag("composer-send-status").assertCountEquals(0); rule.onAllNodesWithTag("send-later").assertCountEquals(0)
    }

    @Test fun sendLaterIsAbsentWhereTheTicketCannotScheduleAndTheMenuStillWorks() {
        bar(ComposerState(open = true, text = "Hi"), canSchedule = false)
        rule.onNodeWithTag("composer-send-status").performClick()
        rule.onAllNodesWithTag("send-later").assertCountEquals(0); rule.onNodeWithTag("send-status-solved").assertIsDisplayed()
    }

    @Test fun anEmptyReplyCannotBeScheduled() {
        bar(ComposerState(open = true, text = ""))
        rule.onNodeWithTag("composer-send-status").assertIsNotEnabled()
    }

    @Test fun theSendLaterItemHasWordsForTalkBack() {
        bar(ComposerState(open = true, text = "Hi"))
        rule.onNodeWithTag("composer-send-status").performClick()
        rule.onNodeWithContentDescription("Send later").assertIsDisplayed()
    }

    // MARK: The schedule sheet

    private var scheduledAt: Instant? = null; private var dismissed = 0
    private val now = Instant.parse("2026-12-05T10:00:30Z")

    private fun sheet(initial: Instant? = null) = rule.setContent {
        OpendeskTheme { ScheduleSheetContent(now, berlin, initial, onSchedule = { scheduledAt = it }, onDismiss = { dismissed++ }) }
    }

    @Test fun theSheetStartsAnHourAheadInTheDeviceZoneAndSchedulesIt() {
        sheet()
        rule.onNodeWithTag("schedule-date").assertTextContains("2026-12-05")
        rule.onNodeWithTag("schedule-time").assertTextContains("12:00")
        rule.onNodeWithTag("schedule-confirm").assertIsEnabled().performClick()
        assertEquals(Instant.parse("2026-12-05T11:00:00Z"), scheduledAt)
    }

    @Test fun aTimeTooSoonOrTooFarIsRefusedWithItsReasonAndNothingIsScheduled() {
        sheet()
        rule.onNodeWithTag("schedule-time").performTextClearance(); rule.onNodeWithTag("schedule-time").performTextInput("10:00")
        rule.onNodeWithTag("schedule-confirm").assertIsNotEnabled(); rule.onNodeWithTag("schedule-error").assertIsDisplayed()
        rule.onNodeWithTag("schedule-time").performTextClearance(); rule.onNodeWithTag("schedule-time").performTextInput("12:00")
        rule.onNodeWithTag("schedule-date").performTextClearance(); rule.onNodeWithTag("schedule-date").performTextInput("2028-01-01")
        rule.onNodeWithTag("schedule-confirm").assertIsNotEnabled()
        assertEquals(null, scheduledAt)
    }

    @Test fun rubbishInTheFieldsIsNamedAndBlocksTheButton() {
        sheet()
        rule.onNodeWithTag("schedule-date").performTextClearance(); rule.onNodeWithTag("schedule-date").performTextInput("tomorrow")
        rule.onNodeWithTag("schedule-confirm").assertIsNotEnabled(); rule.onNodeWithTag("schedule-error").assertIsDisplayed()
    }

    @Test fun changingTheTimeStartsFromTheCurrentOne() {
        sheet(initial = Instant.parse("2026-12-24T07:30:00Z"))
        rule.onNodeWithTag("schedule-date").assertTextContains("2026-12-24"); rule.onNodeWithTag("schedule-time").assertTextContains("08:30")
    }

    // MARK: The scheduled pill

    private var nowSent = 0; private var changed = 0; private var cancelled = 0

    private fun pill(draft: ReplyDraft, busy: Boolean = false) = rule.setContent {
        OpendeskTheme { ScheduledReplyRow(draft, berlin, Locale.US, busy, onSendNow = { nowSent++ }, onChange = { changed++ }, onCancel = { cancelled++ }) }
    }

    private fun scheduled() = ReplyDraft(ticketId = "t1", bodyHtml = "<p>x</p>", schedule = ReplySchedule(sendAt = "2026-12-06T09:00:00Z"))

    @Test fun aScheduledReplyShowsItsTimeInTheDeviceZoneAndHasThreeActions() {
        pill(scheduled())
        rule.onNodeWithTag("scheduled-pill").assertIsDisplayed().assertTextContains("10:00", substring = true)
        rule.onNodeWithTag("scheduled-pill").assertTextContains("Dec", substring = true)
        rule.onNodeWithTag("scheduled-send-now").performClick(); rule.onNodeWithTag("scheduled-change").performClick(); rule.onNodeWithTag("scheduled-cancel").performClick()
        assertEquals(listOf(1, 1, 1), listOf(nowSent, changed, cancelled))
    }

    @Test fun theActionsHaveWordsForTalkBackAndStopWhileARequestRuns() {
        pill(scheduled(), busy = true)
        rule.onNodeWithContentDescription("Cancel scheduled reply").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Change time").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Send now").assertIsNotEnabled()
    }

    @Test fun aFailedScheduledSendShowsItsReasonInPlainWordsAndNoActions() {
        pill(ReplyDraft(ticketId = "t1", bodyHtml = "<p>x</p>", sendError = "cannot_send_from"))
        rule.onNodeWithTag("scheduled-error").assertIsDisplayed().assertTextContains("address", substring = true)
        rule.onAllNodesWithTag("scheduled-cancel").assertCountEquals(0)
    }

    @Test fun aPlainDraftShowsNothing() {
        pill(ReplyDraft(ticketId = "t1", bodyHtml = "<p>x</p>"))
        rule.onAllNodesWithTag("scheduled-pill").assertCountEquals(0); rule.onAllNodesWithTag("scheduled-error").assertCountEquals(0)
    }

    // MARK: The undo hold

    private val undone = mutableListOf<String>()

    private fun held(seconds: Int, at: Long = System.currentTimeMillis()) = HeldSend(
        "h1", "t1", OutgoingMessage(MessageKind.Reply, "<p>x</p>"), Restore(MessageKind.Reply, "x", emptyList(), emptyList(), null, emptyList(), null, null, null, false, null, emptyList(), emptyList()),
        de.swovo.opendesk.core.model.UserRef("me", "Ada"), HeldOrigin("a", "w"), seconds, at + seconds * 1000L, null, "ticket 12",
    )

    @Test fun aHeldReplyShowsACountdownAndUndo() {
        rule.setContent { OpendeskTheme { HeldSendsBar(listOf(held(10)), onUndo = { undone += it }) } }
        rule.onNodeWithTag("held-send").assertIsDisplayed()
        rule.onNodeWithTag("held-countdown").assertTextContains("10", substring = true)
        rule.onNodeWithTag("held-undo").performClick()
        assertEquals(listOf("h1"), undone)
    }

    @Test fun theCountdownGoesDownOnItsOwnClock() {
        rule.setContent { OpendeskTheme { HeldSendsBar(listOf(held(10)), onUndo = {}) } }
        rule.mainClock.advanceTimeBy(3_100)
        rule.onNodeWithTag("held-countdown").assertTextContains("7", substring = true)
    }

    @Test fun undoHasWordsForTalkBackAndNothingShowsWhenNothingIsHeld() {
        rule.setContent { OpendeskTheme { HeldSendsBar(listOf(held(5)), onUndo = {}) } }
        rule.onNodeWithContentDescription("Undo send").assertIsDisplayed()
    }

    @Test fun nothingShowsWhenNothingIsHeld() {
        rule.setContent { OpendeskTheme { HeldSendsBar(emptyList(), onUndo = {}) } }
        rule.onAllNodesWithTag("held-send").assertCountEquals(0)
    }

    // MARK: WhatsApp window in the bar

    @Test fun insideTheWindowTheBarShowsItAndSendWorks() {
        bar(ComposerState(open = true, text = "Hi"), whatsapp = WhatsAppBarUi(WhatsAppWindow.Mode.Open, closesAtMs = System.currentTimeMillis() + 3 * 3_600_000L))
        rule.onNodeWithTag("whatsapp-window").assertIsDisplayed()
        rule.onNodeWithTag("composer-send").assertIsEnabled()
        rule.onAllNodesWithTag("whatsapp-template").assertCountEquals(0)
    }

    @Test fun outsideTheWindowOnlyATemplateCanGoOutAndFreeFormSendIsOff() {
        bar(ComposerState(open = true, text = "Hi"), whatsapp = WhatsAppBarUi(WhatsAppWindow.Mode.Closed, null))
        rule.onNodeWithTag("whatsapp-window").assertIsDisplayed().assertTextContains("template", substring = true, ignoreCase = true)
        rule.onNodeWithTag("composer-send").assertIsNotEnabled()
        rule.onNodeWithTag("whatsapp-template").assertIsDisplayed().performClick()
        assertEquals(1, templates)
    }

    @Test fun aNoteStillSendsOutsideTheWindow() {
        bar(ComposerState(open = true, text = "n", kind = MessageKind.Note), whatsapp = WhatsAppBarUi(WhatsAppWindow.Mode.Closed, null))
        rule.onNodeWithTag("composer-send").assertIsEnabled(); rule.onAllNodesWithTag("whatsapp-window").assertCountEquals(0)
    }

    @Test fun aNumberThatIsNotConnectedSaysSoAndOffersNoTemplate() {
        bar(ComposerState(open = true, text = "Hi"), whatsapp = WhatsAppBarUi(WhatsAppWindow.Mode.Disconnected, null))
        rule.onNodeWithTag("whatsapp-window").assertTextContains("not connected", substring = true, ignoreCase = true)
        rule.onAllNodesWithTag("whatsapp-template").assertCountEquals(0); rule.onNodeWithTag("composer-send").assertIsNotEnabled()
    }

    @Test fun aBlockedSendShowsItsReasonAndStaysOff() {
        bar(ComposerState(open = true, text = "Hi"), block = "WhatsApp takes one file per message.")
        rule.onNodeWithTag("composer-send-block").assertTextContains("one file", substring = true)
        rule.onNodeWithTag("composer-send").assertIsNotEnabled()
    }

    // MARK: The template sheet

    private var template: WhatsAppTemplates.Form? = null; private var picked: WhatsAppTemplate? = null; private var media = 0; private var removed = 0

    private fun t(id: String, body: String, status: String = "APPROVED", header: String = "", headerContent: String = "", buttons: List<WhatsAppButton> = emptyList()) =
        WhatsAppTemplate(id = id, connectionId = "c1", name = "name_$id", language = "en", category = "UTILITY", status = status, headerType = header, headerContent = headerContent, bodyContent = body, buttons = buttons)

    private fun templateSheet(list: List<WhatsAppTemplate>?, mediaUi: WhatsAppMediaUi? = null, error: String? = null) = rule.setContent {
        OpendeskTheme {
            WhatsAppTemplateContent(list, mediaUi, sending = false, error = error, onPick = { picked = it }, onChooseMedia = { media++ }, onRemoveMedia = { removed++ }, onSend = { template = it }, onDismiss = { dismissed++ })
        }
    }

    @Test fun onlyApprovedTemplatesAreListed() {
        templateSheet(listOf(t("a", "Hi"), t("b", "Hi", status = "PAUSED"), t("c", "Hi", status = "REJECTED"), t("d", "Hi", header = "LOCATION")))
        rule.onNodeWithTag("wa-template-a").assertIsDisplayed()
        rule.onAllNodesWithTag("wa-template-b").assertCountEquals(0); rule.onAllNodesWithTag("wa-template-c").assertCountEquals(0); rule.onAllNodesWithTag("wa-template-d").assertCountEquals(0)
    }

    @Test fun noApprovedTemplateSaysWhatToDo() {
        templateSheet(listOf(t("b", "Hi", status = "PENDING")))
        rule.onNodeWithTag("wa-empty").assertIsDisplayed()
    }

    @Test fun whileLoadingNothingIsOfferedYet() {
        templateSheet(null)
        rule.onNodeWithTag("wa-loading").assertIsDisplayed(); rule.onAllNodesWithTag("wa-empty").assertCountEquals(0)
    }

    @Test fun searchNarrowsTheList() {
        templateSheet(listOf(t("a", "Hi"), t("b", "Hi")))
        rule.onNodeWithTag("wa-template-search").performTextInput("name_b")
        rule.onAllNodesWithTag("wa-template-a").assertCountEquals(0); rule.onNodeWithTag("wa-template-b").assertIsDisplayed()
    }

    @Test fun aPickedTemplateShowsOneFieldPerPlaceholderAndASendThatWaitsForThem() {
        templateSheet(listOf(t("a", "Hello {{1}}, order {{2}} shipped.")))
        rule.onNodeWithTag("wa-template-a").performClick()
        assertEquals("a", picked?.id)
        rule.onNodeWithTag("wa-param-1").assertIsDisplayed(); rule.onNodeWithTag("wa-param-2").assertIsDisplayed()
        rule.onNodeWithTag("wa-send").assertIsNotEnabled()
        rule.onNodeWithTag("wa-param-1").performTextInput("Bo")
        rule.onNodeWithTag("wa-send").assertIsNotEnabled()
        rule.onNodeWithTag("wa-param-2").performTextInput("#42")
        rule.onNodeWithTag("wa-preview").assertTextContains("Hello Bo, order #42 shipped.")
        rule.onNodeWithTag("wa-send").assertIsEnabled().performClick()
        assertEquals(mapOf("1" to "Bo", "2" to "#42"), template?.params); assertEquals("a", template?.template?.id)
    }

    @Test fun thePreviewIsLabelledAsAPreviewBecauseMetaFillsTheRealMessage() {
        templateSheet(listOf(t("a", "Hello {{1}}")))
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-preview-note").assertIsDisplayed()
    }

    @Test fun aNamedPlaceholderGetsAFieldByItsName() {
        templateSheet(listOf(t("a", "Hi {{first_name}}")))
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-param-first_name").assertIsDisplayed()
    }

    @Test fun aTemplateWithNoPlaceholderCanBeSentAtOnce() {
        templateSheet(listOf(t("a", "Thanks for writing.")))
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-send").assertIsEnabled().performClick()
        assertNotNull(template)
    }

    @Test fun aTextHeaderVariableAndAUrlButtonVariableNeedTheirValues() {
        templateSheet(listOf(t("a", "Body", header = "TEXT", headerContent = "Order {{1}}", buttons = listOf(WhatsAppButton("URL", "Track", "https://x.test/{{1}}")))))
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-send").assertIsNotEnabled()
        rule.onNodeWithTag("wa-header-text").performTextInput("A1")
        rule.onNodeWithTag("wa-send").assertIsNotEnabled()
        rule.onNodeWithTag("wa-button-0").performTextInput("abc")
        rule.onNodeWithTag("wa-send").performScrollTo().assertIsEnabled().performClick()
        assertEquals("A1", template?.headerText); assertEquals(mapOf(0 to "abc"), template?.buttonValues)
    }

    @Test fun aMediaHeaderNeedsAFileBeforeSend() {
        templateSheet(listOf(t("a", "Body", header = "IMAGE")))
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-send").assertIsNotEnabled()
        rule.onNodeWithTag("wa-media-choose").performClick(); assertEquals(1, media)
    }

    @Test fun aUploadedMediaHeaderEnablesSendAndCarriesTheUpload() {
        templateSheet(listOf(t("a", "Body", header = "DOCUMENT")), mediaUi = WhatsAppMediaUi("offer.pdf", 1200, uploading = false, attachmentId = "att1"))
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-media-name").assertTextContains("offer.pdf")
        rule.onNodeWithTag("wa-send").assertIsEnabled().performClick()
        assertEquals("att1", template?.headerMediaId)
        rule.onNodeWithTag("wa-media-remove").performClick(); assertEquals(1, removed)
    }

    @Test fun aUploadStillRunningKeepsSendOff() {
        templateSheet(listOf(t("a", "Body", header = "IMAGE")), mediaUi = WhatsAppMediaUi("pic.png", 1200, uploading = true, attachmentId = null))
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-send").assertIsNotEnabled()
    }

    @Test fun aRefusalFromTheServerShowsInPlainWordsAndTheFormStays() {
        templateSheet(listOf(t("a", "Hi")), error = "This WhatsApp template is no longer approved at Meta.")
        rule.onNodeWithTag("wa-template-a").performClick()
        rule.onNodeWithTag("wa-error").assertTextContains("no longer approved", substring = true)
    }

    @Test fun backReturnsToTheListWithoutSending() {
        templateSheet(listOf(t("a", "Hi {{1}}")))
        rule.onNodeWithTag("wa-template-a").performClick(); rule.onNodeWithTag("wa-back").performClick()
        rule.onNodeWithTag("wa-template-a").assertIsDisplayed(); assertTrue(template == null)
    }
}
