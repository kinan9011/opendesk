package de.swovo.opendesk

import android.app.Activity
import android.app.Application
import android.os.Bundle
import de.swovo.opendesk.app.AppContainer
import kotlinx.coroutines.launch

class OpendeskApp : Application() {
    private lateinit var real: AppContainer
    /** Which container the window shows: the real one, or the demo's while one runs. */
    lateinit var demo: de.swovo.opendesk.demo.DemoSession
        private set
    val container: AppContainer get() = demo.current
    /** The app's own container, whatever the window shows: a real push, a token and an action button belong to it, never to a demo. */
    val realContainer: AppContainer get() = real

    override fun onCreate() {
        super.onCreate()
        de.swovo.opendesk.demo.DemoEnvironment.sweep(this)
        real = AppContainer(this)
        demo = de.swovo.opendesk.demo.DemoSession(real) { AppContainer(this, de.swovo.opendesk.demo.DemoEnvironment.create(this)) }
        real.scope.launch { real.session.bootstrap() }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            /** The container that was told the app came forward: it, and no other, is told it went away (entering the demo recreates the window in between). */
            private var inFront: AppContainer? = null
            override fun onActivityStarted(activity: Activity) { if (started++ == 0) { inFront = container; container.onForeground() } }
            override fun onActivityStopped(activity: Activity) { if (--started == 0) { inFront?.onBackground(); inFront = null } }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
