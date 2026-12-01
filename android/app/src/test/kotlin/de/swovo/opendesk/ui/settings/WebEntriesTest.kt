package de.swovo.opendesk.ui.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import de.swovo.opendesk.core.instance.Instance
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.settings.SettingsCatalog
import de.swovo.opendesk.core.settings.SettingsContext
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.WebTarget
import de.swovo.opendesk.core.stores.ContactDetailState
import de.swovo.opendesk.ui.directory.ContactDetailContent
import de.swovo.opendesk.ui.directory.DetailActions
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.LinkAction
import de.swovo.opendesk.ui.wiki.WikiTreeActions
import de.swovo.opendesk.ui.wiki.WikiTreePane
import de.swovo.opendesk.core.stores.WikiState
import de.swovo.opendesk.core.model.WikiArea
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h3000dp")
class WebEntriesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()

    @Test fun emailDesignIsARowThatOpensOneWebButton() {
        rule.setContent { OpendeskTheme { WebEntryPage(SettingsPage.EmailDesign.title, "what", "help.acme.com", { log += SettingsPage.EmailDesign.path }, true) } }
        rule.onNodeWithTag("web-entry-host").assertTextContains("help.acme.com", substring = true)
        rule.onNodeWithTag("web-entry-open").performClick()
        assertEquals(listOf("email-design"), log)
    }

    @Test fun importIsTheSameKindOfRowAndAReaderIsToldItIsReadOnly() {
        rule.setContent { OpendeskTheme { WebEntryPage(SettingsPage.Import.title, "what", "help.acme.com", { log += SettingsPage.Import.path }, false) } }
        rule.onNodeWithTag("read-only-note").assertIsDisplayed()
        rule.onNodeWithTag("web-entry-open").performClick()
        assertEquals(listOf("import"), log)
    }

    @Test fun theWebRowsAreListedForAnAdminAndOpenTheOwnOriginOnly() {
        val ctx = SettingsContext(Role.Admin, ticketsOn = true)
        val menu = SettingsCatalog.menu(ctx)
        assertTrue("ws/email-design" in menu && "ws/import" in menu)
        assertTrue("an agent is offered neither", SettingsCatalog.menu(SettingsContext(Role.Agent, ticketsOn = true)).none { it == "ws/email-design" || it == "ws/import" })
        val own = Instance(appOrigin = "https://help.acme.com".toHttpUrl(), apiUrl = "https://help.acme.com".toHttpUrl())
        val action = WebTarget.settings(own, SettingsPage.Import) as LinkAction.Tab
        assertEquals("https://help.acme.com/settings/import", action.url.toString())
    }

    @Test fun aWikiRowOpensImportAndExportOnTheWebOnlyWhenTheOwnerOffersIt() {
        val base = WikiTreeActions({ }, { }, { }, { }, { })
        rule.setContent { OpendeskTheme { WikiTreePane(WikiState(loadedOnce = true), WikiArea.Wiki, true, emptyMap(), null, null, WikiTreeActions({ }, { }, { }, { }, { }, onWeb = { log += "web" })) } }
        rule.onNodeWithTag("wiki-web").assertIsDisplayed().performClick()
        assertEquals(listOf("web"), log)
        assertEquals(null, base.onWeb)
    }

    @Test fun aContactPhotoIsOfferedToWritersOnlyAndSaysWhereItShows() {
        val c = Contact("c1", "a@x.co", "Ada", avatarUrl = "https://cdn.example.com/a.jpg")
        fun actions() = DetailActions({ }, { }, { }, { }, { }, { }, { }, null, onPhoto = { log += "photo" }, onRemovePhoto = { log += "remove" })
        rule.setContent { OpendeskTheme { ContactDetailContent(ContactDetailState(contact = c, loading = false), true, actions()) } }
        rule.onNodeWithTag("contact-photo").performClick(); rule.onNodeWithTag("contact-photo-remove").performClick()
        assertEquals(listOf("photo", "remove"), log)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w420dp-h3000dp")
class ContactPhotoReadersTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aReaderIsNotOfferedAPhotoControl() {
        val c = Contact("c1", "a@x.co", "Ada")
        rule.setContent { OpendeskTheme { ContactDetailContent(ContactDetailState(contact = c, loading = false), false, DetailActions({ }, { }, { }, { }, { }, { }, { }, null, onPhoto = { })) } }
        rule.onNodeWithTag("contact-photo").assertDoesNotExistCompat()
    }

    @Test fun withoutAPhotoThereIsNothingToRemove() {
        val c = Contact("c1", "a@x.co", "Ada")
        rule.setContent { OpendeskTheme { ContactDetailContent(ContactDetailState(contact = c, loading = false), true, DetailActions({ }, { }, { }, { }, { }, { }, { }, null, onPhoto = { }, onRemovePhoto = { })) } }
        rule.onNodeWithTag("contact-photo").assertIsDisplayed()
        rule.onNodeWithTag("contact-photo-remove").assertDoesNotExistCompat()
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertDoesNotExistCompat() = this.assertDoesNotExist()
