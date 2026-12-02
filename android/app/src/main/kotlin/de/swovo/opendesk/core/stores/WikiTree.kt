package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.WikiArea
import de.swovo.opendesk.core.model.WikiNode
import de.swovo.opendesk.core.model.WikiSection
import de.swovo.opendesk.core.model.WikiText

/** A page in the flattened tree, with how deep it sits (0: the top level). */
data class WikiOutlineItem(val node: WikiNode, val level: Int)

/** Who may delete (contracts/wiki.md "Access"): mirrored so Delete is offered only where it would pass, and the reason is said otherwise. */
enum class WikiDeleteRule(val reason: String?) {
    Yes(null), No(null), Page("Someone else created this page, so only an admin can delete it."), Subpages("Someone else created pages under this one, so only an admin can delete it.")
}

/** The tree functions over a flat list of nodes, all pure (iOS `WikiStore`'s tree section). Every walk is cycle-safe and bounded by the list. */
object WikiTree {
    fun children(nodes: List<WikiNode>, parentId: String?): List<WikiNode> =
        nodes.filter { it.parentId == parentId }.sortedWith(compareBy<WikiNode> { it.position }.thenBy { it.id })

    /** The subpages the tree shows: never templates, and none under a database (its rows show in its views). */
    fun treeChildren(nodes: List<WikiNode>, parentId: String?): List<WikiNode> {
        if (parentId != null && nodes.firstOrNull { it.id == parentId }?.isDatabase == true) return emptyList()
        return children(nodes, parentId).filter { !it.template }
    }

    fun section(node: WikiNode): WikiSection = when {
        node.isPrivate -> WikiSection.Personal
        node.teamId != null -> WikiSection.Team(node.teamId)
        else -> WikiSection.Workspace
    }

    fun roots(nodes: List<WikiNode>, section: WikiSection, area: WikiArea? = null): List<WikiNode> =
        treeChildren(nodes, null).filter { section(it) == section && (area == null || it.area == area) }

    /** The teamspaces with pages, in the order their first page sits. */
    fun teamspaces(nodes: List<WikiNode>, area: WikiArea? = null): List<String> {
        val out = mutableListOf<String>()
        for (root in treeChildren(nodes, null)) {
            if (area != null && root.area != area) continue
            val s = section(root)
            if (s is WikiSection.Team && s.id !in out) out += s.id
        }
        return out
    }

    fun node(nodes: List<WikiNode>, id: String?): WikiNode? = id?.let { wanted -> nodes.firstOrNull { it.id == wanted } }

    /** Its ancestors, the top-level page first. */
    fun ancestors(nodes: List<WikiNode>, id: String): List<WikiNode> {
        val out = ArrayDeque<WikiNode>()
        val seen = hashSetOf(id)
        var current = node(nodes, id)?.parentId
        while (current != null && seen.add(current)) {
            val found = node(nodes, current) ?: break
            out.addFirst(found)
            current = found.parentId
        }
        return out.toList()
    }

    /** Every page under it, at any depth. */
    fun descendants(nodes: List<WikiNode>, id: String): List<WikiNode> {
        val byParent = nodes.groupBy { it.parentId }
        val out = mutableListOf<WikiNode>()
        val seen = hashSetOf(id)
        val queue = ArrayDeque(listOf(id))
        while (queue.isNotEmpty()) for (child in byParent[queue.removeLast()].orEmpty()) if (seen.add(child.id)) { out += child; queue.addLast(child.id) }
        return out
    }

    fun depth(nodes: List<WikiNode>, id: String): Int = ancestors(nodes, id).size + 1

    /** Levels the page and its subpages take: a page with none is 1. */
    fun height(nodes: List<WikiNode>, id: String): Int {
        val byParent = nodes.groupBy { it.parentId }
        var best = 1
        val seen = hashSetOf(id)
        var level = listOf(id)
        var h = 1
        while (level.isNotEmpty()) {
            best = h
            val next = level.flatMap { byParent[it].orEmpty() }.filter { seen.add(it.id) }.map { it.id }
            level = next; h++
        }
        return best
    }

    /** The tree flattened in reading order with each page's level, following [expanded] (or every page with [all]). */
    fun outline(nodes: List<WikiNode>, expanded: Set<String>, all: Boolean = false, section: WikiSection? = null, area: WikiArea? = null): List<WikiOutlineItem> {
        val out = mutableListOf<WikiOutlineItem>()
        val seen = hashSetOf<String>()
        fun walk(parent: String?, level: Int) {
            for (child in treeChildren(nodes, parent)) {
                if (level == 0 && section != null && section(child) != section) continue
                if (level == 0 && area != null && child.area != area) continue
                if (!seen.add(child.id)) continue
                out += WikiOutlineItem(child, level)
                if (all || child.id in expanded) walk(child.id, level + 1)
            }
        }
        walk(null, 0)
        return out
    }

    /** Pages [id] may move under: not itself, not its subpages, and not so deep that it and its subpages would pass the depth limit. */
    fun moveTargets(nodes: List<WikiNode>, id: String): List<WikiOutlineItem> {
        val blocked = (listOf(id) + descendants(nodes, id).map { it.id }).toSet()
        val tall = height(nodes, id)
        return outline(nodes, emptySet(), all = true, area = node(nodes, id)?.area).filter { it.node.id !in blocked && depth(nodes, it.node.id) + tall <= WikiText.MAX_DEPTH }
    }

    fun deleteRule(nodes: List<WikiNode>, id: String, role: Role, me: String?): WikiDeleteRule {
        if (!role.canWrite) return WikiDeleteRule.No
        if (role.isAdmin) return WikiDeleteRule.Yes
        val node = node(nodes, id) ?: return WikiDeleteRule.Yes
        if (me == null || node.createdById != me) return WikiDeleteRule.Page
        return if (descendants(nodes, id).all { it.createdById == me }) WikiDeleteRule.Yes else WikiDeleteRule.Subpages
    }

    fun purgeRule(createdById: String?, role: Role, me: String?): WikiDeleteRule {
        if (!role.canWrite) return WikiDeleteRule.No
        if (role.isAdmin) return WikiDeleteRule.Yes
        return if (me != null && createdById == me) WikiDeleteRule.Yes else WikiDeleteRule.Page
    }

    /** Numbers the subpages of [parentId] again from 0, as the server does after a move or delete. */
    fun renumber(nodes: List<WikiNode>, parentId: String?): List<WikiNode> {
        val order = children(nodes, parentId).mapIndexed { index, node -> node.id to index }.toMap()
        return nodes.map { n -> order[n.id]?.let { if (n.position != it && n.parentId == parentId) n.copy(position = it) else n } ?: n }
    }

    /** The tree after [id] moved under [parentId] at [position] (and to [area] when given, with its subpages). */
    fun applyMove(nodes: List<WikiNode>, id: String, parentId: String?, position: Int, area: WikiArea? = null): List<WikiNode> {
        val moved = node(nodes, id) ?: return nodes
        val oldParent = moved.parentId
        val moving = if (area != null) (listOf(id) + descendants(nodes, id).map { it.id }).toSet() else emptySet()
        var next = nodes.map { n ->
            when {
                n.id == id -> n.copy(parentId = parentId, position = position, area = area ?: n.area)
                n.id in moving -> n.copy(area = area!!)
                else -> n
            }
        }
        next = renumber(next, oldParent)
        if (parentId != oldParent) next = renumber(next, parentId)
        return next
    }
}
