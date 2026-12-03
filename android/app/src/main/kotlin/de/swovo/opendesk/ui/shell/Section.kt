package de.swovo.opendesk.ui.shell

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Mail
import androidx.compose.material.icons.outlined.AccountCircle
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
 * then the workspace pages, then settings). [compact] marks the ones the phone's floating tab bar carries, the
 * iPhone's three tabs (`ios/Opendesk/App/MainTabView.swift`): Inbox, Notifications and Account (the settings, with the
 * accounts). The rest are reached from the rail or the drawer on larger windows, and from the scope sheet the header's menu
 * button opens on a phone (the iPhone's ☰).
 */
@Suppress("DEPRECATION") // Outlined.Article, MenuBook and Inbox have auto-mirrored twins that the shell does not need (it never flips a section's glyph).
enum class Section(@StringRes val label: Int, val icon: ImageVector, val group: SectionGroup, val compact: Boolean, @StringRes val phoneLabel: Int = label, val phoneIcon: ImageVector = icon) {
    Inbox(R.string.nav_inbox, Icons.Outlined.Inbox, SectionGroup.Main, compact = true),
    Notifications(R.string.nav_notifications, Icons.Outlined.Notifications, SectionGroup.Main, compact = true),
    /** Collab mail: shown only while the workspace has it (the shell is told which sections to hide). */
    Mail(R.string.nav_mail, Icons.Outlined.Mail, SectionGroup.Main, compact = false),
    Spaces(R.string.nav_spaces, Icons.Outlined.Workspaces, SectionGroup.Main, compact = false),
    Contacts(R.string.nav_contacts, Icons.Outlined.Group, SectionGroup.Workspace, compact = false),
    KnowledgeBase(R.string.nav_kb, Icons.Outlined.MenuBook, SectionGroup.Workspace, compact = false),
    Wiki(R.string.nav_wiki, Icons.Outlined.Article, SectionGroup.Workspace, compact = false),
    Reports(R.string.nav_reports, Icons.Outlined.BarChart, SectionGroup.Workspace, compact = false),
    Settings(R.string.nav_settings, Icons.Outlined.Settings, SectionGroup.Main, compact = true, phoneLabel = R.string.nav_account, phoneIcon = Icons.Outlined.AccountCircle),
    ;

    /** The tab a phone highlights while this section is open: a section the bar has no tab for was opened from the scope sheet, so the Inbox tab stays lit. */
    val phoneTab: Section get() = if (compact) this else Inbox
}

/**
 * Sections whose screens draw the iPhone's layers themselves (`ChromeScreen`: a header on the grey chrome, the list on a panel); the
 * shell sets every other section on a panel itself.
 */
val Section.ownsChrome: Boolean get() = this in ChromeSections

private val ChromeSections: Set<Section> = setOf(Section.Inbox, Section.Notifications, Section.Contacts, Section.KnowledgeBase, Section.Wiki, Section.Reports, Section.Mail, Section.Spaces, Section.Settings)
