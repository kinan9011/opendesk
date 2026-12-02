package de.swovo.opendesk.ui.wiki

import androidx.compose.ui.text.font.FontWeight
import de.swovo.opendesk.ui.components.Hairline
import de.swovo.opendesk.ui.components.Notice
import de.swovo.opendesk.ui.components.Panel
import de.swovo.opendesk.ui.components.SectionLabel
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.components.tap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.DbRow
import de.swovo.opendesk.core.model.DbValues
import de.swovo.opendesk.core.model.WikiDatabase
import de.swovo.opendesk.core.stores.WikiDatabaseState
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** A database as a list: each row (a view's filters and sorts are not applied: the list shows every row, so no view picker is offered) with its title and the first few values it holds. Values are the page's own, shown as text. */
@Composable
fun DatabaseRowsContent(
    database: WikiDatabase, state: WikiDatabaseState, people: Map<String, String>, onOpenRow: (String) -> Unit, modifier: Modifier = Modifier,
    rows: List<DbRow> = state.rows, onNewRow: (() -> Unit)? = null,
) {
    val c = OpendeskTheme.colors
    Column(modifier.fillMaxWidth().testTag("wiki-database"), Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.wiki_database_rows))
        onNewRow?.let { ActionChip(stringResource(R.string.wiki_row_new), it, tag = "wiki-new-row") }
        if (rows.isEmpty() && !state.loading) Notice(stringResource(R.string.wiki_database_empty), Modifier.testTag("wiki-database-empty"))
        if (rows.isNotEmpty()) Panel {
            rows.forEachIndexed { i, row ->
                if (i > 0) Hairline(inset = 14.dp)
                Column(Modifier.fillMaxWidth().tap { onOpenRow(row.id) }.padding(horizontal = 14.dp, vertical = 10.dp).testTag("wiki-row-item-${row.id}"), Arrangement.spacedBy(2.dp)) {
                    Text(row.displayTitle, style = OdType.text(15f, FontWeight.SemiBold, -0.01f), color = c.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val chips = database.properties.filter { it.type != "title" }.mapNotNull { p -> DbValues.text(p, row.props[p.id], people)?.let { "${p.name}: $it" } }.take(3)
                    if (chips.isNotEmpty()) Text(chips.joinToString("  ·  "), style = OdType.footnote, color = c.fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        state.error?.let { Text(it, color = c.dangerFg, style = OdType.footnote) }
    }
}
