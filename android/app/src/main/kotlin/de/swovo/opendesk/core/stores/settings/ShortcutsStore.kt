package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.ShortcutKeys
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

data class ShortcutsState(val overrides: Map<String, String?> = emptyMap(), val loaded: Boolean = false, val error: String? = null)

/**
 * The keys the person chose for the app's shortcuts (`/v1/me/shortcuts`, the account's, the same on every device). The server replaces the whole
 * map, so a change is read, edited and written back from a fresh read: another device's change in the meantime is not erased. Ids this app does not
 * know are carried through untouched.
 */
class ShortcutsStore(private val api: ApiClient, private val bound: Bound, private val onChanged: (Map<String, String?>) -> Unit) : SettingsStore {
    private val mutable = MutableStateFlow(ShortcutsState())
    val state: StateFlow<ShortcutsState> = mutable.asStateFlow()
    private val sender = Sender(bound, workspaceLevel = false)

    private suspend fun read(): Map<String, String?> = parse(api.get("v1/me/shortcuts", emptyMap(), WorkspaceScope.None))

    private suspend fun write(map: Map<String, String?>) {
        val body = buildJsonObject { put("bindings", buildJsonObject { map.forEach { (k, v) -> put(k, if (v == null) JsonNull else JsonPrimitive(v)) } }) }
        if (map.size > ShortcutKeys.MAX_SHORTCUTS || body.toString().toByteArray().size > ShortcutKeys.MAX_BYTES) throw Invalid("Too many shortcuts are changed. Reset some first.")
        val saved: JsonObject = api.put("v1/me/shortcuts", body, WorkspaceScope.None)
        val result = if (saved["bindings"] is JsonObject) parse(saved) else map
        if (bound.accountLive()) { mutable.value = ShortcutsState(result, loaded = true); onChanged(result) }
    }

    suspend fun load() {
        try {
            val map = read()
            if (bound.accountLive()) { mutable.value = ShortcutsState(map, loaded = true); onChanged(map) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    /** Sets the keys of [id] (`null` turns it off). The binding must follow the web's syntax. */
    suspend fun set(id: String, keys: String?): String? = sender.act {
        if (!Regex("^[a-z]+\\.[A-Za-z]+$").matches(id)) throw Invalid("That shortcut isn't known.")
        if (keys != null && !ShortcutKeys.valid(keys.trim())) throw Invalid("Use a key such as j, mod+k or g i. Modifiers go in the order mod, alt, shift.")
        write(read() + (id to keys?.trim()))
    }

    /** Puts one shortcut back on its default keys. */
    suspend fun reset(id: String): String? = sender.act { write(read() - id) }

    /** Puts every shortcut back on its default keys (`{}`). */
    suspend fun resetAll(): String? = sender.act { write(emptyMap()) }

    companion object {
        /** The map of an answer: an id to its keys, or null for "off"; a value of any other kind is ignored. */
        fun parse(answer: JsonObject): Map<String, String?> {
            val bindings = answer["bindings"] as? JsonObject ?: return emptyMap()
            return bindings.entries.filter { (_, v) -> v is JsonNull || (v as? JsonPrimitive)?.isString == true }.associate { (k, v) -> k to (v as? JsonPrimitive)?.takeIf { it.isString }?.content }
        }
    }
}
