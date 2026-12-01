package de.swovo.opendesk.core.settings

/** The settings pages the command palette can open: the ones the person may open now (built, role, workspace), by their menu id. */
object SettingsPalette {
    const val PREFIX = "settings:"

    private fun title(menuId: String): String? =
        PersonalPage.entries.firstOrNull { it.path == menuId }?.title ?: SettingsPage.byId(menuId)?.title

    /** `(palette id, title)` for every page in the menu. */
    fun entries(ctx: SettingsContext): List<Pair<String, String>> =
        SettingsCatalog.menu(ctx).mapNotNull { id -> title(id)?.let { PREFIX + id to "Settings: $it" } }

    /** The menu id a palette pick names, only when it is a page the person may open now; anything else is null. */
    fun pageFor(paletteId: String, ctx: SettingsContext): String? {
        if (!paletteId.startsWith(PREFIX)) return null
        val id = paletteId.removePrefix(PREFIX)
        return id.takeIf { it in SettingsCatalog.menu(ctx) }
    }
}
