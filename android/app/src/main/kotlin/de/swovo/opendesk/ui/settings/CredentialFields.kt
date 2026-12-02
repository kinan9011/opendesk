package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.Composable
import de.swovo.opendesk.core.settings.CredentialSpec
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField

/**
 * One box per credential a provider asks for, as the server described them. A secret one is a password box; none is ever filled from a record (the server never returns one), none is
 * saved with the screen, and the form that owns [values] is keyed by its store, so what is typed in one workspace never reaches another. [skip] leaves out the fields the server keeps.
 */
@Composable
fun CredentialFields(specs: List<CredentialSpec>, values: MutableMap<String, String>, tag: String, skip: (CredentialSpec) -> Boolean = { false }) {
    for (spec in specs) {
        if (skip(spec)) continue
        OdTextField(spec.label, values[spec.name].orEmpty(), { values[spec.name] = it }, if (spec.secret) FieldKind.Password else FieldKind.Name, tag = "$tag-${spec.name}")
    }
}
