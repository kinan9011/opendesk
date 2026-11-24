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

    suspend fun askedForPush(): Boolean = store.data.first()[askedPushKey] ?: false
    suspend fun setAskedForPush(value: Boolean) { store.edit { it[askedPushKey] = value } }
}
