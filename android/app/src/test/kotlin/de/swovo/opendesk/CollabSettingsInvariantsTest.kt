package de.swovo.opendesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source tripwires for the mail accounts and inbox categories pages. The proof of the privacy rule is behavioural (`MailAccountsStoreTest`: a model server that sends another member's private account,
 * an admin who cannot reach it); these rules fail when a file starts to ask for something else: another collab route, mail, a thread, a signature, or `manage=true` outside the admin check.
 */
class CollabSettingsInvariantsTest {
    private val main = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
    private val root = File(main, "kotlin/de/swovo/opendesk")
    private fun text(path: String) = File(root, path).readLines().filterNot { l -> l.trim().let { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") } }.joinToString("\n")
    private val accountFiles = listOf("core/stores/settings/channels/MailAccountsStore.kt", "core/settings/collab/MailAccountRules.kt", "ui/settings/MailAccountPages.kt")
    private val categoryFiles = listOf("core/stores/settings/channels/CategoriesStore.kt", "core/settings/collab/CategoryRules.kt", "ui/settings/CategoryPages.kt")

    private fun routes(vararg files: String) = files.flatMap { f -> Regex(""""(v1/collab[^"]*)"""").findAll(text(f)).map { it.groupValues[1] }.toList() }.toSet()

    @Test fun theAccountsPageAsksOnlyTheListTheChangeTheSyncAndTheDisconnect() {
        assertEquals(setOf("v1/collab/accounts", "v1/collab/accounts/\${Ids.require(id)}", "v1/collab/accounts/\${Ids.require(id)}/sync"), routes(*accountFiles.toTypedArray()))
    }

    @Test fun noMailThreadMessageDraftFolderOrPersonIsEverAsked() {
        for (f in accountFiles + categoryFiles) assertTrue("$f", !Regex("""collab/(threads|messages|drafts|folders|person|sidebar|ai-|history)|/identities|/signature|/out-of-office|/history|/category-rules""").containsMatchIn(text(f)))
    }

    @Test fun manageIsAskedOnlyInsideTheAdminCheck() {
        val store = text("core/stores/settings/channels/MailAccountsStore.kt")
        assertTrue(Regex("""if \(gate\.offers\(manageOrphans\)\) mapOf\("manage" to "true"\) else emptyMap\(\)""").containsMatchIn(store))
        assertEquals("manage is named once", 1, Regex(""""manage"""").findAll(store).count())
        assertTrue("an orphan right is the admin's", Regex("""Capability\.op\("collab\.orphans", Need\.Admin\)""").containsMatchIn(store))
    }

    @Test fun aPrivateAccountOfAnotherMemberIsFilteredOnTheWayIn() {
        assertTrue(Regex("""\.filter \{ MailAccountRules\.visibleTo\(it, me\) \}""").containsMatchIn(text("core/stores/settings/channels/MailAccountsStore.kt")))
        assertTrue(Regex("""fun visibleTo\(a: MailAccountRow, me: String\): Boolean = !a\.isPrivate \|\| a\.ownerId == me""").containsMatchIn(text("core/settings/collab/MailAccountRules.kt")))
    }

    @Test fun noSignatureMailOrProviderErrorIsReadByTheRow() {
        val rules = text("core/settings/collab/MailAccountRules.kt")
        for (key in listOf("signature_html", "last_error", "display_name", "identities", "history")) assertTrue("the row never reads $key", !rules.contains("\"$key\""))
    }

    @Test fun theCategoriesPageAsksOnlyTheSettingsAndTheWholeSetWrites() {
        assertEquals(setOf("v1/collab/categories", "v1/collab/categories/workspace", "v1/collab/categories/teams/\${Ids.require(teamId)}", "v1/collab/categories/team-order"), routes(*categoryFiles.toTypedArray()))
        for (f in categoryFiles) assertTrue("$f: no suggestion, no account categories", !Regex("""suggest\b|/suggest|accounts/""").containsMatchIn(text(f).replace("presets", "")))
    }

    @Test fun nothingOfTheseFilesIsSaveableLoggedOrKeyed() {
        for (f in accountFiles + categoryFiles) {
            val t = text(f)
            assertTrue("$f", !Regex("""rememberSaveable|SavedStateHandle|\bBundle\b|putExtra|SharedPreferences|DataStore|SealedStore|\bLog\.|println\(|AttemptKey""").containsMatchIn(t))
        }
    }
}
