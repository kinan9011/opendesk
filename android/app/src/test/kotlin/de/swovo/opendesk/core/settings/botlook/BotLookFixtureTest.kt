package de.swovo.opendesk.core.settings.botlook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * The renderer's twin test: the Kotlin scene gives byte for byte the SVG the Go renderer (`internal/ai/bots/render.go`) and the web renderer (`web/src/lib/botlook.ts`) give for the shared
 * fixtures (`web/src/lib/botlook.fixtures.json`), and its parts table is the Go and the web table verbatim. The sources are found from the repository root and a missing file FAILS the test (it never
 * skips), so a change of the table or of the scene logic on either side, or a checkout without them, is red.
 */
class BotLookFixtureTest {
    companion object {
        fun repo(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "internal/ai/bots/render.go").isFile) return dir
                dir = dir.parentFile
            }
            fail("the repository root (internal/ai/bots/render.go) was not found from " + System.getProperty("user.dir"))
            error("unreachable")
        }

        fun file(rel: String): File = File(repo(), rel).also { if (!it.isFile) fail("missing $rel") }
    }

    @Test fun everyFixtureSvgIsByteIdentical() {
        val fixtures: JsonArray = Json.parseToJsonElement(file("web/src/lib/botlook.fixtures.json").readText()).jsonArray
        assertEquals("the shared fixtures changed size: update the twins together", 64, fixtures.size)
        var emoji = 0
        var image = 0
        fixtures.forEachIndexed { i, f ->
            val o = f.jsonObject
            val look = BotLooks.parse(o["look"])
            assertNotNull("fixture $i does not parse: ${BotLooks.problem(o["look"])}", look)
            assertEquals("fixture $i", (o["svg"] as JsonPrimitive).content, BotSvg.of(look!!))
            if (look.kind == "emoji") emoji++
            if (look.kind == "image") image++
        }
        assertTrue("the fixtures cover an emoji look and an image look", emoji >= 1 && image >= 1)
    }

    @Test fun thePartsTableEqualsTheGoTable() {
        val go = tableOf(file("internal/ai/bots/render.go").readLines(), start = "var parts = map[string]string{", entry = Regex("""^\s*"(\w+)":\s+"([^"]+)",\s*$"""))
        assertEquals(go, BotParts.all)
    }

    @Test fun thePartsTableEqualsTheWebTable() {
        val web = tableOf(file("web/src/lib/botlook.ts").readLines(), start = "const PARTS = {", entry = Regex("""^\s*(\w+):\s+"([^"]+)",\s*$"""))
        assertEquals(web, BotParts.all)
    }

    @Test fun everyPartOfTheTableIsDrawnByTheFixturesOrNamedByTheScene() {
        // a part nobody draws would be dead weight in the table: every key is used by some look of the allow-lists
        val used = mutableSetOf<String>()
        for (shape in BotLooks.SHAPES) for (eyes in BotLooks.EYES) for (mouth in BotLooks.MOUTHS) for (acc in BotLooks.ACCESSORIES) for (bg in BotLooks.BACKGROUNDS) {
            val s = BotScenes.of(BotLooks.OLLIE.copy(shape = shape, eyes = eyes, mouth = mouth, accessory = acc, background = bg, blush = true, fill = BotFill("solid", "#ffffff", "#ffffff")))
            s.background?.let { used += it.part }
            used += s.body
            for (l in s.features + s.eyes + s.mouth + s.accessory) used += l.part
        }
        assertEquals(BotParts.all.keys, used)
    }

    private fun tableOf(lines: List<String>, start: String, entry: Regex): Map<String, String> {
        val from = lines.indexOfFirst { it.trim() == start }
        if (from < 0) fail("the table '$start' was not found")
        val out = LinkedHashMap<String, String>()
        for (line in lines.drop(from + 1)) {
            if (line.trim().startsWith("}")) break
            val m = entry.matchEntire(line) ?: continue
            out[m.groupValues[1]] = m.groupValues[2]
        }
        assertTrue("no parts found in '$start'", out.size > 40)
        return out
    }
}
