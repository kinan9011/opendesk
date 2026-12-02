package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.Billing
import de.swovo.opendesk.core.model.BillingUsage
import de.swovo.opendesk.core.model.Invoice
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MemberUser
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.TeamFull
import de.swovo.opendesk.core.model.TeamMemberRole
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.stores.settings.BillingState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h3000dp-xhdpi")
class PeoplePagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private val me = Member(MemberUser("me", "Me", "me@a.co"), Role.Owner)
    private val bea = Member(MemberUser("u2", "Bea", "b@a.co"), Role.Agent)
    private val memberActions = MemberActions(
        setRole = { m, r -> log += "role:${m.user.id}:$r"; null }, remove = { log += "remove:${it.user.id}"; null }, leave = { log += "leave"; null }, setDeleteRule = { m, r -> log += "rule:${m.user.id}:$r"; null },
        invite = { e, r -> log += "invite:$e:$r"; null }, resend = { log += "resend:$it"; null }, revoke = { log += "revoke:$it"; null }, showLink = { log += "link:$it"; null },
    )

    private fun members(role: Role = Role.Owner, invites: Boolean = true) = rule.setContent {
        OpendeskTheme {
            MembersPage(
                listOf(me, bea), if (invites) listOf(de.swovo.opendesk.core.model.Invitation("i1", "new@a.co", Role.Agent)) else emptyList(), "me", role, true, null,
                assignable = { m -> if (role.isAdmin && m.role == Role.Agent) listOf(Role.Viewer) else emptyList() }, canRemove = { m -> role.isAdmin && m.user.id != "me" }, canSetRule = { m -> role.isAdmin && m.role == Role.Agent },
                canInvite = role.isAdmin, inviteRoles = if (role.isAdmin) listOf(Role.Agent, Role.Viewer) else emptyList(), canLeave = false, actions = memberActions,
            )
        }
    }

    @Test fun anAdminSeesControlsForAnAgentAndNoneForTheOwnerRow() {
        members()
        rule.onNodeWithTag("member-u2").performClick()
        rule.onNodeWithTag("member-role-u2-viewer").assertIsDisplayed().performClick()
        rule.onNodeWithTag("member-rule-u2-all").performClick()
        rule.waitForIdle()
        assertEquals(listOf("role:u2:Viewer", "rule:u2:all"), log)
        rule.onNodeWithTag("member-me").performClick()
        rule.onNodeWithTag("member-remove-me").assertDoesNotExist()
    }

    @Test fun aViewerSeesTheNoteAndNoControls() {
        members(Role.Viewer, invites = false)
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("invite-email").assertDoesNotExist()
        rule.onNodeWithTag("member-u2").performClick()
        rule.onNodeWithTag("member-remove-u2").assertDoesNotExist()
        rule.onNodeWithTag("member-role-u2-viewer").assertDoesNotExist()
    }

    @Test fun inviteIsOfferedOnlyWithAnAddressAndSendsRoleAndEmail() {
        members()
        rule.onNodeWithTag("invite-send").assertIsNotEnabled()
        rule.onNodeWithTag("invite-email").performTextInput("x@a.co")
        rule.onNodeWithTag("invite-role-viewer").performClick()
        rule.onNodeWithTag("invite-send").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("invite:x@a.co:Viewer"), log)
        rule.onNodeWithTag("invitation-link-i1").performClick()
        rule.onNodeWithTag("invitation-resend-i1").performClick()
        rule.waitForIdle()
        assertEquals(listOf("invite:x@a.co:Viewer", "link:i1", "resend:i1"), log)
    }

    private val teamActions = TeamActions(
        create = { n, _, m, p -> log += "create:$n:${m.sorted()}:$p"; null }, update = { t, n, _, m -> log += "update:${t.id}:$n:${m.sorted()}"; null }, delete = { log += "delete:${it.id}"; null },
        join = { log += "join:${it.id}"; null }, leave = { log += "leave:${it.id}"; null },
    )
    private val team = TeamFull("t1", "Support", "d", false, listOf(TeamMemberRole("me", "lead"), TeamMemberRole("u2")))

    @Test fun teamsOfferWhatTheRoleAllows() {
        rule.setContent { OpendeskTheme { TeamsPage(listOf(team), listOf("me" to "Me", "u2" to "Bea", "u3" to "Cy"), "me", true, true, { false }, { true }, true, null, teamActions) } }
        rule.onNodeWithTag("team-edit-t1").assertIsDisplayed()
        rule.onNodeWithTag("team-leave-t1").performClick()
        rule.onNodeWithTag("team-join-t1").assertDoesNotExist()
        rule.onNodeWithTag("team-new").performClick()
        rule.onNodeWithTag("team-name").performTextInput("New")
        rule.onNodeWithTag("team-member-u3").performClick()
        rule.onNodeWithTag("team-private").performClick()
        rule.onNodeWithTag("team-save").performClick()
        rule.waitForIdle()
        assertEquals(listOf("leave:t1", "create:New:[u3]:true"), log)
    }

    @Test fun aReaderSeesTheTeamsAndNoControls() {
        rule.setContent { OpendeskTheme { TeamsPage(listOf(team), emptyList(), "me", false, false, { false }, { false }, true, null, teamActions) } }
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("team-new").assertDoesNotExist()
        rule.onNodeWithTag("team-edit-t1").assertDoesNotExist()
        rule.onNodeWithTag("team-delete-t1").assertDoesNotExist()
    }

    @Test fun theConfirmPlanNamesWhatGoesAndNeedsTheTypedNameWhenAsked() {
        var confirmed: String? = null
        rule.setContent { OpendeskTheme { ConfirmPlanContent(ConfirmPlan("Delete this workspace?", listOf("The workspace “Acme”", "All its tickets"), "Delete workspace", typed = "Acme"), { confirmed = it }, {}) } }
        rule.onNodeWithTag("confirm-plan-line-0").assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-line-1").assertIsDisplayed()
        rule.onNodeWithTag("confirm-plan-ok").performClick()
        assertEquals("a tap before the name is typed does nothing", null, confirmed)
        rule.onNodeWithTag("confirm-plan-typed").performTextInput("Acme")
        rule.onNodeWithTag("confirm-plan-ok").performClick()
        assertEquals("Acme", confirmed)
    }

    @Test fun billingShowsTheApisFiguresAndOnlyAWebLink() {
        var web = 0
        val b = Billing(plan = "self_hosted", billingEnabled = true, status = "active", seats = 3, billedSeats = 4, usage = BillingUsage(members = 4))
        rule.setContent { OpendeskTheme { BillingPage(BillingState(b, listOf(Invoice("in_1", "A-1", "2026-01-02T00:00:00Z", 1999, "usd", "paid", description = "Pro")), loaded = true), { web++ }) } }
        rule.onNodeWithTag("billing-plan").assertIsDisplayed()
        rule.onNodeWithTag("billing-seats").assertIsDisplayed()
        rule.onNodeWithTag("invoice-in_1").assertIsDisplayed()
        rule.onNodeWithTag("billing-manage").performClick()
        assertEquals(1, web)
    }

    @Test fun billingDisabledShowsTheFixedLineAndNoPayLink() {
        rule.setContent { OpendeskTheme { BillingPage(BillingState(loaded = true, disabled = true), {}) } }
        rule.onNodeWithTag("billing-disabled").assertIsDisplayed()
        rule.onNodeWithTag("billing-manage").assertDoesNotExist()
    }

    // D: the behaviour behind the EscapeCloses source count: Escape closes the member record that is open.
    @Test fun escapeClosesTheOpenMemberRecord() {
        val escape = SettingsEscape()
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalSettingsEscape provides escape) {
                OpendeskTheme {
                    MembersPage(
                        listOf(me, bea), emptyList(), "me", Role.Owner, true, null, assignable = { m -> if (m.role == Role.Agent) listOf(Role.Viewer) else emptyList() }, canRemove = { true }, canSetRule = { false },
                        canInvite = true, inviteRoles = listOf(Role.Agent), canLeave = false, actions = memberActions,
                    )
                }
            }
        }
        rule.onNodeWithTag("member-u2").performClick()
        rule.onNodeWithTag("member-role-u2-viewer").assertIsDisplayed()
        assertEquals(1, escape.registered())
        assertTrue(escape.handle()); rule.waitForIdle()
        rule.onNodeWithTag("member-role-u2-viewer").assertDoesNotExist()
        assertEquals(0, escape.registered())
    }
}
