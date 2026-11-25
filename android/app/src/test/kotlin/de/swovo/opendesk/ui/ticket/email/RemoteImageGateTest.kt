package de.swovo.opendesk.ui.ticket.email

import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteImageGateTest {
    @Test fun perMessageAndNeverPersisted() {
        val gate = RemoteImageGate()
        assertEquals(ImageMode.OwnOnly, gate.mode("m1"))
        gate.allow("m1")
        assertEquals(ImageMode.All, gate.mode("m1"))
        assertEquals("another message stays held back", ImageMode.OwnOnly, gate.mode("m2"))
        gate.clear()
        assertEquals("closing the ticket forgets the tap", ImageMode.OwnOnly, gate.mode("m1"))
    }

    @Test fun nothingOfTheGateReachesStorage() {
        val sources = java.io.File("src/main/kotlin/de/swovo/opendesk/ui/ticket/email").takeIf { it.isDirectory } ?: java.io.File("app/src/main/kotlin/de/swovo/opendesk/ui/ticket/email")
        val text = java.io.File(sources, "RemoteImageGate.kt").readText()
        for (bad in listOf("DataStore", "SharedPreferences", "Prefs", "rememberSaveable", "File(")) assertEquals(bad, false, bad in text.lines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("/") }.joinToString("\n"))
    }
}
