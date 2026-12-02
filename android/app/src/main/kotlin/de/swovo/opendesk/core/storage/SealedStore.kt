package de.swovo.opendesk.core.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import de.swovo.opendesk.core.net.RefreshTokenSlot
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.support.AppLog
import de.swovo.opendesk.core.support.Secret
import kotlinx.coroutines.flow.first
import java.util.Base64

/**
 * Named records in a DataStore, every value sealed by [AesGcmBox] with its name as associated
 * data: nothing readable is written, and a record cannot be swapped for another. A value that
 * no longer opens (key lost after a restore, changed file) reads as absent and is removed.
 */
class SealedStore(private val store: DataStore<Preferences>, private val box: AesGcmBox) {
    suspend fun put(name: String, value: ByteArray) {
        val sealed = Base64.getEncoder().encodeToString(box.seal(value, name.toByteArray()))
        store.edit { it[stringPreferencesKey(name)] = sealed }
    }

    suspend fun get(name: String): ByteArray? {
        val raw = store.data.first()[stringPreferencesKey(name)] ?: return null
        val opened = try {
            box.open(Base64.getDecoder().decode(raw), name.toByteArray())
        } catch (_: IllegalArgumentException) {
            null
        }
        if (opened == null) {
            AppLog.warn(AppLog.Event.VaultUnreadable)
            remove(name)
        }
        return opened
    }

    suspend fun remove(name: String) {
        store.edit { it.remove(stringPreferencesKey(name)) }
    }

    suspend fun names(): Set<String> = store.data.first().asMap().keys.map { it.name }.toSet()
}

/** The refresh tokens, one record per account, sealed. */
class TokenVault(private val store: SealedStore) {
    private fun name(accountKey: String) = "rt.$accountKey"

    /** The slot an account's client keeps its refresh token in. */
    fun slot(accountKey: String): RefreshTokenSlot = object : RefreshTokenSlot {
        override val name: String = name(accountKey)
        override suspend fun get(): Secret? = store.get(name(accountKey))?.toString(Charsets.UTF_8)?.let(::Secret)
        override suspend fun set(token: Secret) = store.put(name(accountKey), token.reveal().toByteArray())
        override suspend fun clear() = store.remove(name(accountKey))
    }
}
