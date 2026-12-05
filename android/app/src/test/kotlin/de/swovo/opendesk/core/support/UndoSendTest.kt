package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.WorkspaceSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class UndoSendTest {
    private fun settings(mail: Int? = null, chat: Int? = null) = WorkspaceSettings(undoSendSeconds = mail, undoSendChatSeconds = chat)

    @Test fun anEmailReplyWaitsFiveSecondsByDefaultAndAChatReplyGoesAtOnce() {
        assertEquals(5, UndoSend.seconds(settings(), Channel.Email))
        assertEquals(0, UndoSend.seconds(settings(), Channel.Chat))
        assertEquals(5, UndoSend.seconds(null, Channel.Email))
        assertEquals(0, UndoSend.seconds(null, Channel.Chat))
    }

    @Test fun everyOtherChannelFollowsTheEmailSetting() {
        for (c in listOf(Channel.Api, Channel.Portal, Channel.Phone, Channel.Whatsapp)) assertEquals(10, UndoSend.seconds(settings(mail = 10, chat = 30), c))
        assertEquals(5, UndoSend.seconds(settings(chat = 30), null))
    }

    @Test fun eachSettingIsReadForItsOwnChannel() {
        assertEquals(20, UndoSend.seconds(settings(mail = 20, chat = 0), Channel.Email))
        assertEquals(30, UndoSend.seconds(settings(mail = 0, chat = 30), Channel.Chat))
        assertEquals(0, UndoSend.seconds(settings(mail = 0, chat = 30), Channel.Email))
    }

    @Test fun zeroMeansAtOnceAndEveryChoiceIsKept() {
        for (n in listOf(0, 5, 10, 20, 30)) {
            assertEquals(n, UndoSend.seconds(settings(mail = n), Channel.Email))
            assertEquals(n, UndoSend.seconds(settings(chat = n), Channel.Chat))
        }
    }

    @Test fun aValueTheServerNeverOffersFallsBackToTheDefault() {
        // 1 and 31 sit next to the ends of the offered range, and -1 below it: none of them is a hold the settings page can make.
        for (bad in listOf(-1, 1, 31, 99)) {
            assertEquals(5, UndoSend.seconds(settings(mail = bad), Channel.Email))
            assertEquals(0, UndoSend.seconds(settings(chat = bad), Channel.Chat))
        }
    }
}
