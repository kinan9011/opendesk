package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.agent.PeerPerson
import de.swovo.opendesk.core.settings.agent.PeerRules
import de.swovo.opendesk.core.settings.agent.PeerSettings
import de.swovo.opendesk.core.settings.agent.PeerTeam
import de.swovo.opendesk.core.stores.settings.SettingsText
import de.swovo.opendesk.core.stores.settings.agent.PeerState
import de.swovo.opendesk.core.stores.settings.agent.PeerText
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.OdTextArea
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Busy
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.EmptyState
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** What the agent-to-agent page does: every change goes to the store's draft; [save] sends it whole. [openPage] opens another settings page (offered only when the id is in [menu]). */
class PeerActions(
    val edit: ((PeerSettings) -> PeerSettings) -> Unit, val setAccountMode: (String, String) -> Unit, val discard: () -> Unit, val save: suspend () -> String?,
    val retry: () -> Unit, val loadPeople: () -> Unit, val moreAsks: () -> Unit, val menu: Set<String>, val openPage: (String) -> Unit, val isAdmin: Boolean, val selfId: String,
)

private const val SUGGESTION = "Share dates, decisions and next steps. Never share prices, contracts, personal matters or anything marked confidential."

/**
 * Your settings, agent-to-agent: whether teammates' agents may ask yours about your own mail, who may, which of your accounts it draws on and how, and the rules it follows. The page tells four states apart:
 * the read failed, Mail is off, the workspace has not allowed it, and the settings. Edits are a draft; Save sends the whole settings. What teammates asked, and what it answered, is plain text in memory only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PeerPage(state: PeerState, canWrite: Boolean, actions: PeerActions, formKey: Any, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val colors = OpendeskTheme.colors
    val scope = rememberCoroutineScope()
    var picking by remember(formKey) { mutableStateOf(false) }
    EscapeCloses(picking) { picking = false }
    SettingsPageScaffold("Agent-to-agent", modifier, onBack) {
        Text("Let teammates' agents ask yours about your mail when they need something only you can see. They get an answer, never your mail.", style = MaterialTheme.typography.bodyMedium, color = colors.fg3)
        val draft = state.draft
        when {
            !state.loaded -> Busy(Modifier.testTag("peer-loading"))
            state.error != null -> { ErrorText(state.error); TextLink("Try again", actions.retry, tag = "peer-retry") }
            state.mailOff -> EmptyState("Mail isn't on", PeerText.COLLAB_OFF)
            draft == null -> ErrorText("This couldn't be loaded.")
            !draft.available -> EmptyState("Your workspace has not turned this on", if (actions.isAdmin) PeerText.ADMIN_OFF else PeerText.MEMBER_OFF, action = {
                if (actions.isAdmin && SettingsPage.Ai.id in actions.menu) ActionChip("Open AI settings", { actions.openPage(SettingsPage.Ai.id) }, tag = "peer-open-ai")
            })
            else -> Ready(state, draft, canWrite, actions, picking, { picking = it }, scope)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ready(state: PeerState, draft: PeerSettings, canWrite: Boolean, actions: PeerActions, picking: Boolean, setPicking: (Boolean) -> Unit, scope: kotlinx.coroutines.CoroutineScope) {
    val colors = OpendeskTheme.colors
    if (!canWrite) ReadOnlyNote("You can see these settings. Changing them isn't allowed for you.")
    val on = canWrite && !state.saving
    ToggleRow("Let teammates' agents ask mine", draft.enabled, { v -> if (on) actions.edit { it.copy(enabled = v) } }, subtitle = "Your agent answers from your own mail accounts, following your rules.", enabled = on, tag = "peer-enabled")
    SettingsSection("People", footer = "Who may ask your agent. Changes apply to the next question.") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Everyone", draft.shareWith == "everyone", { if (on) actions.edit { it.copy(shareWith = "everyone") } }, tag = "peer-share-everyone")
            Chip("Chosen people and teams", draft.shareWith == "chosen", { if (on) actions.edit { it.copy(shareWith = "chosen") } }, tag = "peer-share-chosen")
        }
        if (draft.shareWith == "chosen") {
            if (draft.users.isEmpty() && draft.teams.isEmpty()) Text("No one yet. Only you can ask.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
            for (t in draft.teams) SettingsRow(t.name.ifEmpty { "Team" }, subtitle = "Team", tag = "peer-team-${t.id}")
            for (u in draft.users) SettingsRow(u.name.ifEmpty { u.email }, subtitle = u.email.takeIf { it != u.name }, tag = "peer-user-${u.id}")
            if (on) TextLink(if (picking) "Done choosing" else "Choose people and teams", { setPicking(!picking); if (!picking) actions.loadPeople() }, tag = "peer-pick")
            if (picking && on) AudiencePicker(
                state.people, draft.users.map { it.id }.toSet(), draft.teams.map { it.id }.toSet(),
                { ids -> actions.edit { s -> s.copy(users = ids.map { id -> s.users.firstOrNull { it.id == id } ?: state.people.people.firstOrNull { it.id == id }?.let { PeerPerson(id, it.name, it.email) } ?: PeerPerson(id, "", "") }) } },
                { ids -> actions.edit { s -> s.copy(teams = ids.map { id -> s.teams.firstOrNull { it.id == id } ?: PeerTeam(id, state.people.teams.firstOrNull { it.id == id }?.name.orEmpty()) }) } },
                exclude = actions.selfId, tag = "peer-aud", known = (draft.users.associate { it.id to it.name.ifEmpty { it.email } } + draft.teams.associate { it.id to it.name }),
            )
        }
    }
    SettingsSection("Accounts", footer = "Which of your own mail accounts your agent may draw on. Mail others share with you is never used.") {
        if (draft.accounts.isEmpty()) Text("You have no mail accounts of your own. Connect one in Mail accounts, then choose here what it may share.", style = MaterialTheme.typography.bodyMedium, color = colors.fg3)
        else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("All accounts", draft.allAccounts, { if (on) actions.edit { it.copy(allAccounts = true) } }, tag = "peer-scope-all")
                Chip("Chosen accounts", !draft.allAccounts, { if (on) actions.edit { it.copy(allAccounts = false) } }, tag = "peer-scope-chosen")
            }
            for (a in draft.accounts) {
                SettingsRow(a.name.ifEmpty { a.email }, subtitle = a.email.takeIf { it != a.name }, trailing = PeerRules.modeTitle(a.mode), tag = "peer-account-${a.id}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (m in PeerRules.MODES) Chip(PeerRules.modeTitle(m), a.mode == m, { if (on) actions.setAccountMode(a.id, m) }, tag = "peer-account-${a.id}-$m") }
            }
            if (draft.allAccounts) {
                Text("New accounts start with", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (m in PeerRules.MODES) Chip(PeerRules.modeTitle(m), draft.defaultMode == m, { if (on) actions.edit { it.copy(defaultMode = m) } }, tag = "peer-default-$m") }
            }
            Text("Can be quoted lets it quote your mail. Summaries only answers in its own words. Nothing leaves an account out.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        }
    }
    SettingsSection("Sharing rules", footer = "Your agent follows these when it answers. It also uses common sense and keeps private matters private.") {
        OdTextArea("Rules", draft.rules, { v -> if (on) actions.edit { it.copy(rules = v) } }, tag = "peer-rules", minLines = 3, enabled = on)
        val chars = draft.rules.codePointCount(0, draft.rules.length)
        if (chars > PeerRules.MAX_RULES * 3 / 4) Text("$chars of ${PeerRules.MAX_RULES}", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = Modifier.testTag("peer-rules-count"))
        if (on && draft.rules.trim() != SUGGESTION) TextLink("Use a suggestion", { actions.edit { it.copy(rules = SUGGESTION) } }, tag = "peer-suggest")
    }
    if (state.changedElsewhere && state.dirty) Text("These settings changed somewhere else while you were editing. Saving replaces them with yours; Discard changes shows what is stored.", style = MaterialTheme.typography.bodySmall, color = colors.dangerFg, modifier = Modifier.testTag("peer-elsewhere"))
    state.saveError?.let { ErrorText(it) }
    if (canWrite && state.dirty) {
        PrimaryButton("Save", { scope.launch { actions.save() } }, busy = state.saving, tag = "peer-save")
        SecondaryButton("Discard changes", actions.discard, tag = "peer-discard")
    }
    SettingsSection("Recent asks", footer = "Questions teammates asked your agent, and what it answered. Kept for 90 days.") {
        when {
            state.asksError != null && state.asks.isEmpty() -> { ErrorText(state.asksError); TextLink("Try again", actions.retry, tag = "peer-asks-retry") }
            !state.asksLoaded -> Busy(Modifier.testTag("peer-asks-loading"))
            state.asks.isEmpty() -> Text("No one has asked yet. When a teammate's agent asks yours, the question and the answer show up here.", style = MaterialTheme.typography.bodyMedium, color = colors.fg3, modifier = Modifier.testTag("peer-asks-empty"))
            else -> {
                for (ask in state.asks) {
                    SettingsRow("${ask.asker} · ${ask.resultTitle}", subtitle = ask.question, tag = "peer-ask-${ask.id}")
                    if (ask.answer.isNotEmpty()) Text(ask.answer, style = MaterialTheme.typography.bodySmall, color = colors.fg3, maxLines = 4)
                }
                state.asksError?.let { ErrorText(it) }
                if (state.asksMore) TextLink("Show more", actions.moreAsks, tag = "peer-asks-more")
            }
        }
    }
}
