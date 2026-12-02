package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.RefusalText
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.SpacesStore
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class StarterState(val name: String? = null, val loaded: Boolean = false, val error: String? = null)

/**
 * The workspace's starter Space (what new people begin with): whether there is one, and, for an admin, publishing one of their own Spaces as it or removing it.
 * The Space itself is edited where Spaces are (the W3 editor); nothing here edits one. [spaces] is the person's own Spaces store.
 */
class StarterSpaceStore(private val spaces: SpacesStore, private val bound: Bound, private val gate: Gate) : SettingsStore {
    private val mutable = MutableStateFlow(StarterState())
    val state: StateFlow<StarterState> = mutable.asStateFlow()
    private val sender = Sender(bound)
    val write = Capability.write(SettingsPage.General)
    @Volatile private var generation = 0

    fun canWrite() = gate.offers(write)

    suspend fun load() {
        val gen = ++generation
        try {
            val starter = spaces.starterChecked(bound.workspaceId)
            if (gen == generation && bound.live()) mutable.value = StarterState(starter?.name, loaded = true)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // A read that failed is not "there is none": the line says so and the name that was known stays.
            if (gen == generation) mutable.value = mutable.value.copy(loaded = true, error = error.userMessage)
        }
    }

    suspend fun publish(spaceId: String): String? {
        if (!canWrite()) return RefusalText.Write
        if (!Ids.ok(spaceId)) return SettingsText.GONE
        val space = spaces.state.value.spaces.firstOrNull { it.id == spaceId } ?: return SettingsText.GONE
        val line = sender.act { if (!spaces.publishStarter(bound.workspaceId, space)) throw Invalid(FAILED) }
        if (line == null) load()
        return line
    }

    /** Removes it. A failure is a failure (offline, refused): the page says so and keeps showing the starter. A `404` is success. */
    suspend fun remove(): String? {
        if (!canWrite()) return RefusalText.Write
        val line = sender.act { spaces.removeStarterChecked(bound.workspaceId) }
        // A read that started before the removal answers older than it: it must not bring the starter back.
        if (line == null) generation++
        if (line == null && bound.live()) mutable.value = StarterState(null, loaded = true)
        return line
    }

    override fun stop() { generation++ }

    companion object { const val FAILED = "Couldn't change the starter space. Try again." }
}
