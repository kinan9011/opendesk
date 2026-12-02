package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * `android/scripts/check_release.py` (what `check-release.sh` runs over a release build) is run here on small made-up inputs, so each of
 * its checks is shown to be able to fail: a stripped serializer, a model it does not see, an exported activity alias, a bundle with the
 * wrong version, and a missing tool under strict mode.
 */
class CheckReleaseScriptTest {
    private val scripts = listOf("../scripts", "scripts", "android/scripts").map { File(it) }.first { File(it, "check_release.py").isFile }
    private val script = File(scripts, "check_release.py")

    private fun run(vararg args: String): Pair<Int, String> {
        val p = ProcessBuilder(listOf("python3", script.absolutePath) + args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue("the script finished", p.waitFor(60, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    private fun tmp(): File = Files.createTempDirectory("check-release").toFile().also { it.deleteOnExit() }

    private fun source(vararg files: Pair<String, String>): File {
        val dir = tmp()
        for ((name, text) in files) File(dir, name).also { it.parentFile.mkdirs() }.writeText(text)
        return dir
    }

    private fun mapping(vararg classes: String): File = File(tmp(), "mapping.txt").also { f -> f.writeText(classes.joinToString("\n") { "$it -> a.b:\n    int x -> a" } + "\n") }

    private val model = """
        package demo.m

        import kotlinx.serialization.Serializable

        @Serializable data class OneLine(val a: Int)
        @Serializable
        data class Multi(val a: Int)
        @Serializable
        enum class Kind { A, B }
        @Serializable
        object Single
        @Serializable
        sealed class Shape {
            @Serializable
            data class Circle(val r: Int) : Shape()
        }
    """.trimIndent()

    @Test fun everyKeptModelKeepsItsSerializerAndEnumsObjectsAndSealedParentsNeedNone() {
        val src = source("a/Model.kt" to model)
        val ok = mapping("demo.m.OneLine", "demo.m.OneLine\$\$serializer", "demo.m.Multi", "demo.m.Multi\$\$serializer", "demo.m.Kind", "demo.m.Single", "demo.m.Shape", "demo.m.Shape\$Circle", "demo.m.Shape\$Circle\$\$serializer")
        val (code, out) = run("serializers", src.path, ok.path, "-", "0")
        assertEquals(out, 0, code)
        assertTrue(out, "OneLine" !in out.lines().filter { it.startsWith("FAIL") }.joinToString())
    }

    @Test fun aKeptModelWithoutItsSerializerFailsWhetherItIsOneLineMultiLineOrNested() {
        val src = source("a/Model.kt" to model)
        for (stripped in listOf("demo.m.OneLine", "demo.m.Multi", "demo.m.Shape\$Circle")) {
            val classes = listOf("demo.m.OneLine", "demo.m.Multi", "demo.m.Kind", "demo.m.Single", "demo.m.Shape", "demo.m.Shape\$Circle").flatMap { c -> if (c in listOf("demo.m.Kind", "demo.m.Single", "demo.m.Shape") || c == stripped) listOf(c) else listOf(c, "$c\$\$serializer") }
            val (code, out) = run("serializers", src.path, mapping(*classes.toTypedArray()).path, "-", "0")
            assertEquals("$stripped\n$out", 1, code)
            assertTrue(out, out.lines().any { it.startsWith("FAIL") && stripped.substringAfterLast('.') in it })
        }
    }

    @Test fun aModelTheAppMustDecodeIsGoneIsAFailureNotAShrink() {
        val src = source("a/Model.kt" to model)
        val (code, out) = run("serializers", src.path, mapping("demo.m.Multi", "demo.m.Multi\$\$serializer").path, "-", "0", "demo.m.OneLine")
        assertEquals(out, 1, code)
        assertTrue(out, "demo.m.OneLine must survive" in out)
    }

    @Test fun aMissingMappingIsNotRunLocallyAndAFailureWhenStrict() {
        val src = source("a/Model.kt" to model)
        assertEquals(0, run("serializers", src.path, File(tmp(), "none.txt").path, "-", "0").first)
        assertEquals(1, run("serializers", src.path, File(tmp(), "none.txt").path, "-", "1").first)
    }

    private val tree = """
        N: android=http://schemas.android.com/apk/res/android
          E: manifest (line=2)
            E: application (line=5)
              E: activity (line=6)
                A: http://schemas.android.com/apk/res/android:name(0x01010003)="de.swovo.opendesk.MainActivity" (Raw: "de.swovo.opendesk.MainActivity")
                A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
              E: activity-alias (line=20)
                A: http://schemas.android.com/apk/res/android:name(0x01010003)="de.swovo.opendesk.Alias" (Raw: "de.swovo.opendesk.Alias")
                A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
    """.trimIndent()

    @Test fun anExportedActivityAliasIsSeenAndFails() {
        val f = File(tmp(), "tree.txt").also { it.writeText(tree) }
        val (code, out) = run("components", f.path)
        assertEquals(out, 1, code)
        assertTrue(out, "de.swovo.opendesk.Alias" in out)
    }

    @Test fun onlyTheLauncherActivityExportedPasses() {
        val f = File(tmp(), "tree.txt").also { it.writeText(tree.substringBefore("      E: activity-alias")) }
        assertEquals(0, run("components", f.path).first)
    }

    /** A protobuf manifest the way a bundle holds it: manifest > attributes versionCode and versionName (field 3 of the attribute is the raw text). */
    private fun varint(v: Int): ByteArray {
        var n = v; val out = mutableListOf<Byte>()
        while (n >= 0x80) { out += ((n and 0x7F) or 0x80).toByte(); n = n ushr 7 }
        out += n.toByte()
        return out.toByteArray()
    }
    private fun field(num: Int, bytes: ByteArray): ByteArray = byteArrayOf(((num shl 3) or 2).toByte()) + varint(bytes.size) + bytes
    private fun attr(name: String, value: String) = field(4, field(2, name.toByteArray()) + field(3, value.toByteArray()))
    private fun application(vararg attrs: Pair<String, String>) = field(5, field(1, field(3, "application".toByteArray()) + attrs.fold(ByteArray(0)) { acc, (k, v) -> acc + attr(k, v) }))
    private fun bundle(code: String, name: String, vararg appAttrs: Pair<String, String> = arrayOf("allowBackup" to "false", "usesCleartextTraffic" to "false")): File {
        val element = field(3, "manifest".toByteArray()) + attr("versionCode", code) + attr("versionName", name) + attr("package", "de.swovo.opendesk") + application(*appAttrs)
        val f = File(tmp(), "app.aab")
        ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("base/manifest/AndroidManifest.xml")); z.write(field(1, element)); z.closeEntry() }
        return f
    }

    @Test fun theBundleThatIsUploadedCarriesTheRequestedVersion() {
        assertEquals(0, run("bundle", bundle("7", "1.2.3").path, "7", "1.2.3").first)
        val (code, out) = run("bundle", bundle("6", "1.2.3").path, "7", "1.2.3")
        assertEquals(out, 1, code)
        assertTrue(out, "versionCode" in out)
        assertEquals(1, run("bundle", bundle("7", "9.9.9").path, "7", "1.2.3").first)
    }

    @Test fun aDebuggableBundleOrOneThatAllowsBackupFails() {
        val (code, out) = run("bundle", bundle("7", "1.2.3", "allowBackup" to "false", "usesCleartextTraffic" to "false", "debuggable" to "true").path, "7", "1.2.3")
        assertEquals(out, 1, code)
        assertTrue(out, "debuggable" in out)
        assertEquals(1, run("bundle", bundle("7", "1.2.3", "allowBackup" to "true", "usesCleartextTraffic" to "false").path, "7", "1.2.3").first)
    }

    private val withCompanion = """
        package demo.c

        import kotlinx.serialization.Serializable

        class Holder {
            companion object {
                @Serializable
                data class Inner(val a: Int)
            }
            companion object Named {
                @Serializable
                data class Other(val a: Int)
            }
        }
    """.trimIndent()

    @Test fun aModelNestedInACompanionObjectIsNamedAndItsSerializerIsChecked() {
        val src = source("a/Holder.kt" to withCompanion)
        val ok = mapping("demo.c.Holder", "demo.c.Holder\$Companion", "demo.c.Holder\$Companion\$Inner", "demo.c.Holder\$Companion\$Inner\$\$serializer", "demo.c.Holder\$Named", "demo.c.Holder\$Named\$Other", "demo.c.Holder\$Named\$Other\$\$serializer")
        assertEquals(run("serializers", src.path, ok.path, "-", "0").second, 0, run("serializers", src.path, ok.path, "-", "0").first)
        val lost = mapping("demo.c.Holder", "demo.c.Holder\$Companion", "demo.c.Holder\$Companion\$Inner", "demo.c.Holder\$Named", "demo.c.Holder\$Named\$Other", "demo.c.Holder\$Named\$Other\$\$serializer")
        val (code, out) = run("serializers", src.path, lost.path, "-", "0")
        assertEquals(out, 1, code)
        assertTrue(out, "demo.c.Holder\$Companion\$Inner is kept but its generated" in out)
        assertTrue("a named companion is a class of that name", "demo.c.Holder\$Named\$Other" !in out.lines().filter { it.startsWith("FAIL") }.joinToString())
        val lostNamed = mapping("demo.c.Holder", "demo.c.Holder\$Companion", "demo.c.Holder\$Companion\$Inner", "demo.c.Holder\$Companion\$Inner\$\$serializer", "demo.c.Holder\$Named", "demo.c.Holder\$Named\$Other")
        val (code2, out2) = run("serializers", src.path, lostNamed.path, "-", "0")
        assertEquals(out2, 1, code2)
        assertTrue(out2, "demo.c.Holder\$Named\$Other is kept but its generated" in out2)
    }
}
