package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Rules about the settings sources, checked on the text: what no single behaviour test can hold. */
class SettingsInvariantsTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val root = File(main, "kotlin/de/swovo/opendesk")
    private val sources: List<File> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    private fun text(file: File) = file.readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }.joinToString("\n")
    private fun rel(file: File) = file.relativeTo(root).path
    private val settingsDirs = listOf("ui/settings", "core/settings", "core/stores/settings")
    private fun offenders(dirs: List<String> = settingsDirs, except: List<String> = emptyList(), match: (String) -> Boolean) =
        sources.filter { f -> dirs.any { rel(f).startsWith(it) } && except.none { rel(f).endsWith(it) } }.filter { match(text(it)) }.map(::rel)
    private fun file(path: String) = text(File(root, path))

    @Test fun settingsSourcesWereFound() {
        assertTrue(sources.any { rel(it).startsWith("core/settings") })
        assertTrue(sources.any { rel(it).startsWith("ui/settings") })
    }

    @Test fun noSavedStateOrLogsOrIntentsInSettings() {
        // Nothing typed or secret is in saved state, an intent, a bundle or a log. The sensitive clipboard flag is the one bundle, in its own file.
        val bad = offenders(except = listOf("core/settings/SecretPresenter.kt")) { Regex("""rememberSaveable|Parcelable|Bundle|SavedStateHandle|onSaveInstanceState|putExtra|\bIntent\(|Uri\.parse|toUri\(|startActivity""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
        val glue = file("app/SettingsSection.kt")
        assertEquals("the section keeps one saved value: the id of the selected page", 1, Regex("""rememberSaveable \{""").findAll(glue).count())
        assertTrue(Regex("""rememberSaveable \{ mutableStateOf<String\?>\(null\) \}""").containsMatchIn(glue))
    }

    @Test fun noSecretIsStoredOrPersisted() {
        val bad = offenders { Regex("""\bSealedStore\b|\bPrefs\b|DataStore|SharedPreferences|\bFile\(|writeText|FileOutputStream""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noWebViewOrHtmlInSettings() {
        assertEquals(emptyList<String>(), offenders { Regex("""\bWebView\b|AndroidView|Html\.fromHtml|HtmlCompat|addJavascriptInterface|loadUrl\(|AnnotatedString\.fromHtml""").containsMatchIn(it) })
    }

    @Test fun noInertControls() {
        // A button or a row with an empty lambda changes nothing: not allowed.
        val bad = offenders(listOf("ui/settings", "app/SettingsSection.kt")) { Regex("""onClick\s*=\s*\{\s*\}|onChange\s*=\s*\{\s*\}|onValueChange\s*=\s*\{\s*\}|\)\s*\{\s*\}\s*$""", RegexOption.MULTILINE).containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun lazyKeysAreIdsNeverNames() {
        val bad = sources.filter { rel(it).startsWith("ui/settings") }.filter { f ->
            Regex("""\bitems\(""").findAll(text(f)).any { m -> !text(f).substring(m.range.first).substringBefore("->").contains("key") }
        }.map(::rel)
        assertEquals(emptyList<String>(), bad)
        assertEquals(emptyList<String>(), offenders(listOf("ui/settings")) { Regex("""key\s*=\s*\{\s*it\.(title|name|label)\b""").containsMatchIn(it) })
    }

    @Test fun theOverlayFlagsTheWindowAndSitsLastInTheRoot() {
        val overlay = file("ui/settings/SecretOverlay.kt")
        assertTrue("FLAG_SECURE" in overlay && "setRecentsScreenshotEnabled(false)" in overlay && "clearFlags" in overlay && "setRecentsScreenshotEnabled(true)" in overlay)
        val activity = file("MainActivity.kt")
        val overlayAt = activity.indexOf("SecretOverlay(container.secrets)")
        assertTrue("the overlay is in the root", overlayAt > 0)
        assertTrue("and after the Ollie sheet, so it is the last thing drawn", overlayAt > activity.indexOf("AssistantHost(container, navigateRef, { container.ollieOpen.value = false }, Modifier.height(640.dp))"))
        assertTrue("a secret is never in a dialog window", !Regex("""Dialog\(""").containsMatchIn(overlay.replace("ConfirmContent", "")))
    }

    @Test fun everyWayToLeaveWipesSecretsAndTheSettings() {
        val c = file("app/AppContainer.kt")
        // The background keeps a secret for five minutes at most (the presenter's timer), it does not wipe at once; the foreground cancels the timer.
        assertTrue("background starts the timer", Regex("""fun onBackground\(\)[^\n]*secrets\.background\(\)""").containsMatchIn(c))
        assertTrue("and does not wipe at once", !Regex("""fun onBackground\(\)[^\n]*secrets\.wipe\(\)""").containsMatchIn(c))
        assertTrue("foreground cancels it", c.substringAfter("fun onForeground()").substringBefore("\n    }").contains("secrets.foreground()"))
        assertTrue("the account store runs a sign-in retry in the container's scope", "AccountStore(session, scope)" in c)
        assertTrue("a prompt of the workspace left is dropped when the next one is ready", c.substringAfter("session.onReady = ").substringBefore("session.onLeave = ").contains("accounts.dropStalePrompt()"))
        assertTrue("a switch of workspace", Regex("""settings\.reset\(\); secrets\.wipe\(\)""").containsMatchIn(c))
        assertTrue("leaving the account", Regex("""secrets\.wipe\(\); settings\.reset\(\); settingsRequest\.value = null""").containsMatchIn(c))
    }

    @Test fun theContainerFlushesSettingsThroughTheOneBoundedLeaveFlush() {
        val c = file("app/AppContainer.kt")
        assertTrue(Regex("""LeaveFlush\.run\(2_000,[^\n]*settings\.flushJobs\(\)""").containsMatchIn(c))
        assertEquals("one flush only", 1, Regex("""LeaveFlush\.run""").findAll(c).count())
    }

    @Test fun aSwitchOfWorkspaceForgetsSettings() {
        val c = file("app/AppContainer.kt")
        val ready = c.substringAfter("session.onReady = ").substringBefore("session.onLeave = ")
        assertTrue("settings are reset in onReady", "settings.reset()" in ready)
        assertTrue("and restarted when the screen is up", "ensureSettings()" in ready)
    }

    @Test fun theEventsReachTheHubAndTheHubDropsOtherWorkspaces() {
        assertTrue("settings.handle(update)" in file("app/AppContainer.kt"))
        assertTrue("eventForOtherWorkspace" in file("core/settings/SettingsHub.kt"))
    }

    /** The text of one class of a store file (from its header to the next top-level declaration). */
    private fun classText(code: String, name: String): String {
        val start = code.indexOf("class $name(")
        assertTrue("$name was found", start >= 0)
        val rest = code.substring(start + 1)
        val end = Regex("""\n(data class|class|object|private class|internal class|internal fun|private fun|fun)\s""").find(rest)?.range?.first ?: rest.length
        return rest.substring(0, end)
    }

    /** The text of one function of a class (from its header to the next member at the same indent). */
    private fun functionText(cls: String, name: String): String {
        val m = Regex("""\n    (suspend )?fun $name\(""").find(cls)
        assertTrue("fun $name was found", m != null)
        val rest = cls.substring(m!!.range.last)
        val end = Regex("""\n    (suspend |private |internal |override |@Volatile |val |var |companion |fun |/\*\*)""").find(rest)?.range?.first ?: rest.length
        return rest.substring(0, end)
    }

    @Test fun everySensitiveActionGoesThroughStepUpAndOnlyTheApisAnswersAskForIt() {
        val account = file("core/stores/AccountStore.kt")
        assertEquals("only these two codes open a prompt", 1, Regex("""error\.code != "reauth_required" && error\.code != "mfa_required"""").findAll(account).count())
        val stepUp = file("core/settings/StepUp.kt")
        assertTrue("withReauth" in stepUp && "decide" !in stepUp && "needsStepUp" !in stepUp)
        // Per store and per function, by name: removing the wrapper from any of these makes this fail.
        val table = mapOf(
            "core/stores/settings/DeveloperStores.kt" to mapOf("ApiKeysStore" to listOf("create", "update", "revoke"), "WebhooksStore" to listOf("create", "update")),
            "core/stores/settings/MembersStore.kt" to mapOf("MembersStore" to listOf("setRole", "removeMember", "leave")),
            "core/stores/settings/AiProviderStore.kt" to mapOf("AiProviderStore" to listOf("save", "remove")),
            "core/stores/settings/IntegrationsStore.kt" to mapOf("IntegrationsStore" to listOf("delete")),
            "core/stores/settings/spec/SpecListStore.kt" to mapOf("SpecListStore" to listOf("change")), // a mailbox's server settings and passwords (W5c)
            "core/stores/settings/channels/BrandsAndWidgetsStore.kt" to mapOf("BrandsAndWidgetsStore" to listOf("rotateSecret")), // the widget secret (W5c)
            "core/stores/settings/channels/PhoneStore.kt" to mapOf("PhoneStore" to listOf("connect", "replaceCredentials")), // a phone provider's credentials (W5c)
            "core/stores/settings/channels/SupportChannelsStore.kt" to mapOf("SupportChannelsStore" to listOf("rename")), // a support channel's credentials (W5c)
            "core/stores/settings/agent/ToolsStore.kt" to mapOf("ToolsStore" to listOf("create")), // a tool server's token or header value (W5d)
            "core/stores/settings/channels/MailboxCreateStore.kt" to mapOf("MailboxCreateStore" to listOf("submit")), // a new mailbox's IMAP and SMTP passwords (W6c)
            "core/stores/settings/WorkspaceSettingsStore.kt" to mapOf("WorkspaceSettingsStore" to listOf("transfer", "deleteWorkspace")),
            "core/stores/settings/SecurityStore.kt" to mapOf("SecurityStore" to listOf("changePassword", "beginTotp", "enableTotp", "disableTotp", "addPasskey", "deletePasskey", "revokeOthers", "deleteAccount")),
        )
        var checked = 0
        for ((path, classes) in table) {
            val code = file(path)
            for ((cls, functions) in classes) for (fn in functions) {
                checked++
                assertTrue("$cls.$fn does not go through stepUp.await", "stepUp.await(" in functionText(classText(code, cls), fn))
            }
        }
        assertEquals(28, checked)
        // And every call names the binding it re-checks before a retry.
        val calls = storeFiles.flatMap { f -> Regex("""stepUp\.await\(([^)]*)\)""").findAll(text(f)).map { it.groupValues[1] } }
        assertEquals("every step-up call was found", 28, calls.size)
        assertEquals(emptyList<String>(), calls.filterNot { it.startsWith("bound.workspaceCheck") || it.startsWith("bound.accountCheck") })
        // A step-up write that carries an idempotency key hands its key to the wrapper, so a refusal that asked for a sign-in is never replayed.
        for ((path, key) in listOf("core/stores/settings/DeveloperStores.kt" to "createKey", "core/stores/settings/WorkspaceSettingsStore.kt" to "transferKey", "core/stores/settings/agent/ToolsStore.kt" to "createKey", "core/stores/settings/channels/MailboxCreateStore.kt" to "createKey")) {
            assertTrue("$key is reset by the wrapper in $path", Regex("""stepUp\.await\(bound\.workspaceCheck, $key\)""").containsMatchIn(file(path)))
        }
        assertEquals("both keyed creates in DeveloperStores", 2, Regex("""stepUp\.await\(bound\.workspaceCheck, createKey\)""").findAll(file("core/stores/settings/DeveloperStores.kt")).count())
        assertTrue("StepUp resets the keys on the two codes", Regex("""reauth_required" \|\| error\.code == "mfa_required"\) keys\.forEach \{ it\.reset\(\) \}""").containsMatchIn(stepUp))
        assertTrue("and asks the binding before a retry", "!live()" in stepUp)
    }

    @Test fun thePromptIsTakenInOneStepSoExactlyOneOfRunAndDeniedHappens() {
        val account = file("core/stores/AccountStore.kt")
        assertTrue("taken with getAndUpdate", "mutablePrompt.getAndUpdate { null }" in account)
        assertTrue("denied with compareAndSet", "mutablePrompt.compareAndSet(prompt, null)" in account)
        assertTrue("never read and then cleared in two steps", !Regex("""mutablePrompt\.value = null""").containsMatchIn(account))
    }

    // W5b-0 (a): the session is watched for the secret's sake, so a change nobody calls onLeave or onReady for still drops it.
    @Test fun theContainerWatchesTheSessionForTheSecret() {
        val container = file("app/AppContainer.kt")
        assertTrue(Regex("""secrets\.followSession\(scope, session\.state\)""").containsMatchIn(container))
        val presenter = file("core/settings/SecretPresenter.kt")
        assertTrue("every change of the key wipes", Regex("""distinctUntilChanged\(\)\.drop\(1\)\.collect \{ wipe\(\) \}""").containsMatchIn(presenter))
        assertTrue("the key is the account, the workspace and whether it is the one in use", Regex("""SessionKey\(it\.activeAccountId, it\.workspace\?\.id, it\.phase == de\.swovo\.opendesk\.core\.session\.Phase\.Ready\)""").containsMatchIn(presenter))
    }

    // W5b-0 (f): the prompt and its timer are set in one block, and taken or denied under the same lock.
    @Test fun thePromptAndItsTimerAreSetInOneBlock() {
        val account = file("core/stores/AccountStore.kt")
        assertTrue(Regex("""synchronized\(this\) \{ mutablePrompt\.getAndUpdate \{ prompt \}\.also \{ raisedAt = clock\(\); armExpiry\(prompt\) \} \}""").containsMatchIn(account))
        assertTrue("taking a prompt (with its age) is under the lock", Regex("""takeAged\(\): Pair<ReauthPrompt, Long>\? = synchronized\(this\)""").containsMatchIn(account))
        assertTrue("and every way of taking one goes through it", Regex("""takePrompt\(\): ReauthPrompt\? = takeAged\(\)\?\.first""").containsMatchIn(account) && Regex("""val \(prompt, age\) = takeAged\(\) \?: return""").containsMatchIn(account))
        assertTrue("denying is under the lock", Regex("""val taken = synchronized\(this\) \{ mutablePrompt\.compareAndSet""").containsMatchIn(account))
    }

    // W5b-0 (c): a key StepUp was given is reset by StepUp, before the caller hears of the success; no caller resets it after the wait.
    @Test fun noCallerResetsAKeyThatStepUpOwns() {
        val stepUp = file("core/settings/StepUp.kt")
        assertTrue(Regex("""keys\.forEach \{ it\.reset\(\) \}\s*\n\s*finish\(Outcome\.Done""").containsMatchIn(stepUp))
        assertEquals(emptyList<String>(), offenders(listOf("core/stores/settings/DeveloperStores.kt", "core/stores/settings/WorkspaceSettingsStore.kt")) { Regex("""\b(createKey|transferKey)\.reset\(\)""").containsMatchIn(it) })
    }

    // W5b-0 keyboard: nothing typed is taken for a key, and a page with a record open lets Escape close it.
    @Test fun everySettingsTextInputTracksTypingAndEveryRecordPageRegistersEscape() {
        assertEquals("every input is the shared field, which tracks typing", emptyList<String>(), offenders(listOf("ui/settings")) { Regex("""\b(Outlined|Basic)?TextField\(""").containsMatchIn(it) })
        assertEquals("the one-line field and the text area share one frame, which tracks typing", 1, Regex("""\.trackTyping\(\)""").findAll(file("ui/auth/AuthComponents.kt")).count())
        for (page in listOf("PeoplePages.kt", "LibraryPages.kt", "DeveloperPages.kt", "InboxPages.kt", "RoutingPages.kt", "AiPages.kt", "MailboxPages.kt", "BrandWidgetPages.kt", "RoutingRulePages.kt", "PhonePages.kt", "SupportChannelPages.kt", "BotPages.kt", "KnowledgePages.kt", "ProcedurePages.kt", "ToolPages.kt", "PlaygroundPages.kt", "AgentTestPages.kt", "AgentOverviewPages.kt", "PeerPages.kt", "MailAccountPages.kt", "CategoryPages.kt")) assertTrue("$page registers its open records", "EscapeCloses(" in file("ui/settings/$page"))
        assertEquals("one handler per record state of the pages that have one", 41, sources.filter { rel(it).startsWith("ui/settings/") && rel(it) != "ui/settings/SettingsEscape.kt" }.sumOf { Regex("""EscapeCloses\(""").findAll(text(it)).count() })
    }

    @Test fun thePaletteAndALinkOpenOnlyWhatTheCatalogAllows() {
        val sections = file("app/Sections.kt")
        assertTrue("a palette pick is checked against the menu the person may open", "SettingsPalette.pageFor(paletteId, ctx)" in sections)
        val section = file("app/SettingsSection.kt")
        assertTrue("a record link is validated, stamped with the workspace and forgotten with it", Regex("""remember\(state\.workspace\?\.id\) \{ mutableStateOf<Pair<String, String>\?>\(null\) \}""").containsMatchIn(section) && "Ids.ok(it)" in section)
    }

    // A page is listed only when built, and built means it has a branch that draws it: flipping the flag alone would list a page that shows nothing.
    @Test fun everyBuiltWorkspacePageHasASectionBranch() {
        val section = file("app/SettingsSection.kt")
        val built = de.swovo.opendesk.core.settings.SettingsPage.entries.filter { it.built }
        val missing = built.filter { !Regex("""SettingsPage\.${it.name}\b[^\n{]*->""").containsMatchIn(section) }.map { it.name }
        assertEquals(emptyList<String>(), missing)
    }

    // W5b: the form engine's creates and the label merge carry a key per attempt.
    @Test fun everySpecCreateAndMergeCarriesAKey() {
        val spec = file("core/stores/settings/spec/SpecListStore.kt")
        assertTrue(Regex("""api\.post<JsonObject>\(config\.listPath, body, bound\.scope, idempotencyKey = createKey\.forBody\(body\.toString\(\)\)\)""").containsMatchIn(spec))
        assertTrue("a successful create resets its key", "createKey.reset()" in spec)
        val labels = file("core/stores/settings/LabelsStore.kt")
        assertTrue(Regex("""idempotencyKey = mergeKey\.forBody\("[$]sourceId>[$]intoId"\)""").containsMatchIn(labels))
    }

    // W5b: the new stores keep typed text in memory only and hold no secret.
    @Test fun theInboxStoresSealNoTextAndPersistNothing() {
        val bad = offenders(listOf("core/stores/settings/spec", "core/stores/settings/LabelsStore.kt", "core/stores/settings/CustomFieldsStore.kt", "core/stores/settings/BusinessHoursStore.kt", "core/stores/settings/AiProviderStore.kt", "core/stores/settings/IntegrationsStore.kt", "core/stores/settings/StarterSpaceStore.kt")) {
            Regex("""\bDraftStore\b|\bSealedStore\b|\bPrefs\b|SharedPreferences|\bFile\(""").containsMatchIn(it)
        }
        assertEquals(emptyList<String>(), bad)
    }

    // W5b-7: the provider key typed by an admin is write-only: dropped from the form before the call leaves, redacted when printed, and not a field of any state.
    @Test fun theTypedProviderKeyIsClearedBeforeTheCallLeavesAndHeldNowhere() {
        val page = file("ui/settings/AiPages.kt")
        assertTrue(Regex("""val typed = input\(\)\s*\n\s*key = """"").containsMatchIn(page))
        val store = file("core/stores/settings/AiProviderStore.kt")
        assertTrue("override fun toString() = \"ProviderInput(\$kind)\"" in store)
        assertTrue("no state holds the key", !Regex("""data class \w+State\([^)]*apiKey""").containsMatchIn(store))
        assertEquals("the key is sent only in the body of the two calls that need it", 2, Regex("""put\("api_key"""").findAll(store).count() + Regex("""body\(input\)|body\(i\)""").findAll(store).count() - 1)
    }

    // W5b (lesson 26): a claim in the contract is as strong as the tests behind it.
    @Test fun theTypedDiffClaimIsTheOneTheTestsProve() {
        val contract = File(root, "../../../../../../../../contracts/native.md").takeIf { it.isFile } ?: File("../../contracts/native.md").takeIf { it.isFile } ?: File("contracts/native.md")
        assertTrue("the contract file was found", contract.isFile)
        val text = contract.readText().replace("\n  ", " ")
        for (claim in listOf("A field has one type", "An update carries only the keys the person touched whose value differs from the record's", "a list the server replaces whole", "is sent whole and only after it was read again")) assertTrue(claim, claim in text)
        val tests = File(root.parentFile.parentFile.parentFile.parentFile.parentFile, "test/kotlin/de/swovo/opendesk/core/settings/spec/SpecEngineTest.kt").takeIf { it.isFile } ?: File("src/test/kotlin/de/swovo/opendesk/core/settings/spec/SpecEngineTest.kt")
        val source = tests.readText()
        for (name in listOf("encodeKeepsTheJsonTypeOfItsSpec", "aValueOfAnotherKindIsRefused", "onlyTouchedAndChangedKeys", "nullOnlyForANullableFieldThatWasCleared", "aWholeCollectionIsNeverPartial", "aCombinationTheServerRefusesIsNeverSent")) assertTrue(name, "fun $name" in source)
    }

    // W5b: no encoded value is made by turning a number into text.
    @Test fun theEngineNeverTurnsAValueIntoTextToSendIt() {
        val bad = offenders(listOf("core/settings/spec", "core/stores/settings/spec")) { Regex("""JsonPrimitive\([^)]*toString\(\)""").containsMatchIn(it) }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun noPlanNamesInSettings() {
        assertEquals(emptyList<String>(), offenders { Regex("""(?i)"(free|pro|business|enterprise|starter|collab)"""").containsMatchIn(it) })
    }

    @Test fun noCardFieldsAndNoServerUrlOpened() {
        assertEquals(emptyList<String>(), offenders { Regex("""(?i)card.?number|\bcvc\b|\bcvv\b|creditcard""").containsMatchIn(it) })
        // Pages open the web only through WebTarget (own origin, catalog path).
        assertEquals(emptyList<String>(), offenders(except = listOf("core/settings/WebTarget.kt")) { Regex("""LinkPolicy\.decide|LinkLauncher\.open""").containsMatchIn(it) })
    }

    private val storeFiles get() = sources.filter { rel(it).startsWith("core/stores/settings/") }

    @Test fun everyRequestOfASettingsStoreNamesItsWorkspaceOrNone() {
        val bad = storeFiles.flatMap { f -> text(f).lines().filter { Regex("""\bapi\.(get|post|patch|put|delete|uploadAs)\b""").containsMatchIn(it) && !it.contains("bound.scope") && !it.contains("WorkspaceScope.None") }.map { rel(f) + ": " + it.trim().take(80) } }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun everyCreateCarriesAnIdempotencyKey() {
        val creates = listOf("v1/api-keys\"", "v1/webhooks\"", "v1/saved-replies\"", "v1/views\"", "v1/teams\"", "v1/invitations\"", "v1/workspace/transfer\"")
        val bad = storeFiles.flatMap { f -> text(f).lines().filter { l -> l.contains("api.post") && creates.any { l.contains(it) } && !l.contains("idempotencyKey") }.map { rel(f) + ": " + it.trim().take(80) } }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun aSecretThatTheServerSendsGoesToThePresenterInTheSameFile() {
        // Each secret type is counted on its own: one decode and exactly one hand-over to the presenter with its own kind.
        val expected = listOf(
            Triple("ApiKeyCreated", "DeveloperStores.kt", "ApiKey"), Triple("WebhookCreated", "DeveloperStores.kt", "WebhookSecret"), Triple("InvitationLink", "MembersStore.kt", "InviteLink"),
            Triple("TotpSetup", "SecurityStore.kt", "TotpSeed"), Triple("RecoveryCodes", "SecurityStore.kt", "RecoveryCodes"),
        )
        for ((type, file, kind) in expected) {
            val code = file("core/stores/settings/$file")
            assertTrue("$type is decoded in $file", type in code)
            val shows = Regex("""secrets\.offer\(\s*"[^"]*",\s*SecretPresenter\.Kind\.$kind\b""").findAll(code).count()
            assertEquals("$type goes to the presenter once, as $kind, in $file", 1, shows)
        }
        // No store shows a kind that is not in the table (a new secret type needs its own line above).
        val all = storeFiles.sumOf { f -> Regex("""secrets\.offer\(""").findAll(text(f)).count() }
        // W5c: the chat widget's identity secret has two hand-overs in its own store, a create that carries one and a rotate: both as WidgetSecret, nowhere else.
        val widgetStore = file("core/stores/settings/channels/BrandsAndWidgetsStore.kt")
        assertEquals("a widget secret goes to the presenter twice (create, rotate), as WidgetSecret", 2, Regex("""secrets\.offer\(\s*"[^"]*",\s*SecretPresenter\.Kind\.WidgetSecret\b""").findAll(widgetStore).count())
        // W5c: a phone connection's webhook address (a secret for every provider) has one hand-over, in its store's own `offer`, as PhoneWebhookUrl, for the owner it was asked for.
        val phoneStore = file("core/stores/settings/channels/PhoneStore.kt")
        assertEquals("a webhook address goes to the presenter once, as PhoneWebhookUrl", 1, Regex("""secrets\.offer\(\s*"[^"]*",\s*SecretPresenter\.Kind\.PhoneWebhookUrl\b[^\n]*owner = owner\)""").findAll(phoneStore).count())
        assertEquals("every hand-over is one of the five, a widget secret's two or a webhook address", expected.size + 3, all)
        // A store hands a secret over only through offer, with the account (and workspace) it asked for: show and dismiss have no owner check.
        assertEquals(emptyList<String>(), offenders { Regex("""secrets\.(show|dismiss|wipe)\(""").containsMatchIn(it) }.filter { it.startsWith("core/stores/settings") })
        val owned = storeFiles.sumOf { f -> Regex("""owner = bound\.(account|workspace)Owner\(\)""").findAll(text(f)).count() }
        assertEquals("each of the five, both widget secrets and the three webhook-address reads (show, rotate, replace) name their owner at the request", expected.size + 5, owned)
        val container = file("app/AppContainer.kt")
        assertTrue("the presenter knows which account and workspace are open", Regex("""SecretPresenter\(\s*scope,.{0,200}?open = \{""", RegexOption.DOT_MATCHES_ALL).containsMatchIn(container))
        assertTrue("and the window's focus reaches it", "container.secrets.windowFocused()" in file("MainActivity.kt"))
    }

    @Test fun noStateOfASettingsStoreHoldsASecret() {
        var seen = 0
        for (f in storeFiles) for (m in Regex("""data class (\w+State)\((.*?)\)\n""", RegexOption.DOT_MATCHES_ALL).findAll(text(f))) {
            seen++
            assertTrue("${rel(f)} ${m.groupValues[1]} holds a Secret", "Secret" !in m.groupValues[2] && "ApiKeyCreated" !in m.groupValues[2] && "WebhookCreated" !in m.groupValues[2] && "InvitationLink" !in m.groupValues[2])
        }
        assertTrue("the state classes were found", seen >= 10)
    }

    @Test fun settingsWritesRunInTheContainerScope() {
        val glue = file("app/SettingsSection.kt")
        assertTrue("the write helper runs in the container scope and only waits in the caller's", Regex("""scope\.async \{ block\(\) \}\.await\(\)""").containsMatchIn(glue))
        assertTrue("no screen scope launches a settings write", !glue.contains("rememberCoroutineScope"))
        // The secret overlay and the sign-in prompt do their work in the container's scope too: a screen that goes away cannot cancel a change or lose a secret.
        val overlay = file("ui/settings/SecretOverlay.kt")
        assertTrue("the overlay owns no coroutine", !Regex("""rememberCoroutineScope|\.launch\s*\{|CoroutineScope\(""").containsMatchIn(overlay))
        assertTrue("the overlay sends the code through the presenter", "onSubmitCode = presenter::submitCode" in overlay)
        val reauth = file("ui/account/ReauthHost.kt")
        assertTrue("the prompt's host owns no coroutine", !Regex("""rememberCoroutineScope|\.launch\s*\{|CoroutineScope\(""").containsMatchIn(reauth))
        assertTrue("it hands the retry to the container's scope", "accounts.finishReauth()" in reauth)
        assertTrue("and tells the store while a screen can show the prompt", "accounts.hostAttached()" in reauth && "accounts.hostDetached()" in reauth)
    }

    @Test fun theWebIsOpenedOnlyThroughTheCatalogPaths() {
        val glue = file("app/SettingsSection.kt")
        assertTrue(!Regex("""LinkPolicy|Uri\.parse|toUri""").containsMatchIn(glue))
        assertEquals(emptyList<String>(), offenders { Regex("""WebTarget\.path\([^,]+,\s*[a-z]""").containsMatchIn(it) })
    }

    @Test fun theProfilePhotoAndLogoPickersAreBoundWhereTheyOpen() {
        // Round 2 B: the account (and, for the logo, the workspace) is taken when the picker opens and checked before and after the image is prepared (`PickedImage.deliver`).
        val glue = file("app/SettingsSection.kt")
        assertEquals("the three pickers (photo, logo, a brand picture) deliver through the one helper", 3, Regex("""PickedImage\.deliver\(""").findAll(glue).count())
        assertTrue("the profile photo is bound to the account", Regex("""photoFor = container\.session\.state\.value\.let \{ de\.swovo\.opendesk\.core\.stores\.PhotoTarget\(it\.activeAccountId, null""").containsMatchIn(glue))
        assertTrue("the logo is bound to the account and the workspace", Regex("""logoFor = container\.session\.state\.value\.let \{ de\.swovo\.opendesk\.core\.stores\.PhotoTarget\(it\.activeAccountId, it\.workspace\?\.id""").containsMatchIn(glue))
        assertTrue(Regex("""t\.stillOpenAccount\(container\.session\.state\.value\.activeAccountId\)""").containsMatchIn(glue))
        assertTrue(Regex("""t\.stillOpen\(it\.activeAccountId, it\.workspace\?\.id\)""").containsMatchIn(glue))
        assertTrue("a brand picture is bound to the account, the workspace, the brand and the slot", Regex("""brandImageFor = container\.session\.state\.value\.let \{ de\.swovo\.opendesk\.core\.stores\.PhotoTarget\(it\.activeAccountId, it\.workspace\?\.id, "\${'$'}brandId:\${'$'}slot"\)""").containsMatchIn(glue))
        assertEquals("neither picker resolves its store after the image came back", 0, Regex("""container\.(profileStore|workspaceStore)\(\)\?\.let""").findAll(glue).count())
        val helper = file("core/stores/DirectoryDetails.kt")
        assertTrue("the launch is undispatched", Regex("""start = kotlinx\.coroutines\.CoroutineStart\.UNDISPATCHED""").containsMatchIn(helper))
        assertEquals("the target is checked before and after the image is prepared", 2, Regex("""!stillOpen\(target\)""").findAll(helper).count())
    }

    @Test fun theAiPageIsGatedOnItsOwnReadAndNotOnAnotherStoresCopy() {
        // Round 2 A: the page says "AI is off" from the `enabled` of its own `/v1/ai/config` read; the features store is not consulted in its branch.
        assertTrue(!Regex("""\baiOn\b""").containsMatchIn(file("ui/settings/AiPages.kt")))
        val glue = file("app/SettingsSection.kt")
        val branch = Regex("""SettingsPage\.Ai -> \{[\s\S]*?SettingsPage\.Integrations -> \{""").find(glue)?.value ?: ""
        assertTrue(branch.contains("aiSettingsStore()"))
        assertEquals("the AI branch never reads the features store", 0, Regex("""container\.features""").findAll(branch).count())
    }

    /** The brand picture is read and decoded off the main thread: the picker's callback runs there, and `PickedImage.deliver` starts undispatched. */
    @Test fun aBrandPictureIsPreparedOffTheMainThread() {
        val glue = file("app/SettingsSection.kt")
        assertTrue(Regex("""ImageUpload\.prepareAsync\(context\.contentResolver, uri\)""").containsMatchIn(glue))
        assertTrue(!Regex("""ImageUpload\.prepare\(context""").containsMatchIn(glue))
    }
}
