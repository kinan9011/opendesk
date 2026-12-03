package de.swovo.opendesk.core.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.coroutines.flow.first

/**
 * Small settings that are not secret: the server chosen while signed out, and whether the app
 * already explained notifications. Names, addresses and tokens never come here (the sealed store).
 */
class Prefs(private val store: DataStore<Preferences>, private val allowDevHosts: Boolean = de.swovo.opendesk.BuildConfig.DEBUG) {
    private val instanceKey = stringPreferencesKey("instance")
    private val askedPushKey = booleanPreferencesKey("push.asked")

    suspend fun instance(): Instance? =
        store.data.first()[instanceKey]?.let { runCatching { ApiJson.decodeFromString(Instance.serializer(), it) }.getOrNull() }
            ?.takeIf { it.isAcceptable(allowDevHosts) }

    suspend fun setInstance(instance: Instance?) {
        store.edit {
            if (instance == null) it.remove(instanceKey) else it[instanceKey] = ApiJson.encodeToString(Instance.serializer(), instance)
        }
    }

    /** The list a member left open, and each list's order, kept by identifiers only (never a name or text). */
    suspend fun lastScope(owner: String): String? = store.data.first()[stringPreferencesKey("inbox.scope.$owner")]
    suspend fun setLastScope(owner: String, key: String) { store.edit { it[stringPreferencesKey("inbox.scope.$owner")] = key } }
    suspend fun listSort(list: String): String? = store.data.first()[stringPreferencesKey("inbox.sort.$list")]
    suspend fun setListSort(list: String, saved: String) { store.edit { it[stringPreferencesKey("inbox.sort.$list")] = saved } }

    suspend fun chatAlertsQuiet(): Boolean = store.data.first()[booleanPreferencesKey("inbox.chat.quiet")] ?: false
    suspend fun setChatAlertsQuiet(value: Boolean) { store.edit { it[booleanPreferencesKey("inbox.chat.quiet")] = value } }

    /** The Space the person picked: its id only, per account. */
    suspend fun activeSpace(owner: String): String? = store.data.first()[stringPreferencesKey("spaces.active.$owner")]
    suspend fun setActiveSpace(owner: String, id: String?) { store.edit { if (id == null) it.remove(stringPreferencesKey("spaces.active.$owner")) else it[stringPreferencesKey("spaces.active.$owner")] = id } }

    /** How this phone looks: `system`, `light` or `dark` (a plain word, nothing about the person). */
    suspend fun themeMode(): String = store.data.first()[stringPreferencesKey("appearance.theme")]?.takeIf { it in THEME_MODES } ?: "system"
    suspend fun setThemeMode(mode: String) { if (mode in THEME_MODES) store.edit { it[stringPreferencesKey("appearance.theme")] = mode } }

    /** Which notice about notifications the person put away (`denied` or `ask`): a plain word, nothing about the person. */
    suspend fun pushNoticeHidden(): String = store.data.first()[stringPreferencesKey("notifications.pushNotice.hidden")] ?: ""
    suspend fun setPushNoticeHidden(kind: String) { store.edit { it[stringPreferencesKey("notifications.pushNotice.hidden")] = kind } }

    suspend fun askedForPush(): Boolean = store.data.first()[askedPushKey] ?: false
    suspend fun setAskedForPush(value: Boolean) { store.edit { it[askedPushKey] = value } }

    companion object { val THEME_MODES = setOf("system", "light", "dark") }
}
