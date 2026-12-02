package de.swovo.opendesk.demo

import de.swovo.opendesk.app.AppContainer
import kotlinx.coroutines.launch

/**
 * Which container the window shows: the real one, or a demo built for this visit. The real container is never touched, given
 * demo data or switched: entering builds a second container, leaving closes it (its scope, its backend and its cache folder
 * go) and the real one is current again. Held by the application, never by a container.
 */
class DemoSession(private val real: AppContainer, private val makeDemo: () -> AppContainer) {
    @Volatile var current: AppContainer = real
        private set

    val inDemo: Boolean get() = current !== real

    /** True when a demo was started now; a second call while one runs does nothing. */
    fun enter(): Boolean = synchronized(this) {
        if (inDemo) return false
        val demo = makeDemo()
        current = demo
        demo.scope.launch { demo.session.bootstrap() }
        true
    }

    /** True when a demo was ended now. */
    fun exit(): Boolean = synchronized(this) {
        if (!inDemo) return false
        val demo = current
        current = real
        demo.close()
        true
    }
}
