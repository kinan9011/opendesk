package de.swovo.opendesk.a11y

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density

/**
 * Walks the semantics tree of what is on screen and reports what a screen reader or a touch could not use. The rules are
 * about the tree TalkBack reads (this is not TalkBack, and not a device): every actionable node has a role and a name,
 * is at least 48 x 48 dp to touch, state and errors are announced, a screen has a heading, the tree reads in the order
 * the screen is laid out, and (at a large font scale) no text overflows and no two controls overlap.
 */
object SemanticsAudit {
    enum class Rule { Role, Name, Target, Heading, State, Live, Order, Overflow, Overlap }
    data class Finding(val rule: Rule, val where: String, val detail: String) { override fun toString() = "${rule.name} @ $where: $detail" }

    /** Rules a screen must pass; [needHeading] is false for a part of a screen (a dialog, a strip). */
    data class Options(val needHeading: Boolean = true, val checkOverflow: Boolean = false, val exempt: Set<Rule> = emptySet(), val minDp: Float = 48f, /** Controls the screen offers as a choice (a filter, a tab): each must be drawn and must say whether it is selected. */ val choiceTags: Set<String> = emptySet())

    fun run(rule: ComposeContentTestRule, density: Density, options: Options = Options()): List<Finding> {
        rule.waitForIdle()
        val root = rule.onRoot(useUnmergedTree = false).fetchSemanticsNode()
        return audit(root, density, options).filter { it.rule !in options.exempt }
    }

    fun audit(root: SemanticsNode, density: Density, options: Options): List<Finding> {
        val out = mutableListOf<Finding>()
        var headings = 0
        fun walk(n: SemanticsNode, path: String) {
            val here = path + "/" + label(n)
            val c = n.config
            if (c.getOrNull(SemanticsProperties.Heading) != null) headings++
            val invisible = c.getOrNull(SemanticsProperties.InvisibleToUser) != null
            val actionable = !invisible && (c.contains(SemanticsActions.OnClick) || c.contains(SemanticsActions.OnLongClick) || c.contains(SemanticsActions.SetText) || c.getOrNull(SemanticsProperties.ToggleableState) != null)
            if (actionable) {
                if (c.getOrNull(SemanticsProperties.Role) == null && !c.contains(SemanticsActions.SetText)) out += Finding(Rule.Role, here, "an actionable node has no role")
                if (name(n).isBlank()) out += Finding(Rule.Name, here, "an actionable node has no name")
                // The touch bounds: what touch and the accessibility services get (Compose widens a pointer target to the view configuration's minimum, 48 dp). The layout footprint is `Modifier.tap`'s job (SourceInvariantsTest).
                val touch = n.touchBoundsInRoot
                if (clipped(n)) { n.children.forEach { walk(it, here) }; return }
                val w = touch.width / density.density; val h = touch.height / density.density
                if (w + 0.5f < options.minDp || h + 0.5f < options.minDp) out += Finding(Rule.Target, here, "touch target %.0f x %.0f dp".format(w, h))
                if (c.getOrNull(SemanticsProperties.ToggleableState) != null && c.getOrNull(SemanticsProperties.Role) !in setOf(Role.Switch, Role.Checkbox, Role.RadioButton, Role.Tab)) out += Finding(Rule.State, here, "a toggle with no toggle role")
            }
            if (c.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null && name(n).isBlank() && c.getOrNull(SemanticsProperties.LiveRegion) == null) out += Finding(Rule.State, here, "a progress indicator that is never announced")
            val tag = c.getOrNull(SemanticsProperties.TestTag)
            if ((tag == "error" || tag?.endsWith("-error") == true) && c.getOrNull(SemanticsProperties.LiveRegion) == null) out += Finding(Rule.Live, here, "an error that is not a live region")
            if (options.checkOverflow) {
                val layout = c.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                if (layout != null) {
                    val results = mutableListOf<TextLayoutResult>()
                    if (layout(results) && results.firstOrNull()?.let { it.layoutInput.overflow != androidx.compose.ui.text.style.TextOverflow.Ellipsis && (it.didOverflowWidth || (it.didOverflowHeight && it.layoutInput.maxLines == Int.MAX_VALUE)) } == true) out += Finding(Rule.Overflow, here, "text is cut off")
                }
            }
            val kids = n.children
            for ((a, b) in kids.zipWithNext()) {
                if (a.size.height == 0 || b.size.height == 0 || a.size.width == 0 || b.size.width == 0 || clipped(a) || clipped(b)) continue
                val tol = 8 * density.density
                if (b.boundsInRoot.bottom + tol < a.boundsInRoot.top && !sameRow(a, b)) out += Finding(Rule.Order, here, "'${label(b)}' is read after '${label(a)}' but is drawn above it")
            }
            run {
                val acts = kids.filter { k -> !k.config.contains(SemanticsProperties.InvisibleToUser) && (k.config.contains(SemanticsActions.OnClick)) && k.size.width > 0 }
                val slack = 4 * density.density
                for (i in acts.indices) for (j in i + 1 until acts.size) {
                    val r = acts[i].touchBoundsInRoot.intersect(acts[j].touchBoundsInRoot)
                    if (r.width > slack && r.height > slack) out += Finding(Rule.Overlap, here, "'${label(acts[i])}' and '${label(acts[j])}' share touch area")
                }
            }
            kids.forEach { walk(it, here) }
        }
        walk(root, "")
        // A choice (filter, tab, mode) that is not drawn is a stale list; one that is drawn must say whether it is selected.
        val tagged = mutableMapOf<String, SemanticsNode>()
        fun collect(n: SemanticsNode) { n.config.getOrNull(SemanticsProperties.TestTag)?.let { tagged.putIfAbsent(it, n) }; n.children.forEach(::collect) }
        collect(root)
        for (t in options.choiceTags) {
            val n = tagged[t]
            if (n == null) out += Finding(Rule.State, "/$t", "a choice control listed for this screen is not drawn")
            else if (n.config.getOrNull(SemanticsProperties.Selected) == null) out += Finding(Rule.State, "/$t", "a choice control that does not say whether it is selected (colour alone)")
        }
        if (options.needHeading && headings == 0) out += Finding(Rule.Heading, "/", "the screen has no heading")
        return out
    }

    /** A node scrolled out of (or half out of) its viewport has clipped bounds: where it sits on screen says nothing about where it is read. */
    private fun clipped(n: SemanticsNode): Boolean = n.boundsInRoot.width < n.size.width * 0.98f || n.boundsInRoot.height < n.size.height * 0.98f

    private fun sameRow(a: SemanticsNode, b: SemanticsNode): Boolean = a.boundsInRoot.let { x -> b.boundsInRoot.let { y -> x.top < y.bottom && y.top < x.bottom } }

    fun name(n: SemanticsNode): String {
        val c = n.config
        val parts = mutableListOf<String>()
        c.getOrNull(SemanticsProperties.ContentDescription)?.let { parts += it }
        c.getOrNull(SemanticsProperties.Text)?.let { list -> parts += list.map { it.text } }
        c.getOrNull(SemanticsProperties.EditableText)?.let { parts += it.text }
        if (parts.isEmpty()) n.children.forEach { parts += name(it) }
        return parts.joinToString(" ").trim()
    }

    private fun label(n: SemanticsNode): String = n.config.getOrNull(SemanticsProperties.TestTag) ?: name(n).take(24).ifBlank { "#" + n.id }
    private fun Rect.intersect(o: Rect) = Rect(maxOf(left, o.left), maxOf(top, o.top), minOf(right, o.right), minOf(bottom, o.bottom))
}
