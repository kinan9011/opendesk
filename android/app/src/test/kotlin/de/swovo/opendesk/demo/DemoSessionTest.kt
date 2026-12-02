package de.swovo.opendesk.demo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.app.AppContainer
import de.swovo.opendesk.app.AppEnvironment
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.storage.MemoryDataStore
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Entering the demo swaps the container; leaving swaps the real one back and wipes the demo's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoSessionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun realEnv() = AppEnvironment(OkHttpClient(), { OkHttpClient() }, { SealedStore(MemoryDataStore(), AesGcmBox.inMemory()) }, { Prefs(MemoryDataStore(), false) }, { _, _, _ -> NoSocket() }, { false }, File("build/tmp/a"))

    @Test fun enterSwapsToAContainerOfItsOwnAndExitSwapsTheRealOneBackAndWipesTheDemo() = runBlocking {
        val real = AppContainer(context, realEnv())
        val backends = mutableListOf<DemoBackend>()
        val holder = DemoSession(real) { DemoBackend.create(strict = false).also(backends::add).let { AppContainer(context, DemoEnvironment.create(context, it, DemoNetworkGuard())) } }
        assertSame(real, holder.current)
        assertTrue(holder.enter())
        val demo = holder.current
        assertNotSame(real, demo)
        assertTrue(demo.env.isDemo)
        assertFalse("a second enter does nothing", holder.enter())
        assertSame(demo, holder.current)
        withTimeout(10_000) { demo.session.state.first { it.phase == Phase.Ready } }
        assertTrue(holder.exit())
        assertSame(real, holder.current)
        assertFalse(holder.exit())
        // The demo's world is gone: its scope is cancelled and its backend answers nothing.
        assertFalse(demo.scope.coroutineContext[kotlinx.coroutines.Job]!!.isActive)
        assertEquals(1, backends.size)
        holder.enter()
        assertNotSame("a new demo is a new world", demo, holder.current)
        assertEquals(2, backends.size)
        holder.exit()
        Unit
    }

    /**
     * The container takes its environment once, in its constructor. Read from the compiled class: every field of an environment type is final,
     * and no method (a setter, a swap, a "use this backend") takes one, so a real container cannot be pointed at demo data afterwards.
     */
    @Test fun theRealContainerIsNeverGivenAnApiThatTakesADemoValue() {
        val kind = listOf(AppEnvironment::class.java, SealedStore::class.java, OkHttpClient::class.java, Prefs::class.java, DemoBackend::class.java, de.swovo.opendesk.core.net.ApiClient::class.java, de.swovo.opendesk.core.session.SessionStore::class.java)
        fun takesOne(t: Class<*>) = kind.any { it.isAssignableFrom(t) } || t.name.startsWith("de.swovo.opendesk.demo.")
        val c = AppContainer::class.java
        val mutable = c.declaredFields.filter { takesOne(it.type) && !java.lang.reflect.Modifier.isFinal(it.modifiers) }.map { it.name }
        assertEquals("a field of an environment type that can be reassigned", emptyList<String>(), mutable)
        val takers = c.declaredMethods.filter { m -> !m.isSynthetic && !m.name.contains("\$") && m.parameterTypes.any(::takesOne) }.map { it.name }
        assertEquals("a method that takes an environment, a store, a client or a demo value", emptyList<String>(), takers)
        val constructors = c.declaredConstructors.map { k -> k.parameterTypes.filter(::takesOne).map { it.simpleName } }.filter { it.isNotEmpty() }
        assertTrue("the environment arrives once, in a constructor", constructors.isNotEmpty() && constructors.all { it == listOf("AppEnvironment") })
        assertTrue("no AppContainer member names the demo", (c.declaredMethods.map { it.name } + c.declaredFields.map { it.name }).none { it.contains("demo", ignoreCase = true) })
    }
}
