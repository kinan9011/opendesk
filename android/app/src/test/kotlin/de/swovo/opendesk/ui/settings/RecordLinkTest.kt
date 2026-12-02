package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MemberUser
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.Webhook
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A link `settings/<page>/<id>` opens that record once the list is read, and the request is used up whether the record was found or not (W5b-0, H9). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h4000dp-xhdpi")
class RecordLinkTest {
    @get:Rule val rule = createComposeRule()
    private val me = Member(MemberUser("me", "Ada", "a@a.co"), Role.Owner)
    private val bea = Member(MemberUser("u2", "Bea", "b@a.co"), Role.Agent)
    private val noMemberActions = MemberActions(
        setRole = { _, _ -> null }, remove = { null }, leave = { null }, setDeleteRule = { _, _ -> null },
        invite = { _, _ -> null }, resend = { null }, revoke = { null }, showLink = { null },
    )
    private val noHookActions = WebhookActions(
        create = { null }, update = { _, _ -> null }, delete = { null }, verify = { _, _ -> null }, test = { null }, openDeliveries = { }, problem = { null },
    )
    private val hook = Webhook("h1", "https://hooks.example.com/in", "note", listOf("*"), emptyList(), true, true)
    private var used = 0

    private fun members(openRecord: String?, loaded: Boolean = true) = rule.setContent {
        OpendeskTheme {
            MembersPage(
                listOf(me, bea), emptyList(), "me", Role.Owner, loaded, null,
                assignable = { m -> if (m.role == Role.Agent) listOf(Role.Viewer) else emptyList() }, canRemove = { true }, canSetRule = { false },
                canInvite = true, inviteRoles = listOf(Role.Agent), canLeave = false, actions = noMemberActions,
                openRecord = openRecord, onRecordOpened = { used++ },
            )
        }
    }

    @Test fun aMemberLinkOpensItsRecord() {
        members("u2"); rule.waitForIdle()
        rule.onNodeWithTag("member-role-u2-viewer").assertIsDisplayed()
        assertEquals("used once", 1, used)
    }

    @Test fun aLinkToAnUnknownMemberOpensNothingAndIsUsedUp() {
        members("not-here"); rule.waitForIdle()
        rule.onNodeWithTag("member-role-u2-viewer").assertDoesNotExist()
        rule.onNodeWithTag("member-remove-u2").assertDoesNotExist()
        assertEquals(1, used)
    }

    @Test fun aLinkWaitsForTheListToBeRead() {
        var loaded by mutableStateOf(false)
        rule.setContent {
            OpendeskTheme {
                MembersPage(
                    if (loaded) listOf(me, bea) else emptyList(), emptyList(), "me", Role.Owner, loaded, null,
                    assignable = { m -> if (m.role == Role.Agent) listOf(Role.Viewer) else emptyList() }, canRemove = { true }, canSetRule = { false },
                    canInvite = true, inviteRoles = listOf(Role.Agent), canLeave = false, actions = noMemberActions, openRecord = "u2", onRecordOpened = { used++ },
                )
            }
        }
        rule.waitForIdle()
        assertEquals("not used before the list arrived", 0, used)
        loaded = true; rule.waitForIdle()
        rule.onNodeWithTag("member-role-u2-viewer").assertIsDisplayed()
        assertEquals(1, used)
    }

    @Test fun aWebhookLinkOpensItsRecord() {
        rule.setContent { OpendeskTheme { WebhooksPage(listOf(hook), true, null, emptyList(), true, noHookActions, openRecord = "h1", onRecordOpened = { used++ }) } }
        rule.waitForIdle()
        rule.onNodeWithTag("hook-url").assertIsDisplayed()
        assertEquals(1, used)
    }

    @Test fun aWebhookLinkForAnotherRecordOpensNothingAndIsUsedUp() {
        rule.setContent { OpendeskTheme { WebhooksPage(listOf(hook), true, null, emptyList(), true, noHookActions, openRecord = "h-other", onRecordOpened = { used++ }) } }
        rule.waitForIdle()
        rule.onNodeWithTag("hook-url").assertDoesNotExist()
        assertEquals(1, used)
    }

    @Test fun aViewerIsNotGivenTheEditFormByALink() {
        val escape = SettingsEscape()
        rule.setContent { androidx.compose.runtime.CompositionLocalProvider(LocalSettingsEscape provides escape) { OpendeskTheme { WebhooksPage(listOf(hook), true, null, emptyList(), false, noHookActions, openRecord = "h1", onRecordOpened = { used++ }) } } }
        rule.waitForIdle()
        rule.onNodeWithTag("hook-url").assertDoesNotExist()
        assertEquals("no record is open for Escape to close either", 0, escape.registered())
        assertEquals(1, used)
    }
}
