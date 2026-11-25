package de.swovo.opendesk.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass

/**
 * A list and the thing it opened in one adaptive scaffold (the inbox's pattern, shared by mail and contacts): on a phone the detail
 * takes the list's place and Back returns to it, on a tablet they sit side by side. The open id, a plain id and nothing else,
 * survives rotation and folding; the stores live in the app container.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ListDetailHost(
    selected: String?,
    onSelected: (String?) -> Unit,
    listWidthDp: Float,
    modifier: Modifier = Modifier,
    adaptiveInfo: WindowAdaptiveInfo = currentWindowAdaptiveInfo(),
    empty: @Composable () -> Unit,
    list: @Composable (open: (String) -> Unit) -> Unit,
    detail: @Composable (id: String, compact: Boolean, close: () -> Unit) -> Unit,
) {
    val compact = !adaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    var openId by rememberSaveable { mutableStateOf(selected) }
    var applied by androidx.compose.runtime.remember { mutableStateOf(selected) }
    // The owner's id wins when it changes, null included (Escape, a conversation that is gone): the screen follows it.
    if (selected != applied) { applied = selected; openId = selected }
    // After a restore the host still has the open id and the owner's plain state is empty: the owner hears it again.
    androidx.compose.runtime.LaunchedEffect(Unit) { if (selected == null && openId != null) onSelected(openId) }
    fun open(id: String?) { openId = id; onSelected(id) }
    val directive = calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth(adaptiveInfo)
    val value = calculateThreePaneScaffoldValue(
        directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(),
        openId?.let { ThreePaneScaffoldDestinationItem(ListDetailPaneScaffoldRole.Detail, it) } ?: ThreePaneScaffoldDestinationItem<String>(ListDetailPaneScaffoldRole.List),
    )
    BackHandler(enabled = openId != null && compact) { open(null) }
    ListDetailPaneScaffold(
        directive = directive, value = value, modifier = modifier.fillMaxSize(),
        listPane = { AnimatedPane(Modifier.preferredWidth(listWidthDp.dp)) { list { open(it) } } },
        detailPane = { AnimatedPane { val id = openId; if (id == null) empty() else detail(id, compact) { open(null) } } },
    )
}
