package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.swovo.opendesk.core.model.Billing
import de.swovo.opendesk.core.model.Invitation
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.TeamFull
import de.swovo.opendesk.core.settings.ConfirmPlan
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.stores.settings.BillingState
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.Pill
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

private fun roleLabel(r: Role) = when (r) { Role.Owner -> "Owner"; Role.Admin -> "Admin"; Role.Agent -> "Agent"; Role.Viewer -> "Viewer" }

class MemberActions(
    val setRole: suspend (Member, Role) -> String?,
    val remove: suspend (Member) -> String?,
    val leave: suspend () -> String?,
    val setDeleteRule: suspend (Member, String) -> String?,
    val invite: suspend (email: String, role: Role) -> String?,
    val resend: suspend (String) -> String?,
    val revoke: suspend (String) -> String?,
    val showLink: suspend (String) -> String?,
)

/** The people and invitations. Controls come from the member rules for the signed-in role; the server decides, and a refusal removes them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MembersPage(
    members: List<Member>,
    invitations: List<Invitation>,
    me: String?,
    myRole: Role,
    loaded: Boolean,
    error: String?,
    assignable: (Member) -> List<Role>,
    canRemove: (Member) -> Boolean,
    canSetRule: (Member) -> Boolean,
    canInvite: Boolean,
    inviteRoles: List<Role>,
    canLeave: Boolean,
    actions: MemberActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    /** A link named this member: its row opens once the list is read, and the request is then used up (found or not). */
    openRecord: String? = null,
    onRecordOpened: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<String?>(null) }
    EscapeCloses(open != null) { open = null }
    LaunchedEffect(openRecord, loaded, members) {
        val id = openRecord ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect // the list is not read yet: the request waits
        if (members.any { it.user.id == id }) open = id
        onRecordOpened()
    }
    var notice by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf<ConfirmFor?>(null) }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    SettingsPageScaffold("Members", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        if (!canInvite && !members.any { assignable(it).isNotEmpty() }) ReadOnlyNote("You can see who is here. Managing people is for admins.")
        if (canInvite) InviteForm(inviteRoles, actions.invite)
        if (invitations.isNotEmpty()) SettingsSection("Invitations") {
            for (i in invitations) {
                SettingsRow(PlainText.clean(i.email, 80), subtitle = roleLabel(i.role), tag = "invitation-${i.id}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextLink("Resend", { run { actions.resend(i.id) } }, tag = "invitation-resend-${i.id}")
                    TextLink("Show link", { run { actions.showLink(i.id) } }, tag = "invitation-link-${i.id}")
                    TextLink("Revoke", { confirming = ConfirmFor.Revoke(i) }, tag = "invitation-revoke-${i.id}")
                }
            }
        }
        SettingsSection("People") {
            if (loaded && members.isEmpty()) Text("No one yet.", style = MaterialTheme.typography.bodyMedium)
            for (m in members) {
                val roles = assignable(m)
                val mine = m.user.id == me
                SettingsRow(PlainText.clean(m.user.name.ifEmpty { m.user.email.orEmpty() }, 80) + if (mine) " (you)" else "", subtitle = listOfNotNull(PlainText.clean(m.user.email, 80).ifEmpty { null }, roleLabel(m.role)).joinToString(" · "), tag = "member-${m.user.id}") { open = if (open == m.user.id) null else m.user.id }
                if (open == m.user.id) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (r in roles) ActionChip("Make ${roleLabel(r).lowercase()}", { run { actions.setRole(m, r) } }, tag = "member-role-${m.user.id}-${r.name.lowercase()}")
                        if (canSetRule(m)) for ((rule, label) in listOf("default" to "Delete: workspace default", "off" to "Delete: nothing", "own" to "Delete: own notes", "all" to "Delete: any message")) Chip(label, (m.messageDelete ?: "default") == rule, { run { actions.setDeleteRule(m, rule) } }, tag = "member-rule-${m.user.id}-$rule")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (canRemove(m)) TextLink("Remove from workspace", { confirming = ConfirmFor.Remove(m) }, tag = "member-remove-${m.user.id}")
                        if (mine && canLeave) TextLink("Leave workspace", { confirming = ConfirmFor.Leave }, tag = "member-leave")
                    }
                }
            }
        }
    }
    confirming?.let { c ->
        val plan = when (c) {
            is ConfirmFor.Remove -> ConfirmPlan("Remove ${PlainText.clean(c.member.user.name, 60)}?", listOf("${PlainText.clean(c.member.user.name.ifEmpty { c.member.user.email.orEmpty() }, 60)}'s access to this workspace"), "Remove")
            ConfirmFor.Leave -> ConfirmPlan("Leave this workspace?", listOf("Your access to this workspace"), "Leave")
            is ConfirmFor.Revoke -> ConfirmPlan("Revoke this invitation?", listOf("The invitation sent to ${PlainText.clean(c.invitation.email, 80)}"), "Revoke")
        }
        Dialog(onDismissRequest = { confirming = null }) {
            ConfirmPlanContent(plan, {
                confirming = null
                run { when (c) { is ConfirmFor.Remove -> actions.remove(c.member); ConfirmFor.Leave -> actions.leave(); is ConfirmFor.Revoke -> actions.revoke(c.invitation.id) } }
            }, { confirming = null })
        }
    }
}

