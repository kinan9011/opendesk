package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Rules about the Agent settings sources (bots, behaviour, knowledge, procedures, tools, playground, tests), checked on the text. */
class AgentInvariantsTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val root = File(main, "kotlin/de/swovo/opendesk")
    private val pageNames = listOf("BotPages", "BotFace", "BotLookEditor", "BehaviourPages", "KnowledgePages", "ProcedurePages", "ToolPages", "PlaygroundPages", "AgentTestPages", "AgentOverviewPages", "PeerPages")
    private val agentFiles: List<File> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.filter { f ->
        val rel = f.relativeTo(root).path
        rel.startsWith("core/settings/agent/") || rel.startsWith("core/settings/botlook/") || rel.startsWith("core/stores/settings/agent/") ||
            (rel.startsWith("ui/settings/") && pageNames.any { rel.endsWith("/$it.kt") })
    }.toList()
    private fun text(file: File) = file.readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }.joinToString("\n")
    private fun rel(file: File) = file.relativeTo(root).path
    private fun offenders(match: (String) -> Boolean) = agentFiles.filter { match(text(it)) }.map(::rel)
    private fun file(path: String) = text(File(root, path))

    @Test fun theAgentSourcesWereFound() {
        assertTrue("the page files, the store files and the look renderer", agentFiles.size >= 30)
        for (n in pageNames) assertTrue("$n is checked", agentFiles.any { it.name == "$n.kt" })
    }

    @Test fun noImageIsEverLoadedAndNothingTouchesTheNetworkOutsideTheApiClient() {
        assertEquals(emptyList<String>(), offenders { Regex("""coil|AsyncImage|ImageRequest|BitmapFactory|ImageDecoder|URLConnection|HttpURLConnection|\bURL\(|openStream|OkHttpClient|painterResource""", RegexOption.IGNORE_CASE).containsMatchIn(it) })
    }

    @Test fun noNameIsEverLookedUpByTheAppsOwnValidation() {
        assertEquals(emptyList<String>(), offenders { Regex("""getByName|getAllByName|InetAddress\.|InetSocketAddress|Dns\b|\.lookup\(|parseNumericAddress""").containsMatchIn(it) })
    }

    @Test fun nothingIsLoggedOrPrinted() {
        assertEquals(emptyList<String>(), offenders { Regex("""\bLog\.|\bprintln\(|\bprint\(|Timber|printStackTrace|System\.(out|err)""").containsMatchIn(it) })
    }

    /**
     * These source rules are tripwires for the usual ways to break an invariant, not the proof of it. The real gates are the behavioural tests:
     * `ToolsStoreTest` (the secret is blank on send, never in state, the create asks for the sign-in check), `ToolPagesTest` (the box is a password box keyed by the server, a typed secret is blanked),
     * `PlaygroundStoreTest` and `PlaygroundPagesTest` (an answer is plain text, a source keeps no address, one answer at a time) and `AgentTestPagesTest.resultsAreShownAsPlainTextNeverRendered`.
     */
    @Test fun noAddressFromAnAnswerIsOpenedOrMadeALink() {
        assertEquals(emptyList<String>(), offenders { Regex("""LinkAnnotation|withLink|fromHtml|HtmlCompat|Html\.|ClickableText|UriHandler|LocalUriHandler|openUri|autoLink|Linkify|Uri\.parse|\.toUri\(|\bIntent\(|startActivity|addLink|SpanStyle\(textDecoration|WebView|loadDataWithBaseURL|loadData|loadUrl|AndroidView""").containsMatchIn(it) })
    }

    @Test fun theSignInAddressOfAToolServerIsNeverRequested() {
        assertEquals(emptyList<String>(), offenders { Regex("""oauth/start|oauth/|authorize_url|authorization_url""").containsMatchIn(it) })
    }

    @Test fun everyCredentialOfAToolServerIsAWriteOnlyBox() {
        val specs = file("core/stores/settings/agent/AgentSpecs.kt")
        for (key in listOf("auth.token", "auth.header_value")) assertTrue("$key is a SecretField", Regex("""SecretField\("${Regex.escape(key)}"""").containsMatchIn(specs))
        assertTrue("no plain text field holds a token or a header value", !Regex("""TextField\("auth\.(token|header_value)"""").containsMatchIn(specs))
        val store = file("core/stores/settings/agent/ToolsStore.kt")
        assertTrue("a create that carries a secret is flagged by the body's own secret keys", Regex("""val withSecret = \(body\["auth"\] as\? JsonObject\)\?\.let \{ a -> "token" in a \|\| "header_value" in a \} == true""").containsMatchIn(store))
        assertTrue("and that flag, nothing else, decides the sign-in check in the same expression", Regex("""if \(withSecret\) stepUp\.await\(bound\.workspaceCheck, createKey\) \{ call\(\) \} else call\(\)""").containsMatchIn(store))
        assertTrue("an edit that changes the address or the sign-in goes through it too", Regex("""signsIn = \{ body -> body\["url"\] != null \|\| body\["auth"\] != null \}""").containsMatchIn(specs))
    }

    @Test fun aBodyThatHoldsATokenIsNeverDigestedWithoutASalt() {
        assertEquals(emptyList<String>(), offenders { Regex("""Digest\.sha256\(body|sha256\(body""").containsMatchIn(it) })
        assertTrue("the create digests under the store's own salt", "saltedDigest(salt, body.toString())" in file("core/stores/settings/agent/ToolsStore.kt"))
    }

    @Test fun behaviourHasNoCreateControl() {
        val page = file("ui/settings/BehaviourPages.kt")
        assertTrue(!Regex("""\"(New|Add|Create)[ \"]""").containsMatchIn(page))
    }

    @Test fun noPlanIsNamedAndNoFeatureIsGatedOnOne() {
        assertEquals(emptyList<String>(), offenders { Regex("""\bPlan\.(Free|Pro|Team|Business|Collab)|plan\.name|"(free|pro|team|business)"|Upgrade""").containsMatchIn(it) })
    }

    @Test fun anHtmlAnswerIsOnlyEverAnArgumentOfThePlainTextStripper() {
        val offending = agentFiles.flatMap { f ->
            text(f).lines().filter { Regex("""_html|"html"|\.html\b""").containsMatchIn(it) }.filterNot { Regex("""answerText\w*\(.*(_html|"html")""").containsMatchIn(it) }.map { rel(f) + ": " + it.trim() }
        }
        assertEquals("every _html key is read as the argument of answerText( on the same line", emptyList<String>(), offending)
        assertTrue("and the stripper is used", agentFiles.any { Regex("""answerText\w*\(.*_html""").containsMatchIn(text(it)) })
    }

    @Test fun aRunThatSpendsBalanceIsAskedForWithTheCostNamed() {
        val tests = file("ui/settings/AgentTestPages.kt")
        assertTrue("running tests asks first and says it uses AI balance", "ConfirmPlan(" in tests && "\"Run\"" in tests && "AI balance" in tests)
        val play = file("ui/settings/PlaygroundPages.kt")
        assertTrue("the playground says each answer is charged", "charged to the AI balance" in play)
    }

    @Test fun everySpendingCallIsOneAtATimeInTheStore() {
        assertTrue("a playground send claims the store first", Regex("""claim\.compareAndSet\(false, true\)""").containsMatchIn(file("core/stores/settings/agent/PlaygroundStore.kt")))
        val tests = file("core/stores/settings/agent/AgentTestsStore.kt")
        assertTrue("a run start keeps its key for the same request", "startKey.forBody(" in tests && "sender.attempt" in tests)
    }

    @Test fun everyHandlerThatClosesARecordRegistersEscape() {
        for (p in listOf("ui/settings/BotPages.kt", "ui/settings/KnowledgePages.kt", "ui/settings/ProcedurePages.kt", "ui/settings/ToolPages.kt", "ui/settings/AgentTestPages.kt", "ui/settings/AgentOverviewPages.kt", "ui/settings/PeerPages.kt")) assertTrue("$p registers Escape", "EscapeCloses(" in file(p))
    }

    /** The questions, answers and instructions an overview shows or types are workspace data: memory only, never saveable, never in an intent, never in an idempotency key object, and the server's `href` of a step is never read. */
    @Test fun theOverviewKeepsWorkspaceTextInMemoryOnlyAndNeverUsesAnAddressOfAStep() {
        val store = file("core/stores/settings/agent/AgentOverviewStore.kt"); val page = file("ui/settings/AgentOverviewPages.kt"); val rules = file("core/settings/agent/OverviewRules.kt")
        for ((name, t) in listOf("store" to store, "page" to page, "rules" to rules)) {
            assertTrue("$name: nothing is saveable or put in an intent", !Regex("""rememberSaveable|SavedStateHandle|\bBundle\b|putExtra|SharedPreferences|DataStore|SealedStore""").containsMatchIn(t))
            assertTrue("$name never reads a step's address", !Regex("""["']href["']""").containsMatchIn(t))
        }
        assertTrue("the improve key is made from a salted digest, never from the body", Regex("""improveKey\.forBody\(ToolsStore\.saltedDigest\(salt, body\.toString\(\)\)\)""").containsMatchIn(store))
    }

    /** Agent-to-agent: the rules, the asks and what teammates asked are workspace data in memory only, and the only routes this page ever asks are the caller's own and the lists a picker needs. */
    @Test fun agentToAgentKeepsItsTextInMemoryOnlyAndAsksOnlyTheCallersOwnRoutes() {
        for (name in listOf("core/stores/settings/agent/PeerStore.kt", "ui/settings/PeerPages.kt", "core/settings/agent/PeerRules.kt", "core/stores/settings/PeopleChoices.kt")) {
            val t = file(name)
            assertTrue("$name: nothing is saveable or put in an intent", !Regex("""rememberSaveable|SavedStateHandle|\bBundle\b|putExtra|SharedPreferences|DataStore|SealedStore|AttemptKey""").containsMatchIn(t))
        }
        val paths = Regex(""""(v1/[^"$]*)"""").findAll(file("core/stores/settings/agent/PeerStore.kt") + file("core/stores/settings/PeopleChoices.kt")).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("v1/me/assistant-peer", "v1/me/assistant-peer/asks", "v1/members", "v1/teams"), paths)
    }
}
