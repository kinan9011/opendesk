package de.swovo.opendesk.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector
import de.swovo.opendesk.ui.theme.Hue

/** The icon of a settings page and the hue of its tile, by catalog id (`me/profile`, `ws/members`), as `SettingsPage.swift` has them. A page without one gets a plain gear. Ollie's pages (the AI agent group and Agent-to-agent) are violet, the rest grey. */
fun settingsIcon(id: String): Pair<ImageVector, Hue> {
    val page = id.removePrefix("ws/")
    val icon: ImageVector = when (id) {
        "me/account" -> Icons.Outlined.AccountCircle
        "me/security" -> Icons.Outlined.Lock
        "me/profile" -> Icons.Outlined.Person
        "me/appearance" -> Icons.Outlined.Palette
        "me/device" -> Icons.Outlined.PhoneAndroid
        "me/notifications" -> Icons.Outlined.Notifications
        "me/saved-replies" -> Icons.Outlined.ChatBubbleOutline
        "me/views" -> Icons.Outlined.FilterList
        "me/shortcuts" -> Icons.Outlined.Keyboard
        "me/about" -> Icons.Outlined.Info
        else -> when (page) {
            "workspace" -> Icons.Outlined.Business
            "members" -> Icons.Outlined.Group
            "teams" -> Icons.Outlined.Groups
            "billing" -> Icons.Outlined.Payments
            "ai" -> Icons.Outlined.AutoAwesome
            "integrations" -> Icons.Outlined.Extension
            "import" -> Icons.Outlined.CloudDownload
            "tags" -> Icons.Outlined.Label
            "custom-fields" -> Icons.Outlined.Tune
            "assignment" -> Icons.Outlined.AssignmentInd
            "triage" -> Icons.Outlined.Sort
            "business-hours" -> Icons.Outlined.Schedule
            "sla" -> Icons.Outlined.Timer
            "automations" -> Icons.Outlined.Bolt
            "mailboxes" -> Icons.Outlined.Mail
            "phone" -> Icons.Outlined.Phone
            "support-channels" -> Icons.Outlined.Forum
            "mail-accounts" -> Icons.Outlined.AlternateEmail
            "mail-categories" -> Icons.Outlined.Category
            "routing" -> Icons.Outlined.AltRoute
            "brands", "email-design" -> Icons.Outlined.Brush
            "ai/agent" -> Icons.Outlined.AutoAwesome
            "ai/bots" -> Icons.Outlined.SmartToy
            "ai/behaviour" -> Icons.Outlined.Psychology
            "ai/knowledge" -> Icons.Outlined.MenuBook
            "ai/procedures" -> Icons.Outlined.Checklist
            "ai/tools" -> Icons.Outlined.Build
            "ai/playground" -> Icons.Outlined.PlayArrow
            "ai/tests" -> Icons.Outlined.Science
            "api-keys" -> Icons.Outlined.Key
            "ai-clients" -> Icons.Outlined.Hub
            "webhooks" -> Icons.Outlined.Webhook
            "audit-log" -> Icons.Outlined.History
            "agent-to-agent" -> Icons.Outlined.SwapHoriz
            else -> Icons.Outlined.Settings
        }
    }
    val ai = page.startsWith("ai/") || page == "agent-to-agent"
    return icon to if (ai) Hue.Violet else Hue.Gray
}