private sealed interface ConfirmFor {
    data class Remove(val member: Member) : ConfirmFor
    data object Leave : ConfirmFor
    data class Revoke(val invitation: Invitation) : ConfirmFor
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InviteForm(roles: List<Role>, invite: suspend (String, Role) -> String?) {
    var email by remember { mutableStateOf("") }
    var role by remember(roles) { mutableStateOf(roles.lastOrNull { it == Role.Agent } ?: roles.firstOrNull()) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    SettingsSection("Invite someone") {
        OdTextField("Email", email, { email = it.take(254) }, FieldKind.Email, tag = "invite-email")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (r in roles) Chip(roleLabel(r), role == r, { role = r }, tag = "invite-role-${r.name.lowercase()}") }
        submit.error?.let { ErrorText(it) }
        PrimaryButton("Send invitation", { val r = role ?: return@PrimaryButton; scope.launch { submit.run { invite(email, r)?.let { throw UiMessage(it) }; email = "" } } }, enabled = email.isNotBlank() && role != null, busy = submit.busy, tag = "invite-send")
    }
}

class TeamActions(
    val create: suspend (name: String, description: String, members: Set<String>, private: Boolean) -> String?,
    val update: suspend (TeamFull, String, String, Set<String>) -> String?,
    val delete: suspend (TeamFull) -> String?,
    val join: suspend (TeamFull) -> String?,
    val leave: suspend (TeamFull) -> String?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamsPage(
    teams: List<TeamFull>,
    people: List<Pair<String, String>>,
    me: String?,
    canWrite: Boolean,
    canPrivate: Boolean,
    canJoin: (TeamFull) -> Boolean,
    canLeave: (TeamFull) -> Boolean,
    loaded: Boolean,
    error: String?,
    actions: TeamActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<String?>(null) } // "new" or a team id
    EscapeCloses(editing != null) { editing = null }
    var deleting by remember { mutableStateOf<TeamFull?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    fun run(block: suspend () -> String?) { scope.launch { notice = block() } }
    SettingsPageScaffold("Teams", modifier, onBack) {
        (notice ?: error)?.let { ErrorText(it) }
        if (!canWrite) ReadOnlyNote("You can see the teams. Changing them is for admins and team leads.")
        if (canWrite && editing != "new") SecondaryButton("New team", { editing = "new" }, tag = "team-new")
        if (editing == "new") TeamForm(null, people, canPrivate, { n, d, m, p -> actions.create(n, d, m, p) }, { editing = null })
        if (loaded && teams.isEmpty() && editing != "new") Text("No teams yet.", style = MaterialTheme.typography.bodyMedium, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("teams-empty"))
        for (t in teams) {
            if (editing == t.id && canWrite) TeamForm(t, people, canPrivate, { n, d, m, _ -> actions.update(t, n, d, m) }, { editing = null })
            else SettingsSection(null) {
                SettingsRow(PlainText.clean(t.name, 80), subtitle = listOfNotNull("${t.roles.size} members", if (t.private) "Private" else null, t.description.takeIf { it.isNotBlank() }?.let { PlainText.clean(it, 80) }).joinToString(" · "), tag = "team-${t.id}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (canWrite) TextLink("Edit", { editing = t.id }, tag = "team-edit-${t.id}")
                    if (canJoin(t)) TextLink("Join", { run { actions.join(t) } }, tag = "team-join-${t.id}")
                    if (canLeave(t)) TextLink("Leave", { run { actions.leave(t) } }, tag = "team-leave-${t.id}")
                    if (canWrite) TextLink("Delete", { deleting = t }, tag = "team-delete-${t.id}")
                }
            }
        }
    }
    deleting?.let { t ->
        Dialog(onDismissRequest = { deleting = null }) {
            ConfirmPlanContent(ConfirmPlan("Delete this team?", listOf("The team “${PlainText.clean(t.name, 60)}” and its ${t.roles.size} memberships", "Routing rules and views that name it stop matching"), "Delete team"), { deleting = null; run { actions.delete(t) } }, { deleting = null })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TeamForm(team: TeamFull?, people: List<Pair<String, String>>, canPrivate: Boolean, onSave: suspend (String, String, Set<String>, Boolean) -> String?, onClose: () -> Unit) {
    var name by remember(team) { mutableStateOf(team?.name.orEmpty()) }
    var description by remember(team) { mutableStateOf(team?.description.orEmpty()) }
    var members by remember(team) { mutableStateOf(team?.roles?.map { it.userId }?.toSet() ?: emptySet()) }
    var private by remember(team) { mutableStateOf(team?.private ?: false) }
    val submit = rememberSubmit()
    val scope = rememberCoroutineScope()
    SettingsSection(if (team == null) "New team" else "Edit team") {
        OdTextField("Name", name, { name = it.take(80) }, FieldKind.Name, tag = "team-name")
        OdTextField("Description (optional)", description, { description = it.take(280) }, FieldKind.Name, tag = "team-description")
        if (team == null && canPrivate) ToggleRow("Private: only its members see its tickets", private, { private = it }, tag = "team-private")
        Text("Members", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, n) in people) Chip(PlainText.clean(n, 30), id in members, { members = if (id in members) members - id else members + id }, tag = "team-member-$id")
        }
        submit.error?.let { ErrorText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PrimaryButton("Save", { scope.launch { submit.run { onSave(name, description, members, private)?.let { throw UiMessage(it) }; onClose() } } }, enabled = name.isNotBlank(), busy = submit.busy, tag = "team-save")
            TextLink("Cancel", onClose, tag = "team-cancel")
        }
    }
}

/** Plan state and figures as the API sends them; every change and every payment is the instance's web page. */
@Composable
fun BillingPage(state: BillingState, onManageOnWeb: () -> Unit, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val colors = OpendeskTheme.colors
    SettingsPageScaffold("Plan and billing", modifier, onBack) {
        if (state.disabled) { Text("Billing isn't used on this server.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("billing-disabled")); return@SettingsPageScaffold }
        val b = state.billing
        if (b == null) { Text(state.error ?: "Loading", style = MaterialTheme.typography.bodyMedium, color = colors.fg3); return@SettingsPageScaffold }
        SettingsSection("Plan") {
            SettingsRow("Plan", trailing = PlainText.clean(b.plan.replace('_', ' ').replaceFirstChar { it.uppercase() }, 30), tag = "billing-plan")
            if (b.billingEnabled) {
                SettingsRow("Status", trailing = PlainText.clean(b.status.replace('_', ' '), 30), tag = "billing-status")
                SettingsRow("Billed", trailing = if (b.interval == "year") "Yearly" else "Monthly", tag = "billing-interval")
                b.currentPeriodEnd?.let { SettingsRow(if (b.cancelAtPeriodEnd) "Ends" else "Renews", trailing = it.take(10), tag = "billing-period") }
            }
        }
        SettingsSection("Seats and limits") {
            SettingsRow("Seats billed", trailing = "${b.seats}", tag = "billing-seats")
            SettingsRow("People who count", trailing = "${b.billedSeats}", tag = "billing-billed-seats")
            SettingsRow("Members", trailing = "${b.usage.members}" + if (b.limits.maxMembers > 0) " of ${b.limits.maxMembers}" else "", tag = "billing-members")
            SettingsRow("Mailboxes", trailing = "${b.usage.mailboxes}" + if (b.limits.maxMailboxes > 0) " of ${b.limits.maxMailboxes}" else "", tag = "billing-mailboxes")
        }
        SettingsSection("AI usage") {
            if (b.ai.unlimited) SettingsRow("Allowance", trailing = "Unlimited", tag = "billing-ai-unlimited") else {
                SettingsRow("Left", trailing = usd(b.ai.remainingUsd), tag = "billing-ai-left")
                SettingsRow("Used this month", trailing = usd(b.ai.usedUsd) + " of " + usd(b.ai.monthlyUsd), tag = "billing-ai-used")
                if (b.ai.purchasedUsd > 0) SettingsRow("Bought, not yet used", trailing = usd(b.ai.purchasedUsd), tag = "billing-ai-bought")
            }
            b.autoRecharge?.let { SettingsRow("Auto-recharge", trailing = if (it.enabled) "On" else "Off", tag = "billing-auto") }
            b.paymentMethod?.let { SettingsRow("Card", trailing = PlainText.clean(it.brand, 20) + " •••• " + PlainText.clean(it.last4, 4), tag = "billing-card") }
        }
        if (state.invoices.isNotEmpty()) SettingsSection("Recent invoices") {
            for (i in state.invoices.take(12)) SettingsRow(PlainText.clean(i.number.ifEmpty { i.description }, 40), subtitle = i.created.take(10), trailing = money(i.total, i.currency) + " " + PlainText.clean(i.status, 14), tag = "invoice-${i.id}")
        }
        if (b.billingEnabled) SettingsSection(null, footer = "Plan changes, cards and invoices are managed on the web.") { SettingsRow("Manage billing on the web", tag = "billing-manage") { onManageOnWeb() } }
    }
}

internal fun usd(v: Double): String = "$" + String.format(java.util.Locale.US, "%.2f", v)
internal fun money(minor: Long, currency: String): String = String.format(java.util.Locale.US, "%.2f", minor / 100.0) + " " + PlainText.clean(currency.uppercase(), 3)
