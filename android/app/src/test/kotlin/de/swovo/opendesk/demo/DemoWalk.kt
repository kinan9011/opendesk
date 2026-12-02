package de.swovo.opendesk.demo

import android.content.Context
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.app.AppContainer
import de.swovo.opendesk.core.session.Phase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * A demo container the way the app builds it, signed in and ready, with the backend in hand: the real stores and the real
 * screens run over it, so a screen that needs a route the demo does not serve shows up as an [DemoBackend.unserved] entry.
 */
class DemoWalk(strict: Boolean = false) {
    val backend = DemoBackend.create(strict)
    val guard = DemoNetworkGuard()
    private val context: Context = ApplicationProvider.getApplicationContext()
    val container = AppContainer(context, DemoEnvironment.create(context, backend, guard))

    init { runBlocking { container.session.bootstrap(); withTimeout(10_000) { container.session.state.first { it.phase == Phase.Ready } } } }

    fun close() { container.close() }

    /** Waits (real time) for a condition on the compose tree, since the stores run on their own threads. */
    fun until(rule: ComposeContentTestRule, millis: Long = 40_000, what: String = "a condition", condition: () -> Boolean) {
        try { rule.waitUntil(millis) { condition() } } catch (e: androidx.compose.ui.test.ComposeTimeoutException) { throw AssertionError("timed out waiting for $what; routes asked: ${backend.hits.takeLast(12)}; unserved: ${backend.unserved.distinct()}", e) }
    }

    /** The routes nobody serves, minus the ones of surfaces the demo hides (their stores start with the workspace but nothing shows them). */
    fun unservedVisible(hiddenSurfaceRoutes: Set<String> = HIDDEN_BACKGROUND): List<String> = backend.unserved.distinct().filter { route -> !isHiddenRoute(route, hiddenSurfaceRoutes) }

    companion object {
        /** A route of a hidden surface: its path is the entry or lies under it (a prefix of whole segments, never a substring that a visible route might hold). */
        fun isHiddenRoute(route: String, hidden: Set<String>): Boolean {
            val path = route.substringAfter(' ')
            return hidden.any { h -> val e = h.trimEnd('/'); path == e || path.startsWith("$e/") }
        }

        /** Background stores of sections the demo hides; they answer 404 and nothing draws it. Each step removes what it serves. */
        val HIDDEN_BACKGROUND = setOf("me/spaces", "me/overview", "me/workspace-prefs", "collab", "ai/", "realtime/token")
    }
}
