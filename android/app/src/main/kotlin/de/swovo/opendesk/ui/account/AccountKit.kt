package de.swovo.opendesk.ui.account

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.session.AccountKeyring
import de.swovo.opendesk.core.session.DeviceAccount
import de.swovo.opendesk.core.session.SessionState
import de.swovo.opendesk.ui.components.Avatar
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.Segment
import de.swovo.opendesk.ui.components.Segmented
import de.swovo.opendesk.ui.components.TonePill
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.animateOdColor
import de.swovo.opendesk.ui.theme.hue

/**
 * The hue of each personal page's tile on the Account page (`AccountRoute.tone`, `AccountRoute.swift`): Profile indigo, Security green,
 * Notifications rose, This phone gray, Saved replies teal, Views blue, Workspaces orange, Appearance amber, Shortcuts violet, About cyan.
 * Null for a page that is not one of them (a workspace setting), whose tile keeps its own.
 */
fun accountHue(pageId: String): Hue? = when (pageId) {
    "me/profile" -> Hue.Indigo
    "me/security" -> Hue.Green
    "me/notifications" -> Hue.Rose
    "me/device" -> Hue.Gray
    "me/saved-replies" -> Hue.Teal
    "me/views" -> Hue.Blue
    "me/workspaces" -> Hue.Orange
    "me/appearance" -> Hue.Amber
    "me/shortcuts" -> Hue.Violet
    "me/about" -> Hue.Cyan
    "me/account" -> Hue.Blue
    else -> null
}

/** What an account row says under the name: the address, and the server when it isn't Cloud (`AccountSwitcherPanel.detail`). */
fun accountDetail(account: DeviceAccount): String = if (account.instance.isCloud) account.email else "${account.email} · ${account.instance.displayHost}"

/** Where the rows of a switcher put their test tags: the Account page and the Account home are both on a wide window, so they never share one. */
class SwitcherTags(val prefix: String) {
    fun active() = "$prefix-active"
    fun account(userId: String) = "$prefix-$userId"
    fun signOut(userId: String) = if (prefix == "account") "sign-out-$userId" else "$prefix-sign-out-$userId"
    fun add() = "$prefix-add"
    fun full() = "$prefix-full"
}

/**
 * Every account signed in on this phone (`AccountSwitcherPanel`): tap one to open it, its "Sign out" to end it, or add another. With one
 * account it is just the way to add a second. The open account has a tick and is not a button.
 */
@Composable
fun AccountSwitcherPanel(
    state: SessionState,
    onSwitch: (DeviceAccount) -> Unit,
    onAdd: () -> Unit,
    onSignOut: (DeviceAccount) -> Unit,
    modifier: Modifier = Modifier,
    tags: SwitcherTags = SwitcherTags("account"),
    /** Rows the page shows with the open account even when it is the only one (the Account page lists who is signed in). */
    alwaysList: Boolean = false,
) {
    val many = state.accounts.size > 1
    val full = state.accounts.size >= AccountKeyring.MAX_ACCOUNTS
    MenuGroup(
        if (many) stringResource(R.string.account_accounts) else null, modifier,
        footer = if (full) stringResource(R.string.account_add_full, AccountKeyring.MAX_ACCOUNTS) else null, footerTag = tags.full(),
    ) {
        if (many || alwaysList) {
            state.accounts.forEach { account ->
                val active = account.id == state.activeAccountId
                AccountRow(account, active, tags, onSwitch = { onSwitch(account) }, onSignOut = { onSignOut(account) })
                Hairline(inset = 60.dp)
            }
        }
        MenuRow(
            stringResource(R.string.account_add), icon = Icons.Outlined.Add, subtitle = if (!many) stringResource(R.string.account_add_subtitle) else null,
            tag = tags.add(), onClick = { if (!full) onAdd() }, modifier = if (full) Modifier.alpha(0.5f) else Modifier,
        )
    }
}

@Composable
private fun AccountRow(account: DeviceAccount, active: Boolean, tags: SwitcherTags, onSwitch: () -> Unit, onSignOut: () -> Unit) {
    val c = OpendeskTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).then(if (active) Modifier else Modifier.tap(onClick = onSwitch))
                .semantics { selected = active }.padding(start = 14.dp, top = 10.dp, bottom = 10.dp).testTag(if (active) tags.active() else tags.account(account.userId)),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Avatar(account.displayName, size = 34.dp, seed = account.userId)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(account.displayName, style = OdType.text(15f, if (active) FontWeight.SemiBold else FontWeight.Normal), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(accountDetail(account), style = OdType.footnote, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (active) Icon(Icons.Outlined.Check, contentDescription = stringResource(R.string.account_current), tint = c.fg, modifier = Modifier.size(18.dp))
        }
        if (!active) {
            Text(
                stringResource(R.string.account_sign_out), style = OdType.text(13.5f, FontWeight.Medium), color = c.fg3,
                modifier = Modifier.tap(onClick = onSignOut).padding(horizontal = 10.dp, vertical = 8.dp).testTag(tags.signOut(account.userId)),
            )
        }
    }
}

/**
 * Who you are here (`AccountProfileCard`): photo with a presence dot, name, address, the workspace and your role, and below a hairline
 * your availability, saved at once and shown to the team live. Tapping the top opens the profile.
 */
@Composable
fun AccountProfileCard(
    state: SessionState,
    availability: Availability?,
    onAvailability: (Availability) -> Unit,
    onOpenProfile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OpendeskTheme.colors
    val user = state.user
    val name = user?.displayName ?: state.activeAccount?.displayName.orEmpty()
    val email = user?.email ?: state.activeAccount?.email.orEmpty()
    var pending by remember(availability) { mutableStateOf<Availability?>(null) }
    val current = pending ?: availability ?: Availability.Online
    val dot by animateOdColor(if (current == Availability.Offline) c.fg4 else current.hue.solid, Feel.Snappy, "presence")
    Panel(modifier.testTag("account-profile-card")) {
        Row(
            Modifier.fillMaxWidth().tap(onClick = onOpenProfile).padding(16.dp).testTag("account-profile"),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box {
                Avatar(name, size = 58.dp, seed = user?.id ?: state.activeAccount?.userId ?: name)
                Box(Modifier.align(Alignment.BottomEnd).offset(1.dp, 1.dp).size(14.dp).clip(CircleShape).background(dot).border(2.5.dp, c.surface, CircleShape))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, style = OdType.text(18f, FontWeight.SemiBold, -0.3f / 18f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(email, style = OdType.text(14f), color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.workspace?.let { membership ->
                    Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TonePill(membership.workspace.name, Hue.Gray, Modifier.weight(1f, fill = false), mark = { Avatar(membership.workspace.name, size = 13.dp, seed = membership.workspace.id) })
                        TonePill(roleTitle(membership.role), membership.role.hue)
                    }
                }
            }
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = c.fg4, modifier = Modifier.size(16.dp))
        }
        Hairline()
        Box(Modifier.padding(horizontal = 16.dp, vertical = 7.dp)) {
            Segmented(
                listOf(
                    Segment(stringResource(R.string.account_availability_online), Availability.Online.hue, tag = "availability-online"),
                    Segment(stringResource(R.string.account_availability_away), Availability.Away.hue, tag = "availability-away"),
                    Segment(stringResource(R.string.account_availability_offline), Availability.Offline.hue, tag = "availability-offline"),
                ),
                Availability.entries.indexOf(current),
                { i -> val next = Availability.entries[i]; pending = next; onAvailability(next) },
            )
        }
    }
}

fun roleTitle(role: Role): String = role.name
