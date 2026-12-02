package de.swovo.opendesk.core.push

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import de.swovo.opendesk.BuildConfig
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Where the app gets its push registration token; the Firebase one below, or a test's. */
interface PushTokenSource {
    suspend fun token(): String?
}

/**
 * The Firebase project of this app build: four public client values supplied when the app is
 * built (Gradle properties or the environment), never read from a file in the repository. All
 * four, or push is off.
 */
data class FcmConfig(val apiKey: String, val appId: String, val projectId: String, val senderId: String) {
    val isComplete: Boolean get() = listOf(apiKey, appId, projectId, senderId).all { it.isNotBlank() }

    fun options(): FirebaseOptions = FirebaseOptions.Builder()
        .setApiKey(apiKey).setApplicationId(appId).setProjectId(projectId).setGcmSenderId(senderId).build()

    companion object {
        /** A test's stand-in for the build's values, so a unit test can behave as a build that has them; production never sets it (`internal`: only this module's tests can). */
        @Volatile internal var override: FcmConfig? = null

        fun fromBuild() = override ?: FcmConfig(BuildConfig.FCM_API_KEY, BuildConfig.FCM_APP_ID, BuildConfig.FCM_PROJECT_ID, BuildConfig.FCM_SENDER_ID)
    }
}

object FirebaseBootstrap {
    /** Starts Firebase with the build's values; false, and nothing started, when they are not all set. Safe to call again. */
    fun init(context: Context, config: FcmConfig = FcmConfig.fromBuild()): Boolean {
        if (!config.isComplete) return false
        if (FirebaseApp.getApps(context).isEmpty()) FirebaseApp.initializeApp(context, config.options())
        return true
    }
}

class FirebaseTokenSource : PushTokenSource {
    override suspend fun token(): String? = suspendCancellableCoroutine { cont ->
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (cont.isActive) cont.resume(task.result?.takeIf { task.isSuccessful })
            }
        } catch (_: IllegalStateException) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
