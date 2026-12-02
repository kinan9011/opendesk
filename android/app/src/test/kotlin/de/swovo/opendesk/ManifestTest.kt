package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The manifest's links and exposure, read from its text. */
class ManifestTest {
    private val manifest = (File("src/main/AndroidManifest.xml").takeIf { it.exists() } ?: File("app/src/main/AndroidManifest.xml")).readText()
    private val filters = Regex("""<intent-filter\b[^>]*>.*?</intent-filter>""", RegexOption.DOT_MATCHES_ALL).findAll(manifest).map { it.value }.toList()

    private fun data(filter: String) = Regex("""<data\b([^>]*)/>""").findAll(filter).map { m ->
        Regex("""android:(\w+)="([^"]*)"""").findAll(m.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
    }.toList()

    @Test fun deepLinkFilters() {
        val browsable = filters.filter { "android.intent.category.BROWSABLE" in it }
        assertEquals("callback, open links, App Links", 3, browsable.size)
        val all = browsable.flatMap(::data)
        // Only these schemes and hosts, nothing wild.
        assertEquals(setOf("opendesk", "https"), all.mapNotNull { it["scheme"] }.toSet())
        assertEquals(setOf("auth", "open", "app.opendesk.sh"), all.mapNotNull { it["host"] }.toSet())
        assertFalse(all.any { it["host"]?.contains('*') == true })
        val callback = browsable.first { data(it).any { d -> d["host"] == "auth" } }
        assertEquals(listOf(mapOf("scheme" to "opendesk", "host" to "auth", "path" to "/callback")), data(callback))
        val open = browsable.first { data(it).any { d -> d["host"] == "open" } }
        assertEquals(listOf(mapOf("scheme" to "opendesk", "host" to "open")), data(open))
    }

    @Test fun onlyCloudsAppLinksAreAutoVerified() {
        val verified = filters.filter { "android:autoVerify=\"true\"" in it }
        assertEquals(1, verified.size)
        val entries = data(verified.single())
        assertEquals(listOf(mapOf("scheme" to "https", "host" to "app.opendesk.sh")), entries.filter { it["scheme"] != null || it["host"] != null })
        val prefixes = entries.mapNotNull { it["pathPrefix"] }
        assertTrue(prefixes.isNotEmpty() && prefixes.all { it.startsWith("/") })
        assertEquals("every other data element is only a path", entries.size - 1, prefixes.size)
    }

    @Test fun theActivityIsSingleTaskAndNothingElseIsExported() {
        assertTrue(manifest.contains("android:launchMode=\"singleTask\""))
        val exported = Regex("""<(activity|service|receiver|provider)\b[^>]*android:exported="true"[^>]*>""").findAll(manifest).map { it.groupValues[1] }.toList()
        assertEquals(listOf("activity"), exported)
        assertTrue(manifest.contains("android:usesCleartextTraffic=\"false\""))
        assertFalse(manifest.contains("android:debuggable"))
    }

    @Test fun noPlainHttpLink() {
        assertFalse(Regex("""android:scheme="http"""").containsMatchIn(manifest))
    }
}
