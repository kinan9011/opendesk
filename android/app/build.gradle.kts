import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// A release is signed only when the whole upload key is configured (CI secrets or a local
// environment); without it `assembleRelease` and `bundleRelease` produce unsigned output.
val releaseKeystore: String? = System.getenv("ANDROID_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
val releaseKeystorePassword: String? = System.getenv("ANDROID_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseKeyAlias: String? = System.getenv("ANDROID_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val releaseKeyPassword: String? = System.getenv("ANDROID_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseSigned = listOf(releaseKeystore, releaseKeystorePassword, releaseKeyAlias, releaseKeyPassword).all { it != null }

// The Firebase project of the app build (contracts/native.md "Push (Android)"): four public client
// values from Gradle properties or the environment, never from a file in the repository. Unset, the
// app builds and runs with push off.
fun fcmValue(name: String): String {
    val value = (findProperty(name) as String?)?.takeIf { it.isNotBlank() } ?: System.getenv(name)?.takeIf { it.isNotBlank() } ?: ""
    require(Regex("^[A-Za-z0-9_:.-]*$").matches(value)) { "$name has characters a Firebase client value never has" }
    return value
}

android {
    namespace = "de.swovo.opendesk"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.swovo.opendesk"
        minSdk = 28
        targetSdk = 36
        versionCode = (findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (findProperty("versionName") as String?) ?: "0.0.0-dev"
        for (name in listOf("FCM_API_KEY", "FCM_APP_ID", "FCM_PROJECT_ID", "FCM_SENDER_ID")) {
            buildConfigField("String", name, "\"${fcmValue(name)}\"")
        }
    }

    signingConfigs {
        if (releaseSigned) {
            create("release") {
                storeFile = file(releaseKeystore!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigned) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        // Version checks reach the network; the toolchain is pinned on purpose.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
        // targetSdk is 36 on purpose; it moves with Google Play's target API requirement.
        disable += "OldTargetApi"
    }
}

// Robolectric downloads its Android jar into a local Maven repository: the Gradle home's
// `robolectric` directory (always writable, where ~/.m2 may not be), or ROBOLECTRIC_REPO
// (the first run then needs network).
val robolectricRepo: String = System.getenv("ROBOLECTRIC_REPO")?.takeIf { it.isNotBlank() }
    ?: gradle.gradleUserHomeDir.resolve("robolectric").absolutePath
tasks.withType<Test>().configureEach {
    // Robolectric and Compose tests hold many classes and windows at once.
    maxHeapSize = "2g"
    systemProperty("maven.repo.local", robolectricRepo)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation.suite)
    implementation(libs.compose.material3.adaptive.layout)
    implementation(libs.compose.material3.adaptive.navigation)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.haze)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.browser)
    // Draws the authenticator's setup code on the device (memory only): pure Java, no Android code.
    implementation(libs.zxing.core)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play)
    implementation(libs.firebase.messaging)
    // Play services bring an old Fragment; the activity-result API needs 1.3 or newer.
    constraints {
        implementation(libs.androidx.fragment) { because("an older Fragment from Play services breaks registerForActivityResult") }
    }
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
