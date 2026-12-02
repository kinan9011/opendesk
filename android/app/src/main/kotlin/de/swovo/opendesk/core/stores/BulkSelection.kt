package de.swovo.opendesk.core.stores

/**
 * The tickets picked in a list for one change. At most [max] ids (the API's bulk limit); picking the
 * whole list ([allMatching]) is a change over every ticket the filters match, confirmed before it runs.
 */
data class BulkSelection(val ids: Set<String> = emptySet(), val allMatching: Boolean = false, val max: Int = InboxStore.MAX_BULK) {
    val count: Int get() = ids.size
    val isActive: Boolean get() = ids.isNotEmpty() || allMatching
    val atLimit: Boolean get() = ids.size >= max

    fun toggle(id: String): BulkSelection = when {
        id in ids -> copy(ids = ids - id, allMatching = false)
        ids.size >= max -> this
        else -> copy(ids = ids + id)
    }

    /** The first [max] rows of the list. */
    fun selectAll(rows: List<String>): BulkSelection = copy(ids = rows.take(max).toCollection(LinkedHashSet()))

    fun matching(on: Boolean): BulkSelection = copy(allMatching = on)

    /** Drops what left the list (solved elsewhere, moved by a teammate). */
    fun prune(existing: Collection<String>): BulkSelection {
        val keep = ids.filter { it in existing }.toCollection(LinkedHashSet())
        return if (keep.size == ids.size) this else copy(ids = keep, allMatching = allMatching && keep.isNotEmpty())
    }

    fun clear() = BulkSelection(max = max)
}
