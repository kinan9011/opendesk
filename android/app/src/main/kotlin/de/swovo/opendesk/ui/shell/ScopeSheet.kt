package de.swovo.opendesk.ui.shell

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.MenuGroup
import de.swovo.opendesk.ui.components.MenuItems
import de.swovo.opendesk.ui.components.MenuRow
import de.swovo.opendesk.ui.components.OdSheet
import de.swovo.opendesk.ui.components.SheetHeader

/**
 * What a header's ☰ opens on a phone (the iPhone's scope sheet): the areas of the workspace the tab bar has no tab for, and
 * above them whatever the open screen adds ([extra]: the inbox's folders, views and team inboxes). A row opens its area in the
 * shell and closes the sheet.
 */
@Composable
fun ScopeSheet(areas: List<Section>, onOpen: (Section) -> Unit, onDismiss: () -> Unit, extra: (@Composable ColumnScope.() -> Unit)? = null) {
    OdSheet(onDismiss) {
        SheetHeader(stringResource(R.string.nav_workspace), onClose = onDismiss)
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
            extra?.invoke(this)
            MenuGroup(null) {
                MenuItems(areas) { s -> MenuRow(stringResource(s.label), icon = s.icon, chevron = true, tag = "scope-${s.name}", onClick = { onOpen(s) }) }
            }
        }
    }
}
