package de.swovo.opendesk.ui.shell

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.ui.graphics.vector.ImageVector
import de.swovo.opendesk.R

/** Where a section sits in the sidebar: the web's `Sidebar` groups (`web/src/app/Sidebar.tsx`). */
enum class SectionGroup { Main, Workspace }

/**
 * The app's sections, in the order and groups of the web sidebar (Inbox and notifications,
 * then the workspace pages, then settings). [compact] marks the ones the phone's bottom bar
 * carries, the iPhone's tabs (`ios/Opendesk/App/MainTabView.swift`); the rest are reached from
 * the rail or the drawer on larger windows, and from [More] on a phone. [More] is the phone's
 * last tab and exists only there: the rail and the drawer list every section themselves.
 */
@Suppress("DEPRECATION") // Outlined.Article, MenuBook and Inbox have auto-mirrored twins that the shell does not need (it never flips a section's glyph).
enum class Section(@StringRes val label: Int, val icon: ImageVector, val group: SectionGroup, val compact: Boolean, val phoneOnly: Boolean = false) {
    Inbox(R.string.nav_inbox, Icons.Outlined.Inbox, SectionGroup.Main, compact = true),
    Notifications(R.string.nav_notifications, Icons.Outlined.Notifications, SectionGroup.Main, compact = true),
    /** Collab mail: shown only while the workspace has it (the shell is told which sections to hide). */
    Mail(R.string.nav_mail, Icons.Outlined.Mail, SectionGroup.Main, compact = true),
    Spaces(R.string.nav_spaces, Icons.Outlined.Workspaces, SectionGroup.Main, compact = false),
    Contacts(R.string.nav_contacts, Icons.Outlined.Group, SectionGroup.Workspace, compact = true),
    KnowledgeBase(R.string.nav_kb, Icons.Outlined.MenuBook, SectionGroup.Workspace, compact = false),
    Wiki(R.string.nav_wiki, Icons.Outlined.Article, SectionGroup.Workspace, compact = false),
    Reports(R.string.nav_reports, Icons.Outlined.BarChart, SectionGroup.Workspace, compact = false),
    Settings(R.string.nav_settings, Icons.Outlined.Settings, SectionGroup.Main, compact = false),
    More(R.string.nav_more, Icons.Outlined.Menu, SectionGroup.Main, compact = true, phoneOnly = true),
    ;

    /** The tab a phone highlights while this section is open: a section the bar does not carry lives under [More]. */
    val phoneTab: Section get() = if (compact) this else More
}
