package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The Android workflow: the Play upload runs only for a version tag and only when its secrets exist, and never shows one. */
class WorkflowPolicyTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, ".github/workflows/android.yml").exists() }
    private val text = File(root, ".github/workflows/android.yml").readText()
    private val lines = text.lines()
    private val code = lines.filterNot { it.trim().startsWith("#") }.joinToString("\n")

    private val secrets = listOf("ANDROID_KEYSTORE_BASE64", "ANDROID_KEYSTORE_PASSWORD", "ANDROID_KEY_ALIAS", "ANDROID_KEY_PASSWORD", "PLAY_SERVICE_ACCOUNT_JSON")

    @Test fun everyActionIsPinnedToACommit() {
        val uses = Regex("""uses:\s*(\S+)""").findAll(code).map { it.groupValues[1] }.toList()
        assertTrue(uses.size >= 6)
        for (u in uses) assertTrue("$u is pinned to a 40 character commit", Regex("""@[0-9a-f]{40}$""").containsMatchIn(u))
    }

    @Test fun theTriggersAreTagsADispatchAndACallNeverAPullRequestTarget() {
        assertTrue("tags: [\"v*\"]" in code && "workflow_dispatch" in code && "workflow_call" in code)
        assertFalse("pull_request_target" in code)
        assertTrue(Regex("""permissions:\s*\n\s*contents: read""").containsMatchIn(code))
    }

    @Test fun thePlayJobNeedsTheCheckRunsOnlyForAVersionTagAndIsGatedOnEverySecret() {
        assertTrue("needs: check" in code)
        assertTrue("if: github.event_name == 'push' && startsWith(github.ref, 'refs/tags/v')" in code)
        val gate = code.substringAfter("name: Check the upload secrets").substringBefore("name: Check the version")
        for (s in secrets) assertTrue("the gate checks $s", s in gate)
        assertTrue("run=false" in gate && "run=true" in gate)
        assertTrue("every later step waits for the gate", code.substringAfter("name: Check the version").lines().count { it.contains("steps.gate.outputs.run == 'true'") } >= 6)
    }

    /** The text of every `run:` block (one line, or the indented lines after `run: |`), as (first line number, lines). */
    private fun runBlocks(): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val m = Regex("""^(\s*)(?:- )?run:\s*(.*)$""").find(l)
            if (m == null) { i++; continue }
            val indent = m.groupValues[1].length
            val rest = m.groupValues[2]
            if (rest.startsWith("|") || rest.startsWith(">")) {
                val block = mutableListOf<String>()
                i++
                while (i < lines.size && (lines[i].isBlank() || lines[i].length - lines[i].trimStart().length > indent)) { block += lines[i]; i++ }
                out += block
            } else { out += listOf(rest); i++ }
        }
        return out
    }

    private val secretNames: Set<String> get() = lines.mapNotNull { Regex("""^\s*(\w+):\s*\$\{\{\s*secrets\.\w+\s*\}\}\s*$""").find(it)?.groupValues?.get(1) }.toSet() + secrets

    @Test fun aSecretIsNeverPutInARunLineEchoedPrintedOrTracedAndOnlyThePresenceAndTheKeystoreDecodeReadOne() {
        val names = secretNames
        assertTrue(names.size >= 5)
        val blocks = runBlocks()
        assertTrue("the workflow has run blocks", blocks.sumOf { it.size } > 20)
        for (line in blocks.flatten()) {
            val l = line.trim()
            if (l.startsWith("#") || l.isEmpty()) continue
            // No expression of any kind is written into script text: it is expanded before the shell runs (a secret is printed by a trace, an event field such as a
            // commit message or a branch name becomes script). Values reach a script as environment variables only.
            assertFalse("an expression in a run line: $l", "\${{" in l)
            // No command that shows the environment or every command that runs.
            assertFalse("a trace or an environment dump in a run line: $l", Regex("""(^|[;&|]\s*)(set\s+(-\w*x\w*|-o\s+xtrace)|printenv|env|declare\s+-p|export\s+-p|bash\s+-x|sh\s+-x)(\s|$)""").containsMatchIn(l) || "xtrace" in l)
            // A secret's name appears only in the presence check and the one decode that writes the key to a file.
            val mentions = names.any { n -> "\$$n" in l || "\${$n}" in l || "\${!name}" in l }
            if (mentions) assertTrue("a secret is read only by the presence check or the keystore decode: $l", l.startsWith("[ -n \"\${!name}\" ]") || missingLoop(l) || l == "printf '%s' \"\$KEYSTORE_BASE64\" | base64 --decode > \"\$keystore\"")
            // Nothing prints or sends a variable that holds a value the step was handed.
            if (Regex("""^(echo|printf|cat|tee|curl|wget)\b""").containsMatchIn(l) && !l.contains("| base64 --decode >")) for (n in names) assertFalse("$l prints $n", "\$$n" in l || "\${$n}" in l)
        }
        for (line in lines) {
            val l = line.trim()
            if (l.startsWith("#")) continue
            if (!l.startsWith("env:") && Regex("""\$\{\{\s*secrets\.""").containsMatchIn(l)) assertTrue("a secret is only handed over as an environment value or an input: $l", Regex("""^\w+:\s*\$\{\{\s*secrets\.\w+\s*\}\}$""").matches(l))
        }
        val gate = code.substringAfter("name: Check the upload secrets").substringBefore("name: Check the version")
        assertTrue("[ -n \"\${!name}\" ]" in gate && !Regex("""echo[^\n]*\$\{!name\}""").containsMatchIn(gate))
    }

    private fun missingLoop(l: String) = l.startsWith("for name in ") && l.endsWith("; do")

    @Test fun thePlayJobBuildsTheSignedReleaseAndInspectsThatBuildBeforeTheUpload() {
        val play = code.substringAfter("  play:")
        assertTrue("the release APK is built next to the bundle that is uploaded", Regex("""\./gradlew assembleRelease bundleRelease""").containsMatchIn(play))
        val inspect = play.indexOf("scripts/check-release.sh \"\$GITHUB_RUN_NUMBER\" \"\$VERSION_NAME\"")
        val upload = play.indexOf("uses: r0adkll/upload-google-play")
        assertTrue("the signed build is inspected with its own version", inspect > 0)
        assertTrue("and before the upload", inspect < upload)
        val step = play.substring(play.lastIndexOf("- name:", inspect), upload)
        assertTrue("the inspection waits for the gate", "steps.gate.outputs.run == 'true'" in step)
        assertFalse("the inspection is handed no secret", "secrets." in step)
        assertTrue("the signed build has the FCM values, so a regression that only shows with them is the one inspected", "FCM_API_KEY" in play.substring(0, inspect))
    }

    @Test fun theVersionComesFromTheTagAndTheRunNumberAndTheKeystoreIsRemoved() {
        assertTrue("version=\${VERSION#v}" in code && "-PversionCode=\"\$GITHUB_RUN_NUMBER\" -PversionName=\"\$VERSION_NAME\"" in code)
        assertTrue(Regex("""\^\[0-9\]\+\\\.\[0-9\]\+\\\.\[0-9\]\+""").containsMatchIn(code))
        assertTrue("rm -f \"\$keystore\"" in code && "chmod 600" in code && "RUNNER_TEMP" in code)
    }

    @Test fun theCheckJobBuildsReleaseAndRunsTheReleaseCheck() {
        val check = code.substringAfter("  check:").substringBefore("  play:")
        assertTrue("./gradlew assembleDebug lint testDebugUnitTest" in check)
        assertTrue("assembleRelease" in check && "scripts/check-release.sh" in check)
        assertEquals("no secret reaches the check job", false, "secrets." in check)
    }

    @Test fun theUploadIsTheBetaTrackForAPrereleaseAndProductionForARelease() {
        assertTrue("mappingFile:" in code && "releaseFiles: android/app/build/outputs/bundle/release/app-release.aab" in code)
        assertTrue("the track is the one the version chose", "track: \${{ env.TRACK }}" in code)
        assertTrue("a prerelease (a '-' in the version) is beta, anything else production", "case \"\$version\" in *-*) echo \"TRACK=beta\" ;; *) echo \"TRACK=production\" ;; esac >> \"\$GITHUB_ENV\"" in code)
        assertFalse("no track is chosen by name next to the upload", "track: internal" in code || "track: production" in code || "track: beta" in code)
    }

    @Test fun theSignedApkIsAttachedToTheReleaseByAJobThatMayWriteIt() {
        val play = code.substringAfter("  play:")
        assertTrue("contents: write" in play.substringBefore("steps:"))
        assertEquals("only the play job may write", 1, Regex("""contents: write""").findAll(code).count())
        val step = play.substringAfter("name: Attach the APK to the release")
        assertTrue("steps.gate.outputs.run == 'true'" in play.substringAfter("name: Attach the APK to the release").substringBefore("run:"))
        assertTrue("gh release upload \"\$VERSION\"" in step && "--clobber" in step)
        assertTrue("the APK is the signed release build", "app/build/outputs/apk/release/app-release.apk" in step)
        assertTrue("the token is the workflow's own, never a secret", "GH_TOKEN: \${{ github.token }}" in step)
    }
}
