package de.swovo.opendesk.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldLayout
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.Pane
import de.swovo.opendesk.ui.theme.Radius

/**
 * The navigation a window gets, from its width class: the bottom bar on a phone (compact,
 * under 600 dp), a rail on a small tablet or an unfolded phone (medium, 600 to 839 dp), and a
 * permanent drawer beside the content on a large tablet (expanded, 840 dp and up). This is the
 * web shell's `md:` split (`web/src/app/AppLayout.tsx`) with the rail in between.
 */
fun navLayoutFor(windowSizeClass: WindowSizeClass): NavigationSuiteType = when {
    windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND) -> NavigationSuiteType.NavigationDrawer
    windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> NavigationSuiteType.NavigationRail
    else -> NavigationSuiteType.NavigationBar
}

/** The sections a layout shows: the phone's tabs (ending in More) in the bar, every section but More otherwise. */
fun sectionsFor(layout: NavigationSuiteType, hidden: Set<Section> = emptySet()): List<Section> =
    (if (layout == NavigationSuiteType.NavigationBar) Section.entries.filter { it.compact } else Section.entries.filter { !it.phoneOnly }).filter { it !in hidden }

/** Tags of the navigation component per layout, for tests and accessibility services. */
fun navTagFor(layout: NavigationSuiteType): String = when (layout) {
    NavigationSuiteType.NavigationDrawer -> "nav-drawer"
    NavigationSuiteType.NavigationRail -> "nav-rail"
    else -> "nav-bar"
}

/**
 * The adaptive shell: navigation chosen by [navLayoutFor], the selected section on a panel
 * that sits inset in the grey frame beside a rail or drawer (the web's layered surfaces).
 * The selection is saved, so rotation, folding and split screen keep it.
 */
@Composable
fun AppShell(
    modifier: Modifier = Modifier,
    windowSizeClass: WindowSizeClass = currentWindowAdaptiveInfo().windowSizeClass,
    requestedSection: Section? = null,
    onSectionRequestHandled: () -> Unit = {},
    /** Sections the workspace does not offer (Mail without Collab). */
    hidden: Set<Section> = emptySet(),
    /** A pane beside the content on an expanded window (Ollie); ignored on narrower ones, where the owner shows a sheet. */
    endPane: (@Composable () -> Unit)? = null,
    sectionContent: @Composable (Section) -> Unit = { SectionPlaceholder(it) },
) {
    var selected by rememberSaveable { mutableStateOf(Section.Inbox) }
    // A section the window hides (the demo's unfinished ones, Mail without Collab) is never opened by a link, a key or a push: the request is used up.
    androidx.compose.runtime.LaunchedEffect(requestedSection) { if (requestedSection != null) { if (requestedSection !in hidden) selected = requestedSection; onSectionRequestHandled() } }
    val layout = navLayoutFor(windowSizeClass)
    val phone = layout == NavigationSuiteType.NavigationBar
    // More exists only on a phone: a window that grows into a rail or drawer (unfolding) shows the inbox instead of an empty slot.
    val shown = if (selected.phoneOnly && !phone) Section.Inbox else selected
    // A section the bar has no tab for was opened from More: Back goes there.
    androidx.activity.compose.BackHandler(enabled = phone && !shown.compact) { selected = Section.More }
    val colors = OpendeskTheme.colors
    val chrome = colors.chrome
    Surface(modifier = modifier.fillMaxSize(), color = chrome, contentColor = colors.fg) {
        NavigationSuiteScaffoldLayout(
            navigationSuite = {
                NavigationSuite(
                    navigationSuiteType = layout,
                    modifier = Modifier
                        .testTag(navTagFor(layout))
                        .then(if (layout == NavigationSuiteType.NavigationDrawer) Modifier.width(Pane.Nav) else Modifier),
                    colors = NavigationSuiteDefaults.colors(
                        navigationBarContainerColor = chrome,
                        navigationRailContainerColor = chrome,
                        navigationDrawerContainerColor = chrome,
                    ),
                ) {
                    var lastGroup: SectionGroup? = null
                    for (section in sectionsFor(layout, hidden)) {
                        if (layout == NavigationSuiteType.NavigationDrawer && section.group != lastGroup && section.group == SectionGroup.Workspace) {
                            Text(
                                text = stringResource(R.string.nav_workspace),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.fg3,
                                modifier = Modifier.padding(start = 28.dp, top = 16.dp, bottom = 4.dp),
                            )
                        }
                        lastGroup = section.group
                        NavigationSuiteItem(
                            selected = section == (if (phone) shown.phoneTab else shown),
                            onClick = { selected = section },
                            icon = { Icon(section.icon, contentDescription = null) },
                            label = { Text(stringResource(section.label)) },
                            navigationSuiteType = layout,
                            modifier = Modifier.testTag("nav-item-${section.name}"),
                        )
                    }
                }
            },
            layoutType = layout,
        ) {
            // A phone's content runs edge to edge; beside a rail or drawer it is a white panel
            // inset in the frame.
            // Edge to edge: the system bars draw over the window, so the shell keeps content out of them. On a phone the
            // panel itself runs under the status bar (it takes the panel's colour) and its content starts below it; beside
            // a rail or drawer the inset frame is moved down by the status bar and cutout instead.
            val inset = layout != NavigationSuiteType.NavigationBar
            val safeTop = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            Row(
                Modifier.fillMaxSize().then(if (inset) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)).padding(end = 8.dp, top = 8.dp, bottom = 8.dp) else Modifier),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    modifier = Modifier.weight(1f).fillMaxSize().testTag("panel"),
                    color = colors.surface,
                    shape = if (inset) RoundedCornerShape(Radius.Panel) else RoundedCornerShape(0.dp),
                    border = if (inset) androidx.compose.foundation.BorderStroke(1.dp, colors.line) else null,
                ) {
                    Box(Modifier.fillMaxSize().then(if (inset) Modifier else Modifier.windowInsetsPadding(safeTop))) {
                        if (shown == Section.More) MoreScreen(hidden, onOpen = { selected = it }) else sectionContent(shown)
                    }
                }
                if (endPane != null && layout == NavigationSuiteType.NavigationDrawer) Surface(
                    modifier = Modifier.width(360.dp).fillMaxSize().testTag("end-pane"), color = colors.surface, shape = RoundedCornerShape(Radius.Panel),
                    border = androidx.compose.foundation.BorderStroke(1.dp, colors.line),
                ) { endPane() }
            }
        }
    }
}

/** Until a section's screens arrive, its panel says so in the app's empty-state voice. */
@Composable
internal fun SectionPlaceholder(section: Section) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(section.label), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.placeholder_body),
            style = MaterialTheme.typography.bodyMedium,
            color = OpendeskTheme.colors.fg3,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
