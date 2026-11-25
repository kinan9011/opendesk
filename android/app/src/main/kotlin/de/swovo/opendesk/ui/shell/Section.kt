package de.swovo.opendesk.ui.shell

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import de.swovo.opendesk.R

/** Where a section sits in the sidebar: the web's `Sidebar` groups (`web/src/app/Sidebar.tsx`). */
enum class SectionGroup { Main, Workspace }

/**
 * The app's sections, in the order and groups of the web sidebar (Inbox and notifications,
 * then the workspace pages, then settings). [compact] marks the ones the phone's bottom bar
 * carries, the iPhone's tabs (`ios/Opendesk/App/MainTabView.swift`); the rest are reached from
 * the rail or the drawer on larger windows, and from the screens themselves on a phone.
 */
enum class Section(@StringRes val label: Int, val icon: ImageVector, val group: SectionGroup, val compact: Boolean) {
    Inbox(R.string.nav_inbox, Icons.Filled.Email, SectionGroup.Main, compact = true),
    Notifications(R.string.nav_notifications, Icons.Filled.Notifications, SectionGroup.Main, compact = true),
    /** Collab mail: shown only while the workspace has it (the shell is told which sections to hide). */
    Mail(R.string.nav_mail, Icons.Filled.MailOutline, SectionGroup.Main, compact = true),
    Spaces(R.string.nav_spaces, Icons.Filled.Star, SectionGroup.Main, compact = false),
    Contacts(R.string.nav_contacts, Icons.Filled.Person, SectionGroup.Workspace, compact = true),
    KnowledgeBase(R.string.nav_kb, Icons.Filled.Info, SectionGroup.Workspace, compact = false),
    Wiki(R.string.nav_wiki, Icons.AutoMirrored.Filled.List, SectionGroup.Workspace, compact = false),
    Reports(R.string.nav_reports, Icons.Filled.DateRange, SectionGroup.Workspace, compact = false),
    Settings(R.string.nav_settings, Icons.Filled.Settings, SectionGroup.Main, compact = true),
}
