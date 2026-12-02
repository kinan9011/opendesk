package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.realtime.RealtimeUpdate
import de.swovo.opendesk.core.settings.Gate
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.stores.settings.spec.InboxSpecs
import de.swovo.opendesk.core.stores.settings.spec.SpecListStore
import kotlinx.coroutines.CoroutineScope

/**
 * The custom fields of tickets, contacts and companies: one list store each (the tab the person is on fixes the entity of a create and the ids of a reorder),
 * all on the one form engine. A field's type, entity and key are chosen when it is made and are not in an update at all.
 */
class CustomFieldsStore(api: ApiClient, bound: Bound, gate: Gate, scope: CoroutineScope) : SettingsStore {
    val byEntity: Map<String, SpecListStore> = InboxSpecs.entities.associateWith { SpecListStore(api, bound, gate, scope, InboxSpecs.fields(it)) }

    fun of(entity: String): SpecListStore? = byEntity[entity]
    suspend fun load() { byEntity.values.forEach { it.load() } }
    override fun handle(update: RealtimeUpdate) { byEntity.values.forEach { it.handle(update) } }
    override fun stop() { byEntity.values.forEach { it.stop() } }
}
