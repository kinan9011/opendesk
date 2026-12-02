package de.swovo.opendesk.demo

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import de.swovo.opendesk.app.AppContainer
import de.swovo.opendesk.app.AppEnvironment
import de.swovo.opendesk.core.security.AesGcmBox
import de.swovo.opendesk.core.session.AccountKeyring
import de.swovo.opendesk.core.session.Phase
import de.swovo.opendesk.core.storage.MemoryDataStore
import de.swovo.opendesk.core.storage.Prefs
import de.swovo.opendesk.core.storage.SealedStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The hard gate of the demo: it runs in a container of its own, built from its own environment, and never touches what a
 * real session stands on (the Keystore key, the app's DataStore files, Firebase, a real transport) or is touched by it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoIsolationTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val made = mutableListOf<AppContainer>()
    private val demoRoot = File("src/main").takeIf { it.isDirectory }?.let { File(it, "kotlin/de/swovo/opendesk") } ?: File("app/src/main/kotlin/de/swovo/opendesk")

    /** What a real container stands on, as memory stores and a transport that counts: the "real" side of the tests. */
    private class RealSide {
        val vault = MemoryDataStore()
        val prefs = MemoryDataStore()
        val calls = AtomicInteger()
        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { calls.incrementAndGet(); throw IOException("the real side was reached") }.build()
        val env = AppEnvironment(
            http = http, publicHttp = { http }, sealed = { SealedStore(vault, AesGcmBox.inMemory()) }, prefs = { Prefs(this.prefs, allowDevHosts = false) },
            socket = { _, _, _ -> NoSocket() }, startPush = { false }, attachmentsDir = File("build/tmp/real-attachments"),
        )
    }

    private fun container(env: AppEnvironment) = AppContainer(context, env).also { made += it }

    @After fun tearDown() { made.forEach { runCatching { it.close() } } }

    private fun ready(c: AppContainer) = runBlocking {
        c.session.bootstrap()
        withTimeout(10_000) { c.session.state.first { it.phase == Phase.Ready || it.phase == Phase.SignedOut } }
    }

    @Test fun theDemoSignsInOnItsOwnAndOnlyInMemory() {
        val backend = DemoBackend.create(strict = false)
        val demo = container(DemoEnvironment.create(context, backend, DemoNetworkGuard()))
        val state = ready(demo)
        assertEquals(Phase.Ready, state.phase)
        assertEquals(DemoSeed.USER_ID, state.user?.id)
        assertEquals(DemoSeed.WORKSPACE_ID, state.workspace?.id)
        assertEquals(1, state.accounts.size)
        assertTrue(demo.env.isDemo)
        assertTrue(backend.hits.contains("POST auth/refresh"))
    }

    @Test fun theSecureStoreAndTheAppsDataFilesAreUntouched() {
        val vault = context.preferencesDataStoreFile("vault")
        val prefs = context.preferencesDataStoreFile("prefs")
        assertFalse(vault.exists()); assertFalse(prefs.exists())
        val demo = container(DemoEnvironment.create(context, DemoBackend.create(strict = false), DemoNetworkGuard()))
        ready(demo)
        runBlocking { demo.prefs.setThemeMode("dark"); demo.drafts }
        demo.close()
        assertFalse("the demo never creates the real vault file", vault.exists())
        assertFalse("the demo never creates the real preferences file", prefs.exists())
        assertFalse(context.filesDir.walkTopDown().any { it.isFile && it.name.contains("vault") })
    }

    @Test fun noCredentialOrAccountIsCreatedOrStoredInARealSession() = runBlocking {
        val real = RealSide()
        val realContainer = container(real.env)
        ready(realContainer)
        val before = real.vault.data.first().asMap().size
        val demo = container(DemoEnvironment.create(context, DemoBackend.create(strict = false), DemoNetworkGuard()))
        ready(demo)
        assertEquals("the real vault is exactly as it was", before, real.vault.data.first().asMap().size)
        assertTrue(AccountKeyring(SealedStore(real.vault, AesGcmBox.inMemory())).load().accounts.isEmpty())
        assertNull(Prefs(real.prefs, allowDevHosts = false).instance())
        assertEquals("nothing signed in on the real side", Phase.SignedOut, realContainer.session.state.value.phase)
    }

    @Test fun aRealSessionCannotBeSwitchedIntoDemoDataAndTheDemoCannotReadRealData() {
        val real = RealSide()
        val realContainer = container(real.env)
        ready(realContainer)
        val realApi = realContainer.session.api
        val demo = container(DemoEnvironment.create(context, DemoBackend.create(strict = false), DemoNetworkGuard()))
        ready(demo)
        assertEquals("the real container's client is untouched by the demo", realApi, realContainer.session.api)
        assertFalse("the real container never became a demo", realContainer.env.isDemo)
        assertEquals("the demo never asked the real transport", 0, real.calls.get())
        assertTrue("the two containers share no store", demo.session !== realContainer.session && demo.drafts !== realContainer.drafts && demo.prefs !== realContainer.prefs)
        assertNull(realContainer.session.state.value.user)
    }

    @Test fun theDemoHoldsNoRealWorldObjectInItsSource() {
        val text = demoRoot.resolve("demo").walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { f -> f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n") }
        for (forbidden in listOf("AesGcmBox.keystore", "preferencesDataStoreFile", "FirebaseBootstrap", "PhoenixSocket", "apiHttpClient", "AndroidKeyStore", "android.util.Log", "chain.proceed", "rememberSaveable", "AppEnvironment.real", "AppContainer(", "FcmConfig", "FirebaseApp", "FirebaseMessaging")) {
            assertFalse("demo code must not use $forbidden", forbidden in text)
        }
    }

    @Test fun onlyTheSessionHolderAndTheApplicationReferenceTheDemo() {
        val users = demoRoot.walkTopDown().filter { it.isFile && it.extension == "kt" && !it.path.contains("/demo/") }
            .filter { f -> f.readLines().any { it.trim().startsWith("import de.swovo.opendesk.demo") || "de.swovo.opendesk.demo." in it && !it.trim().startsWith("*") && !it.trim().startsWith("//") } }
            .map { it.name }.toList()
        assertEquals(listOf("OpendeskApp.kt"), users.sorted().distinct())
    }

    @Test fun anExitedDemoIsUnreachableAndASecondDemoStartsFromTheSeed() {
        val backend = DemoBackend.create(strict = false)
        val demo = container(DemoEnvironment.create(context, backend, DemoNetworkGuard()))
        ready(demo)
        demo.close()
        val rig = DemoRig(backend)
        try { rig.raw("GET", "me"); throw AssertionError("a closed demo answered") } catch (_: IOException) { }
        val second = container(DemoEnvironment.create(context, DemoBackend.create(strict = false), DemoNetworkGuard()))
        assertEquals(Phase.Ready, ready(second).phase)
        assertEquals(DemoSeed.USER_ID, ready(second).user?.id)
    }

    @Test fun theDemoCreatesNoNotificationChannelAndHandlesNoLink() {
        // The application's own (real) container made its channel at start: clear it, so only what the demo makes is looked at.
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        manager.notificationChannels.forEach { manager.deleteNotificationChannel(it.id) }
        val demo = container(DemoEnvironment.create(context, DemoBackend.create(strict = false), DemoNetworkGuard()))
        ready(demo)
        demo.handleLink("https://app.opendesk.sh/inbox/abc")
        demo.handlePushExtras(mapOf("kind" to "alert", "server" to "https://api.opendesk.sh", "workspace_id" to DemoSeed.WORKSPACE_ID))
        assertNull(demo.pendingLink.value)
        assertFalse(demo.env.acceptsLinks)
        assertFalse(demo.env.notificationChannel)
        assertTrue("the demo made no notification channel", manager.notificationChannels.isEmpty())
    }

    /**
     * A build that has its Firebase values (the release in CI): the real environment starts Firebase, the demo's never does, so the demo
     * cannot register a token with Google or fetch one. The unit build has no values, which is why this stands them in (`FcmConfig.override`).
     */
    @Test fun theDemoNeverStartsFirebaseEvenInABuildThatHasItsValues() {
        val config = de.swovo.opendesk.core.push.FcmConfig("key", "1:2:android:3", "project", "4")
        // Another test in the same JVM may have left the default app behind: start from none, so "started" is visible.
        com.google.firebase.FirebaseApp.getApps(context).forEach { runCatching { it.delete() } }
        val before = com.google.firebase.FirebaseApp.getApps(context).size
        assertEquals(0, before)
        de.swovo.opendesk.core.push.FcmConfig.override = config
        try {
            val demo = container(DemoEnvironment.create(context, DemoBackend.create(strict = false), DemoNetworkGuard()))
            ready(demo)
            assertEquals("the demo did not start Firebase", before, com.google.firebase.FirebaseApp.getApps(context).size)
            assertEquals(de.swovo.opendesk.core.push.PushManager.Status.Unconfigured, demo.push.status.value)
            // The control: the same build values start it in the real environment, so the assertions above can fail.
            assertTrue("a real environment would have started it", AppEnvironment.real(context).startPush())
            assertEquals(before + 1, com.google.firebase.FirebaseApp.getApps(context).size)
        } finally {
            de.swovo.opendesk.core.push.FcmConfig.override = null
            com.google.firebase.FirebaseApp.getApps(context).forEach { runCatching { it.delete() } }
        }
    }

    @Test fun aDemoCacheFolderLeftByAProcessDeathIsSweptAndNothingElseInTheCacheIs() {
        val stale = File(context.cacheDir, "demo-stale-1/attachments").also { it.mkdirs() }.also { File(it, "a.txt").writeText("left behind") }
        val keep = File(context.cacheDir, "attachments").also { it.mkdirs() }.also { File(it, "keep.txt").writeText("a real attachment") }
        try {
            DemoEnvironment.sweep(context)
            assertFalse("the stale demo folder is gone", File(context.cacheDir, "demo-stale-1").exists())
            assertTrue("the real attachments are not touched", File(keep, "keep.txt").exists())
        } finally { stale.parentFile?.deleteRecursively(); keep.deleteRecursively() }
    }

    @Test fun theApplicationSweepsBeforeItBuildsAnyContainerAndTheScreenRefusesAFileInTheDemo() {
        val app = File(demoRoot, "OpendeskApp.kt").readText()
        assertTrue("the sweep runs first", app.indexOf("DemoEnvironment.sweep(this)") in 0 until app.indexOf("real = AppContainer(this)"))
        val ticket = File(demoRoot, "app/TicketSection.kt").readText()
        val refuse = ticket.indexOf("container.env.isDemo) { notice = demoFilesOff")
        assertTrue("a file is refused in the demo before it is downloaded or shared", refuse > 0 && refuse < ticket.indexOf("ShareAttachment.intent(context"))
    }
}
