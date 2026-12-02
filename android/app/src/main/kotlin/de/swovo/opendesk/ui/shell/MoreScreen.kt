package de.swovo.opendesk.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuItems
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.PageHeader

/** The sections a phone's bar has no tab for, in the order of the drawer's groups. */
val MoreWorkspaceSections = listOf(Section.Spaces, Section.KnowledgeBase, Section.Wiki, Section.Reports)

/**
 * The phone's last tab: the workspace pages the bar has no room for, then settings. Each row opens its section in the
 * shell (the bar keeps More lit), and Back from there returns here.
 */
@Composable
fun MoreScreen(hidden: Set<Section>, onOpen: (Section) -> Unit, modifier: Modifier = Modifier) {
    val workspace = MoreWorkspaceSections.filter { it !in hidden }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("more-screen"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PageHeader(stringResource(R.string.nav_more))
        if (workspace.isNotEmpty()) MenuGroup(stringResource(R.string.nav_workspace)) {
            MenuItems(workspace) { s -> MenuRow(stringResource(s.label), icon = s.icon, chevron = true, tag = "more-${s.name}", onClick = { onOpen(s) }) }
        }
        if (Section.Settings !in hidden) MenuGroup(stringResource(R.string.more_account)) {
            MenuRow(stringResource(Section.Settings.label), icon = Section.Settings.icon, chevron = true, tag = "more-${Section.Settings.name}", onClick = { onOpen(Section.Settings) })
        }
    }
}
