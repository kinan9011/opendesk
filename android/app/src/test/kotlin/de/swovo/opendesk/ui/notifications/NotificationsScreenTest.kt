package de.swovo.opendesk.ui.notifications

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.stores.NotificationsState
import de.swovo.opendesk.ui.components.Tone
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationsScreenTest {
    @get:Rule val rule = createComposeRule()
    private fun n(json: String) = ApiJson.decodeFromString(AppNotification.serializer(), json)
    private val reply = n("""{"id":"n1","type":"customer_replied","ticket":{"id":"t1","number":42,"subject":"Refund"},"data":{"contact":{"name":"Bo"},"preview":"Where is it?"},"created_at":"2026-01-01T10:00:00Z"}""")
    private val read = n("""{"id":"n2","type":"assigned","ticket":{"id":"t2","number":7,"subject":"Login"},"data":{"actor":{"name":"Ada"}},"read_at":"2026-01-01T11:00:00Z"}""")
    private val opened = mutableListOf<String>(); private var all = 0; private var unread = mutableListOf<Boolean>(); private var retried = 0

    private fun show(state: NotificationsState) = rule.setContent {
        OpendeskTheme { NotificationsScreen(state, NotificationCallbacks({ opened += it.id }, { all++ }, { unread += it }, {}, { retried++ }), 1_800_000_000_000L) }
    }

    @Test fun rowsShowTheTitleTheTicketAndThePreview() {
        show(NotificationsState(items = listOf(reply, read), loadedOnce = true, unread = 1))
        rule.onNodeWithText("Bo replied").assertIsDisplayed(); rule.onNodeWithText("#42 Refund").assertIsDisplayed(); rule.onNodeWithText("Where is it?").assertIsDisplayed()
        rule.onNodeWithText("Ada assigned you a ticket").assertIsDisplayed()
    }

    @Test fun tappingARowOpensIt() {
        show(NotificationsState(items = listOf(reply), loadedOnce = true, unread = 1))
        rule.onNodeWithTag("notification-n1").performClick(); assertEquals(listOf("n1"), opened)
    }

    @Test fun markAllReadShowsOnlyWhileSomethingIsUnread() {
        show(NotificationsState(items = listOf(reply), loadedOnce = true, unread = 1))
        rule.onNodeWithTag("notifications-mark-all").performClick(); assertEquals(1, all)
        rule.onNodeWithTag("notifications-unread").performClick(); assertEquals(listOf(true), unread)
    }

    @Test fun noMarkAllWhenAllAreRead() {
        show(NotificationsState(items = listOf(read), loadedOnce = true, unread = 0))
        rule.onAllNodesWithTag("notifications-mark-all").assertCountEquals(0)
    }

    @Test fun emptyAndErrorUseTheSharedEmptyState() {
        show(NotificationsState(loadedOnce = true)); rule.onNodeWithTag("empty-state").assertIsDisplayed(); rule.onNodeWithText("No notifications yet").assertIsDisplayed()
    }

    @Test fun anErrorOffersRetry() {
        show(NotificationsState(loadedOnce = true, error = "Couldn't reach the server."))
        rule.onNodeWithTag("notifications-retry").performClick(); assertEquals(1, retried)
    }

    @Test fun beforeTheFirstAnswerItIsQuiet() { show(NotificationsState()); rule.onNodeWithTag("notifications-loading").assertIsDisplayed() }

    @Test fun tonesAndTargetsFollowTheWeb() {
        assertEquals(Tone.Info, NotificationStyle.tone(reply)); assertEquals(Tone.Info, NotificationStyle.tone(read))
        assertEquals(NotificationTarget.Ticket("t1"), NotificationStyle.target(reply))
        assertEquals(NotificationTarget.Web("/settings/billing"), NotificationStyle.target(n("""{"id":"x","type":"ai_balance_low"}""")))
        assertEquals(NotificationTarget.Web("/settings/import?id=a%20b"), NotificationStyle.target(n("""{"id":"x","type":"import_finished","data":{"import_id":"a b","status":"completed"}}""")))
        assertEquals(Tone.Ok, NotificationStyle.tone(n("""{"id":"x","type":"import_finished","data":{"status":"completed"}}""")))
        assertEquals(NotificationTarget.Wiki(null, null), NotificationStyle.target(n("""{"id":"x","type":"wiki_mention"}""")))
        assertEquals(NotificationTarget.Wiki("p1", "t1"), NotificationStyle.target(n("""{"id":"x","type":"wiki_comment","data":{"page_id":"p1","thread_id":"t1","preview":"hello"}}""")))
        assertEquals("a bad page id opens the wiki home only", NotificationTarget.Wiki(null, "t1"), NotificationStyle.target(n("""{"id":"x","type":"wiki_mention","data":{"page_id":"../x","thread_id":"t1"}}""")))
        assertEquals(NotificationTarget.Wiki("p1", null), NotificationStyle.target(n("""{"id":"x","type":"wiki_reminder","data":{"page_id":"p1","label":"Pay the invoice"}}""")))
        assertEquals(NotificationTarget.Mail, NotificationStyle.target(n("""{"id":"x","type":"collab_mention"}""")))
        assertEquals(NotificationTarget.None, NotificationStyle.target(n("""{"id":"x","type":"nothing_known"}""")))
        assertEquals(NotificationTarget.Web("/settings/teams/t%2F1"), NotificationStyle.target(n("""{"id":"x","type":"team_joined","data":{"team":{"id":"t/1"}}}""")))
    }
}
