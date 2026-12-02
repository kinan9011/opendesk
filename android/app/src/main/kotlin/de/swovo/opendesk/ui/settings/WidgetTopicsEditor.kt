package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.spec.FieldValue
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The topics a visitor picks from before the first message (`widget/settings.go` `cleanTopics` 288: at most 8, a label of 2 to 40 characters, a team of this workspace or none). A row keeps the id the server
 * gave it and a new row has none (the server makes it); the list is sent whole. [teams] are `(id, name)` pairs; a team the list no longer has stays chosen so it can be changed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TopicsEditor(value: FieldValue, onChange: (FieldValue) -> Unit, teams: List<Pair<String, String>>, tag: String) {
    val colors = OpendeskTheme.colors
    val rows = (value as FieldValue.Records).items
    Text("Topics visitors pick first", style = MaterialTheme.typography.labelMedium, color = colors.fg3)
    Text("When there are topics, the widget asks what the visitor needs help with before the first message, and the pick routes the conversation.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    fun row(r: JsonObject, label: String = r.text("label"), team: String? = (r["team_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }) = buildJsonObject {
        r.text("id").takeIf { it.isNotEmpty() }?.let { put("id", it) }
        put("label", label); put("team_id", team?.let { JsonPrimitive(it) } ?: JsonNull)
    }
    for ((i, r) in rows.withIndex()) {
        val team = (r["team_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
        OdTextField("Topic ${i + 1}", r.text("label"), { v -> onChange(FieldValue.Records(rows.mapIndexed { k, x -> if (k == i) row(x, label = v.take(60)) else x })) }, FieldKind.Name, tag = "$tag-$i-label")
        if (teams.isNotEmpty() || team != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("No team", team == null, { onChange(FieldValue.Records(rows.mapIndexed { k, x -> if (k == i) row(x, team = null) else x })) }, tag = "$tag-$i-team-none")
            for ((id, name) in teams) Chip(name, team == id, { onChange(FieldValue.Records(rows.mapIndexed { k, x -> if (k == i) row(x, team = id) else x })) }, tag = "$tag-$i-team-$id")
            if (team != null && teams.none { it.first == team }) Text("The team of this topic is gone. Choose another or none.", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        }
        TextLink("Remove topic ${i + 1}", { onChange(FieldValue.Records(rows.filterIndexed { k, _ -> k != i })) }, tag = "$tag-$i-remove")
    }
    if (rows.size < 8) SecondaryButton("Add a topic", { onChange(FieldValue.Records(rows + buildJsonObject { put("label", ""); put("team_id", JsonNull) })) }, tag = "$tag-add")
    Text("${rows.size} of 8 topics", style = MaterialTheme.typography.bodySmall, color = colors.fg3)
}
