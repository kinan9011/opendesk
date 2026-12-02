package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What a release is, read from the files that make it: no backup of what the app stores, no cleartext and no user-installed
 * CA, only the permissions the app uses, an activity that lives through a rotation or a fold, and code and resources that
 * are shrunk. The built output is checked by `android/scripts/check-release.sh`.
 */
class ReleasePolicyTest {
    private val app = File("src").takeIf { it.isDirectory }?.let { File(".") } ?: File("app")
    private val main = File(app, "src/main")
    private val manifest = File(main, "AndroidManifest.xml").readText()
    private fun xml(name: String) = File(main, "res/xml/$name.xml").readText()
    private val gradle = File(app, "build.gradle.kts").readText()

    @Test fun noBackupAndEveryExtractionDomainIsExcluded() {
        assertTrue("android:allowBackup=\"false\"" in manifest)
        assertTrue("android:fullBackupContent=\"false\"" in manifest)
        assertTrue("android:dataExtractionRules=\"@xml/data_extraction_rules\"" in manifest)
        val rules = xml("data_extraction_rules")
        assertFalse("nothing may be included", "<include" in rules)
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = Regex("<$section>(.*?)</$section>", RegexOption.DOT_MATCHES_ALL).find(rules)?.groupValues?.get(1) ?: error("no $section section")
            for (domain in listOf("root", "file", "database", "sharedpref", "external")) assertTrue("$section excludes $domain", "<exclude domain=\"$domain\"" in body)
        }
    }

    @Test fun theNetworkSecurityConfigForbidsCleartextAndUserCertificates() {
        assertTrue("android:networkSecurityConfig=\"@xml/network_security_config\"" in manifest)
        assertTrue("android:usesCleartextTraffic=\"false\"" in manifest)
        val config = xml("network_security_config")
        assertTrue("<base-config cleartextTrafficPermitted=\"false\"" in config)
        assertTrue("<certificates src=\"system\"" in config)
        assertFalse("no user-installed CA", "src=\"user\"" in config)
        assertFalse("no domain exception in a release", "<domain-config" in config)
        assertFalse("no pinning shortcut or debug override", "debug-overrides" in config)
    }

    @Test fun theDebugBuildAloneMayTalkPlainHttpToTheDevelopmentMachine() {
        val debug = File(app, "src/debug/res/xml/network_security_config_debug.xml").readText()
        val hosts = Regex("<domain includeSubdomains=\"false\">([^<]+)</domain>").findAll(debug).map { it.groupValues[1] }.toList()
        assertEquals(listOf("localhost", "10.0.2.2"), hosts)
        assertFalse("the release config never mentions a development host", "10.0.2.2" in xml("network_security_config") || "localhost" in xml("network_security_config"))
    }

    @Test fun releaseShrinksCodeAndResourcesAndIsNotDebuggable() {
        val release = Regex("release \\{(.*?)\\n        \\}", RegexOption.DOT_MATCHES_ALL).find(gradle)?.groupValues?.get(1) ?: error("no release block")
        assertTrue("isMinifyEnabled = true" in release)
        assertTrue("isShrinkResources = true" in release)
        assertTrue("proguard-android-optimize.txt" in release && "proguard-rules.pro" in release)
        assertFalse("isDebuggable = true" in release)
        assertFalse("signingConfigs.getByName(\"debug\")" in gradle)
        assertFalse("android:debuggable" in manifest)
    }

    @Test fun theOnlyPermissionsAreTheOnesTheAppUsesAndEachIsJustified() {
        val declared = Regex("<uses-permission android:name=\"([^\"]+)\"").findAll(manifest).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("android.permission.INTERNET", "android.permission.POST_NOTIFICATIONS"), declared)
        val why = File(app, "../play/permissions.md").readText()
        for (permission in declared) assertTrue("$permission is justified in android/play/permissions.md", permission in why)
    }

    @Test fun theActivityLivesThroughARotationAndAFoldAndIsNotLocked() {
        val activity = Regex("<activity\\b(.*?)>", RegexOption.DOT_MATCHES_ALL).find(manifest)?.groupValues?.get(1) ?: error("no activity")
        val changes = Regex("android:configChanges=\"([^\"]+)\"").find(activity)?.groupValues?.get(1)?.split('|')?.toSet() ?: emptySet()
        for (needed in listOf("orientation", "screenSize", "smallestScreenSize", "screenLayout", "density", "uiMode", "keyboardHidden")) assertTrue("configChanges has $needed", needed in changes)
        assertTrue("android:resizeableActivity=\"true\"" in activity)
        assertFalse("no orientation lock", "screenOrientation" in activity)
    }

    @Test fun thePushServiceAndTheReceiverAreNotExportedAndNoFirebaseDataCollectionIsOn() {
        assertTrue(Regex("<service[^>]*FcmService[^>]*android:exported=\"false\"", RegexOption.DOT_MATCHES_ALL).containsMatchIn(manifest))
        assertTrue("firebase_analytics_collection_deactivated\" android:value=\"true\"" in manifest)
        assertTrue("firebase_messaging_auto_init_enabled\" android:value=\"false\"" in manifest)
    }

    @Test fun theReleaseScriptFailsOnCiWhenAToolIsMissingAndChecksTheBundleItsFileCheckerRunsAndTheMustSurviveModels() {
        val sh = File(app, "../scripts/check-release.sh").readText()
        assertTrue("strict on CI", "strict=1" in sh && "CHECK_RELEASE_STRICT" in sh)
        assertTrue("a skipped check is a failure when strict", "skip() { if [ \"\$strict\" = 1 ]; then echo \"FAIL" in sh)
        assertTrue("the uploaded bundle is inspected", "check_release.py\" bundle" in sh)
        assertTrue("the serializers, with the models the demo and the app decode", "check_release.py\" serializers" in sh && "core.model.Ticket" in sh && "core.model.AuthResult" in sh)
        assertTrue("the exported components", "check_release.py\" components" in sh)
    }
}
