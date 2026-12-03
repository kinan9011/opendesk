package de.swovo.opendesk.ui.auth

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R

/**
 * A sign-in provider's own logo, drawn where the iPhone draws one (`ProviderGlyph`): Google's mark at 17 dp and Microsoft's four
 * squares at 14 dp. Null for a provider with no logo here: the button then shows its symbol or nothing.
 */
fun providerLogo(id: String): (@Composable () -> Unit)? = when (id) {
    "google" -> { { Image(painterResource(R.drawable.ic_provider_google), contentDescription = null, modifier = Modifier.size(17.dp)) } }
    "microsoft" -> { { MicrosoftMark() } }
    else -> null
}

private val MicrosoftSquares = listOf(Color(0xFFF25022) to Color(0xFF7FBA00), Color(0xFF00A4EF) to Color(0xFFFFB900))

@Composable
private fun MicrosoftMark() {
    Column(Modifier.size(14.dp), Arrangement.spacedBy(1.5.dp)) {
        for ((left, right) in MicrosoftSquares) {
            Row(horizontalArrangement = Arrangement.spacedBy(1.5.dp)) {
                Box(Modifier.size(6.25.dp).background(left))
                Box(Modifier.size(6.25.dp).background(right))
            }
        }
    }
}
