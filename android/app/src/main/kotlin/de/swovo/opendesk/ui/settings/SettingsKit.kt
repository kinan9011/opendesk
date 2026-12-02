package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.components.SelectBox
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** A settings page: a title (with Back on a phone), then its content in a column that stays readable on a wide pane. */
@Composable
fun SettingsPageScaffold(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().testTag("settings-page"), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onBack != null) TextLink("Back", onBack, tag = "settings-back")
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() }.testTag("settings-title"))
            }
            content()
        }
    }
}

/** A titled group of rows, with a line of explanation under it. */
@Composable
fun SettingsSection(title: String?, modifier: Modifier = Modifier, footer: String? = null, content: @Composable () -> Unit) {
    val colors = OpendeskTheme.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.labelMedium, color = colors.fg3)
        content()
        if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    }
}

/** A row that opens something, or only informs when [onClick] is null. */
@Composable
fun SettingsRow(title: String, modifier: Modifier = Modifier, subtitle: String? = null, trailing: String? = null, tag: String? = null, onClick: (() -> Unit)? = null) {
    val colors = OpendeskTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = 8.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.fg3)
        }
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.bodySmall, color = colors.fg3)
    }
}

/** A switch row built from the app's own tick box (never a native checkbox or switch). A disabled one is a read-only row. */
@Composable
fun ToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, enabled: Boolean = true, tag: String? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
        }
        SelectBox(checked, { if (enabled) onChange(it) }, title, tag = tag)
    }
}

/** What a person with a read-only role sees where controls would be. */
@Composable
fun ReadOnlyNote(text: String = "You can read this page. Changing it is for admins.", modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = modifier.testTag("read-only-note"))
}

/** The fixed line for a refusal (a `403`); the server's text is never shown for one. */
@Composable
fun RefusedNote(modifier: Modifier = Modifier, text: String = RefusalText.Write) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.dangerFg, modifier = modifier.testTag("refused-note"))
}

/** Opens another settings page by its menu id (a link inside a page, such as Behaviour's "Email answers"); provided by the settings screen, a no-op where there is none. */
val LocalOpenSettingsPage = androidx.compose.runtime.staticCompositionLocalOf<(String) -> Unit> { {} }
