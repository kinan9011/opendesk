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
import de.swovo.opendesk.ui.theme.Edge
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdVisible
import de.swovo.opendesk.ui.theme.glassSource
import dev.chrisbanes.haze.rememberHazeState
import de.swovo.opendesk.ui.components.LocalOpenScope
import de.swovo.opendesk.ui.components.LocalShellInset
import de.swovo.opendesk.ui.components.LocalTabBarHider
import de.swovo.opendesk.ui.components.LocalTabBarInset
import de.swovo.opendesk.ui.components.PanelSurface
import de.swovo.opendesk.ui.components.TabBarHider
import de.swovo.opendesk.ui.components.LocalToaster
import de.swovo.opendesk.ui.components.ToastHost
import de.swovo.opendesk.ui.components.Toaster
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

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

/** The sections a layout shows: the phone's three tabs in the bar, every section otherwise. */
fun sectionsFor(layout: NavigationSuiteType, hidden: Set<Section> = emptySet()): List<Section> =
    (if (layout == NavigationSuiteType.NavigationBar) Section.entries.filter { it.compact } else Section.entries).filter { it !in hidden }

/** Tags of the navigation component per layout, for tests and accessibility services. */
fun navTagFor(layout: NavigationSuiteType): String = when (layout) {
    NavigationSuiteType.NavigationDrawer -> "nav-drawer"
    NavigationSuiteType.NavigationRail -> "nav-rail"
    else -> "nav-bar"
}

/** The height the floating tab bar takes at the bottom of a phone, past the system's navigation bar: the capsule (60), its gap below (4) and a little air above (8). */
private val BarHeight = 72.dp

/**
 * The adaptive shell: on a phone the iPhone's layers (a grey frame, the screen's white panel running under a floating glass tab
 * bar with Ollie's button beside it); on a tablet a rail or a permanent drawer beside the content, the selected section on a
 * panel inset in the frame. The selection is saved, so rotation, folding and split screen keep it.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    /** Counts on tabs (the unread notifications). */
    badges: Map<Section, Int> = emptyMap(),
    /** What a long press on a phone tab does (the Account tab opens the account switcher). */
    onTabLongPress: Map<Section, () -> Unit> = emptyMap(),
    /** Ollie's round button: beside the tab bar on a phone, at the corner of the window otherwise. */
    accessory: (@Composable () -> Unit)? = null,
    /** What the scope sheet adds above the areas (the inbox's folders and views). */
    scopeExtra: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
    sectionContent: @Composable (Section) -> Unit = { SectionPlaceholder(it) },
) {
    var selected by rememberSaveable { mutableStateOf(Section.Inbox) }
    // A section the window hides (the demo's unfinished ones, Mail without Collab) is never opened by a link, a key or a push: the request is used up.
    androidx.compose.runtime.LaunchedEffect(requestedSection) { if (requestedSection != null) { if (requestedSection !in hidden) selected = requestedSection; onSectionRequestHandled() } }
    val layout = navLayoutFor(windowSizeClass)
    val phone = layout == NavigationSuiteType.NavigationBar
    // A section the bar has no tab for was opened from the scope sheet: Back goes to the inbox.
    androidx.activity.compose.BackHandler(enabled = phone && !selected.compact) { selected = Section.Inbox }
    val colors = OpendeskTheme.colors
    val chrome = colors.chrome
    var scopeOpen by remember { mutableStateOf(false) }
    val hider = remember { TabBarHider() }
    val toaster = remember { Toaster() }
    Surface(modifier = modifier.fillMaxSize(), color = chrome, contentColor = colors.fg) {
      CompositionLocalProvider(LocalToaster provides toaster) {
        Box(Modifier.fillMaxSize()) {
        if (phone) {
            val haze = rememberHazeState()
            val keyboard = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val barVisible = !hider.hidden && !keyboard
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val inset = if (barVisible) BarHeight + navBottom else navBottom
            CompositionLocalProvider(LocalTabBarHider provides hider, LocalTabBarInset provides inset, LocalOpenScope provides { scopeOpen = true }) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().glassSource(haze)) {
                        if (selected.ownsChrome) sectionContent(selected)
                        else LegacyFrame(inset) { sectionContent(selected) }
                    }
                    OdVisible(barVisible, Modifier.align(Alignment.BottomCenter).padding(bottom = navBottom + 4.dp), from = Edge.Bottom) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            OdTabBar(sectionsFor(layout, hidden), selected.phoneTab, onSelect = { selected = it }, badges = badges, haze = haze, onLongPress = onTabLongPress)
                            accessory?.invoke()
                        }
                    }
                }
            }
            if (scopeOpen) {
                val close = { scopeOpen = false }
                ScopeSheet(Section.entries.filter { it != Section.Notifications && it != Section.Settings && it !in hidden }, onOpen = { selected = it; close() }, onDismiss = close, extra = scopeExtra?.let { extra -> { extra(close) } })
            }
        } else {
            NavigationSuiteScaffoldLayout(
                navigationSuite = {
                    NavigationSuite(
                        navigationSuiteType = layout,
                        modifier = Modifier
                            .testTag(navTagFor(layout))
                            .then(if (layout == NavigationSuiteType.NavigationDrawer) Modifier.width(Pane.Nav) else Modifier),
                        colors = NavigationSuiteDefaults.colors(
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
                                selected = section == selected,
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
                // Beside a rail or drawer the content is a white panel inset in the frame, moved down by the status bar and cutout.
                Row(
                    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)).padding(end = 8.dp, top = 8.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        modifier = Modifier.weight(1f).fillMaxSize().testTag("panel"),
                        color = colors.surface,
                        shape = RoundedCornerShape(OdRadius.Card),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.line),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            CompositionLocalProvider(LocalShellInset provides true) { sectionContent(selected) }
                            if (accessory != null) Box(Modifier.align(Alignment.BottomEnd).padding(24.dp)) { accessory() }
                        }
                    }
                    if (endPane != null && layout == NavigationSuiteType.NavigationDrawer) Surface(
                        modifier = Modifier.width(360.dp).fillMaxSize().testTag("end-pane"), color = colors.surface, shape = RoundedCornerShape(OdRadius.Card),
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.line),
                    ) { endPane() }
                }
            }
        }
        ToastHost(toaster)
        }
      }
    }
}

/** A phone section that has not been given the iPhone's layers yet: the shell sets it on the white panel under a grey status bar, clear of the tab bar. */
@Composable
private fun LegacyFrame(inset: Dp, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(OpendeskTheme.colors.chrome).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        PanelSurface(Modifier.weight(1f)) { Box(Modifier.fillMaxSize().padding(bottom = inset)) { content() } }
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
