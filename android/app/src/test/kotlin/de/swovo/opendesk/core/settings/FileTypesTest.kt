package de.swovo.opendesk.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class FileTypesTest {
    private fun goFile(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) { File(dir, "internal/helpdesk/hd/filetypes.go").takeIf { it.isFile }?.let { return it }; dir = dir.parentFile }
        fail("the repository root (internal/helpdesk/hd/filetypes.go) was not found from " + System.getProperty("user.dir"))
        error("unreachable")
    }

    /** Fails (never skips) when the Go file is missing: the catalog is the server's, and a copy that drifts sends ids the server refuses. */
    @Test fun theCatalogIsTheServersIdsInTheServersOrder() {
        val go = Regex("""\{ID: "([a-z0-9]+)", Group: "([a-z]+)"""").findAll(goFile().readText()).map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertTrue("the Go table was read", go.size >= 20)
        assertEquals(go.map { it.first }, FileTypes.ids)
        assertEquals("each id is in the group the server gives it", go.map { it.second }, FileTypes.all.map { it.group.lowercase().removeSuffix("s").let { g -> when (g) { "image" -> "image"; "document" -> "document"; "spreadsheet" -> "spreadsheet"; "presentation" -> "presentation"; "archive" -> "archive"; else -> g } } })
    }

    @Test fun everyTypeHasAReadableTitleAndAnUnknownIdIsShownByItsOwnName() {
        assertEquals("Images: PNG", FileTypes.title("png")); assertEquals("MYSTERY", FileTypes.title("mystery"))
    }

    @Test fun noTypeMeansAnyFileButAProgramSaidInWords() { assertTrue(FileTypes.ANY.contains("program or a script")) }
}
