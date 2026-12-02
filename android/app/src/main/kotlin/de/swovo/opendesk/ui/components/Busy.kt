package de.swovo.opendesk.ui.components

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.theme.LocalReduceMotion
import de.swovo.opendesk.ui.theme.OpendeskTheme

/**
 * The one busy mark: named ("Loading") and announced politely, and a still ring instead of a spinning one when the system
 * asks for no motion. A screen never draws its own indeterminate indicator (`ReducedMotionTest`).
 */
@Composable
fun Busy(modifier: Modifier = Modifier, color: Color = OpendeskTheme.colors.fg3) {
    val label = stringResource(R.string.busy_loading)
    val named = modifier.semantics { contentDescription = label; liveRegion = LiveRegionMode.Polite }
    // A still ring is a picture of waiting, so it is announced as waiting with no figure; a determinate ring would be read as "65 percent".
    if (LocalReduceMotion.current) CircularProgressIndicator(progress = { 0.65f }, modifier = named.semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }, color = color)
    else CircularProgressIndicator(modifier = named, color = color)
}
