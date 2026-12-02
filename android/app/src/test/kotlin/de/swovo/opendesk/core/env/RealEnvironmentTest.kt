package de.swovo.opendesk.core.env

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import de.swovo.opendesk.app.AppEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** The real environment is what the container used to build by hand; the container reads it from nowhere else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealEnvironmentTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val root = File("src/main").takeIf { it.isDirectory }?.let { File(it, "kotlin/de/swovo/opendesk") } ?: File("app/src/main/kotlin/de/swovo/opendesk")

    @Test fun theRealEnvironmentIsNotADemoAndUsesTheApiClientsHttpShape() {
        val env = AppEnvironment.real(context)
        assertFalse(env.isDemo)
        assertNull(env.http.cache)
        assertFalse(env.http.followRedirects)
        assertFalse(env.http.followSslRedirects)
        assertEquals(File(context.cacheDir, "attachments"), env.attachmentsDir)
    }

    @Test fun theContainerBuildsNoRealWorldObjectItself() {
        val container = File(root, "app/AppContainer.kt").readText()
        for (forbidden in listOf("apiHttpClient(", "keystore(", "AndroidKeyStore", "preferencesDataStoreFile", "PhoenixSocket(", "FirebaseBootstrap.init(", "PreferenceDataStoreFactory")) {
            assertFalse("AppContainer must read $forbidden from the environment", forbidden in container)
        }
        val env = File(root, "app/AppEnvironment.kt").readText()
        for (needed in listOf("apiHttpClient(", "AesGcmBox.keystore(", "preferencesDataStoreFile(\"vault\")", "preferencesDataStoreFile(\"prefs\")", "PhoenixSocket(", "FirebaseBootstrap.init(")) {
            assertTrue("the real environment builds $needed", needed in env)
        }
    }
}
