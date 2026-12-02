package de.swovo.opendesk.ui.directory

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import de.swovo.opendesk.core.model.Company
import de.swovo.opendesk.core.model.Contact
import de.swovo.opendesk.core.model.CustomFieldDef
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.stores.CompanyDetailState
import de.swovo.opendesk.core.stores.ContactDetailState
import de.swovo.opendesk.core.stores.DirectoryListState
import de.swovo.opendesk.ui.components.initialsOf
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.ticket.email.LinkAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun contact(json: String) = ApiJson.decodeFromString(Contact.serializer(), json)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContactsListTest {
    @get:Rule val rule = createComposeRule()
    private val ada = contact("""{"id":"c1","name":"Ada Lovelace","email":"ada@x.co","company":{"id":"k","name":"Acme"},"blocked":true}""")

    private fun show(state: DirectoryListState<Contact>, tab: DirectoryTab = DirectoryTab.People, onNew: (() -> Unit)? = null, opened: MutableList<String> = mutableListOf()) = rule.setContent {
        OpendeskTheme { DirectoryListPane(tab, {}, state, {}, {}, {}, onNew, { it.id }) { c -> ContactRow(c, false) { opened += c.id } } }
    }

    @Test fun rowsShowNameCompanyAndBlocked() {
        show(DirectoryListState(items = listOf(ada), loadedOnce = true))
        rule.onNodeWithTag("contact-row-c1").assertIsDisplayed(); rule.onNodeWithTag("directory-list").assertIsDisplayed()
    }

    @Test fun tappingARowOpensIt() {
        val opened = mutableListOf<String>(); show(DirectoryListState(items = listOf(ada), loadedOnce = true), opened = opened)
        rule.onNodeWithTag("contact-row-c1").performClick(); assertEquals(listOf("c1"), opened)
    }

    @Test fun emptyAndFilteredEmptyUseTheSharedEmptyState() {
        show(DirectoryListState<Contact>(loadedOnce = true)); rule.onNodeWithTag("empty-state").assertIsDisplayed()
    }

    @Test fun newOnlyWhenThePersonMayWrite() {
        show(DirectoryListState(items = listOf(ada), loadedOnce = true), onNew = null); rule.onAllNodesWithTag("directory-new").assertCountEquals(0)
    }

    @Test fun searchTypesThrough() {
        var q = ""; rule.setContent { OpendeskTheme { DirectoryListPane(DirectoryTab.People, {}, DirectoryListState<Contact>(loadedOnce = true), { q = it }, {}, {}, null, { it.id }) { } } }
        rule.onNodeWithTag("header-search-open").performClick(); rule.onNodeWithTag("header-search").performTextInput("ada"); assertEquals("ada", q)
    }

    @Test fun initialsAreTheFirstAndLastWord() {
        assertEquals("AL", initialsOf("Ada King Lovelace")); assertEquals("A", initialsOf("ada")); assertEquals("?", initialsOf("  "))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContactDetailUiTest {
    @get:Rule val rule = createComposeRule()
    private val links = mutableListOf<LinkAction>()
    private fun actions() = DetailActions({ links += it }, {}, {}, {}, {}, {}, {}, null)
    private fun detail(c: Contact, write: Boolean = true) = rule.setContent { OpendeskTheme { ContactDetailContent(ContactDetailState(contact = c, loading = false), write, actions()) } }

    @Test fun emailAndPhoneGoThroughLinkPolicy() {
        detail(contact("""{"id":"c1","email":"ada@x.co","phone":"+49 30 1234567"}"""))
        rule.onNodeWithTag("contact-email").performClick(); rule.onNodeWithTag("contact-phone").performClick()
        assertEquals(listOf(LinkAction.Mail("ada@x.co"), LinkAction.Dial("+49301234567")), links)
    }

    @Test fun aQueryOnAnAddressNeverReachesTheIntent() {
        detail(contact("""{"id":"c1","email":"a@x.co?bcc=evil@y.co"}"""))
        rule.onNodeWithTag("contact-email").performClick(); assertEquals(listOf<LinkAction>(LinkAction.Mail("a@x.co")), links)
    }

    @Test fun viewersGetNoEditButtons() {
        detail(contact("""{"id":"c1","email":"a@x.co"}"""), write = false)
        rule.onAllNodesWithTag("contact-edit").assertCountEquals(0); rule.onAllNodesWithTag("contact-delete").assertCountEquals(0)
    }

    @Test fun goneSaysSoAndShowsNothingOfTheContact() {
        rule.setContent { OpendeskTheme { ContactDetailContent(ContactDetailState(loading = false, gone = true), true, actions()) } }
        rule.onNodeWithTag("empty-state").assertIsDisplayed(); rule.onAllNodesWithTag("contact-detail").assertCountEquals(0)
    }

    @Test fun companyDetailShowsItsPeople() {
        val state = CompanyDetailState(company = ApiJson.decodeFromString(Company.serializer(), """{"id":"k1","name":"Acme"}"""), people = listOf(contact("""{"id":"c1","name":"Ada"}""")), loading = false)
        var opened = ""; rule.setContent { OpendeskTheme { CompanyDetailContent(state, true, DetailActions({}, {}, {}, {}, {}, {}, { opened = it }, null)) } }
        rule.onNodeWithTag("company-person-c1").performClick(); assertEquals("c1", opened)
    }
}

class EditPatchTest {
    private val plan = CustomFieldDef(key = "seats", name = "Seats", type = "number")
    private val c = contact("""{"id":"c1","name":"Ada","email":"a@x.co","phone":"1","notes":"n","fields":{"seats":"3"},"tags":[{"id":"t","name":"vip"}]}""")

    @Test fun onlyWhatDiffersIsSent() {
        assertTrue(EditPatch.contact(c, mapOf("name" to "Ada", "email" to "a@x.co", "phone" to "1", "notes" to "n"), listOf(plan), setOf("vip")).isEmpty)
        assertEquals("""{"name":"Ada L","phone":null}""", EditPatch.contact(c, mapOf("name" to " Ada L ", "phone" to ""), emptyList(), null).json().toString())
    }

    @Test fun numberFieldsAreNumbersAndAnEmptiedOneClears() {
        assertEquals("""{"fields":{"seats":5}}""", EditPatch.contact(c, mapOf("field:seats" to "5"), listOf(plan), null).json().toString())
        assertEquals("""{"fields":{"seats":null}}""", EditPatch.contact(c, mapOf("field:seats" to ""), listOf(plan), null).json().toString())
    }

    @Test fun labelsAreSentOnlyWhenChosenDifferently() {
        assertEquals("""{"tags":["vip","new"]}""", EditPatch.contact(c, emptyMap(), emptyList(), linkedSetOf("vip", "new")).json().toString())
        assertTrue(EditPatch.contact(c, emptyMap(), emptyList(), setOf("vip")).isEmpty)
    }

    // Repair round 1 (B7, B13)

    @Test fun theFormOpensWithTheRecordAndTheUnsentEditsOnTop() {
        val seed = mapOf("name" to "Ada", "email" to "a@x.co", "phone" to "1"); val edits = mapOf("phone" to "2")
        assertEquals(mapOf("name" to "Ada", "email" to "a@x.co", "phone" to "2"), initialEditValues(seed, edits))
        assertEquals(seed, initialEditValues(seed, emptyMap()))
    }

    private val select = CustomFieldDef(key = "tier", name = "Tier", type = "select", options = listOf(de.swovo.opendesk.core.model.FieldOption("gold", "Gold"), de.swovo.opendesk.core.model.FieldOption("tin", "Tin")))
    private val multi = CustomFieldDef(key = "areas", name = "Areas", type = "multiselect", options = listOf(de.swovo.opendesk.core.model.FieldOption("a", "A"), de.swovo.opendesk.core.model.FieldOption("b", "B")))
    private val flag = CustomFieldDef(key = "vip", name = "VIP", type = "checkbox")
    private val date = CustomFieldDef(key = "renews", name = "Renews", type = "date")
    private val user = CustomFieldDef(key = "owner", name = "Owner", type = "user")
    private fun patch(values: Map<String, String>, vararg defs: CustomFieldDef) = EditPatch.contact(c, values, defs.toList(), null).json().toString()

    @Test fun aCheckboxIsABooleanASelectAnOptionIdAndAMultiselectAnArray() {
        assertEquals("""{"fields":{"vip":true}}""", patch(mapOf("field:vip" to "true"), flag)); assertEquals("""{"fields":{"vip":false}}""", patch(mapOf("field:vip" to "false"), flag))
        assertEquals("""{"fields":{"tier":"gold"}}""", patch(mapOf("field:tier" to "gold"), select))
        assertEquals("""{"fields":{"areas":["a","b"]}}""", patch(mapOf("field:areas" to "a,b"), multi))
        assertEquals("""{"fields":{"areas":null}}""", EditPatch.contact(contact("""{"id":"c","fields":{"areas":["a"]}}"""), mapOf("field:areas" to ""), listOf(multi), null).json().toString())
    }

    @Test fun anOptionThatIsNotOneOfTheFieldsIsNeverSent() {
        assertEquals("{}", patch(mapOf("field:tier" to "platinum"), select)); assertEquals("""{"fields":{"areas":["a"]}}""", patch(mapOf("field:areas" to "a,zzz"), multi))
    }

    @Test fun aDateIsADateOrItIsAProblemAndNotSent() {
        assertEquals("""{"fields":{"renews":"2026-03-01"}}""", patch(mapOf("field:renews" to "2026-03-01"), date))
        assertEquals("{}", patch(mapOf("field:renews" to "next friday"), date)); assertEquals(listOf("renews"), problems(mapOf("field:renews" to "next friday"), listOf(date)))
        assertEquals(emptyList<String>(), problems(mapOf("field:renews" to "2026-03-01", "field:seats" to "5"), listOf(date, plan)))
        assertEquals(listOf("seats"), problems(mapOf("field:seats" to "many"), listOf(plan)))
    }

    @Test fun aFieldKindTheFormCannotEditIsReadOnlyAndNeverSent() {
        assertTrue(!editable(user)); assertTrue(editable(select) && editable(flag) && editable(date) && editable(multi) && editable(plan))
        assertEquals("{}", patch(mapOf("field:owner" to "someone"), user))
    }
}
