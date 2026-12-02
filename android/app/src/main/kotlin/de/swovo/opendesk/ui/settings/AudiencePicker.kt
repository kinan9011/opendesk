package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.stores.settings.PeopleChoices
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * People and teams as chips the person turns on and off (the audience of a share). The lists come from the page's own store ([choices]); a list that could not be read is an error line and offers nothing,
 * never "no people". Rows are keyed by id; a person or team already chosen that the list no longer has stays on, so it can be turned off. [exclude] is a person who is never offered (the signed-in one).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudiencePicker(
    choices: PeopleChoices, userIds: Set<String>, teamIds: Set<String>, onUsers: (Set<String>) -> Unit, onTeams: (Set<String>) -> Unit,
    modifier: Modifier = Modifier, exclude: String? = null, tag: String = "audience", known: Map<String, String> = emptyMap(), people: Boolean = true, teams: Boolean = true,
) {
    val colors = OpendeskTheme.colors
    if (!choices.loaded) { Text("Loading people and teams.", style = MaterialTheme.typography.bodySmall, color = colors.fg3, modifier = modifier); return }
    if (teams) {
        choices.teamsError?.let { ErrorText("The teams couldn't be loaded. $it") }
        if (choices.teamsError == null) {
            Text("Teams", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
                for (t in choices.teams) Chip(t.name.ifEmpty { "Team" }, t.id in teamIds, { onTeams(if (t.id in teamIds) teamIds - t.id else teamIds + t.id) }, tag = "$tag-team-${t.id}")
                for (id in teamIds.filter { id -> choices.teams.none { it.id == id } }) Chip(known[id] ?: "A team that is gone", id in teamIds, { onTeams(teamIds - id) }, tag = "$tag-team-$id")
            }
            if (choices.teams.isEmpty() && teamIds.isEmpty()) Text("This workspace has no teams.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        }
    }
    if (people) {
        choices.peopleError?.let { ErrorText("The people couldn't be loaded. $it") }
        if (choices.peopleError == null) {
            Text("People", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier) {
                for (p in choices.people.filter { it.id != exclude }) Chip(p.name.ifEmpty { p.email }, p.id in userIds, { onUsers(if (p.id in userIds) userIds - p.id else userIds + p.id) }, tag = "$tag-user-${p.id}")
                for (id in userIds.filter { id -> choices.people.none { it.id == id } }) Chip(known[id] ?: "Someone who left", id in userIds, { onUsers(userIds - id) }, tag = "$tag-user-$id")
            }
        }
    }
}
