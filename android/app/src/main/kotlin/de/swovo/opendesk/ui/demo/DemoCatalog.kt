package de.swovo.opendesk.ui.demo

/**
 * The settings pages the demo lists: the person's own pages and the workspace's pages an agent may read, as `SettingsCatalog` ids.
 * It is a filter on top of the real role gate (`SettingsContext.only`): it never lists a page the role would not get, and no
 * page with a secret (security, API keys, webhooks, AI clients, billing) is on it.
 */
object DemoCatalog {
    val ids: Set<String> = setOf(
        "me/account", "me/profile", "me/appearance", "me/device", "me/notifications", "me/saved-replies", "me/views", "me/shortcuts", "me/about",
        "ws/workspace", "ws/members", "ws/teams", "ws/tags", "ws/custom-fields", "ws/business-hours", "ws/sla",
    )
}
