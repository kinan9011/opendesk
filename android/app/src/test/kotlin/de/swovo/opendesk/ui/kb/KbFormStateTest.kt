package de.swovo.opendesk.ui.kb

import de.swovo.opendesk.core.model.ChangelogCategories
import de.swovo.opendesk.core.model.ChangelogEntry
import de.swovo.opendesk.core.model.KbArticle
import de.swovo.opendesk.core.model.KbArticleDraft
import de.swovo.opendesk.core.model.KbStatus
import de.swovo.opendesk.core.support.MarkdownFormat
import de.swovo.opendesk.core.support.MarkdownFormat.Op
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class MarkdownFormatTest {
    private fun fmt(text: String, a: Int, b: Int, op: Op) = MarkdownFormat.apply(text, a, b, op)

    @Test fun boldAndItalicWrapTheSelectionAndUnwrapIt() {
        assertEquals("a **b** c", fmt("a b c", 2, 3, Op.Bold).text); assertEquals("a *b* c", fmt("a b c", 2, 3, Op.Italic).text)
        val on = fmt("a b c", 2, 3, Op.Bold); assertEquals("a b c", fmt(on.text, on.start, on.end, Op.Bold).text)
        val empty = fmt("ab", 1, 1, Op.Bold); assertEquals("a****b", empty.text); assertEquals(3, empty.start)
    }

    @Test fun headingCyclesAndListsToggleOnEveryLineOfTheSelection() {
        assertEquals("# Title", fmt("Title", 0, 0, Op.Heading).text); assertEquals("## Title", fmt("# Title", 0, 0, Op.Heading).text); assertEquals("### Title", fmt("## Title", 0, 0, Op.Heading).text); assertEquals("Title", fmt("### Title", 0, 0, Op.Heading).text)
        assertEquals("- a\n- b", fmt("a\nb", 0, 3, Op.Bullet).text); assertEquals("a\nb", fmt("- a\n- b", 0, 7, Op.Bullet).text)
        assertEquals("1. a\n2. b", fmt("a\nb", 0, 3, Op.Numbered).text); assertEquals("> a", fmt("a", 0, 0, Op.Quote).text)
        assertEquals("x\n- y", fmt("x\ny", 2, 3, Op.Bullet).text)
    }

    @Test fun codeAndLink() {
        assertEquals("a `b` c", fmt("a b c", 2, 3, Op.Code).text); assertEquals("```\nx\ny\n```", fmt("x\ny", 0, 3, Op.Code).text)
        val link = fmt("see docs", 4, 8, Op.Link); assertEquals("see [docs](https://)", link.text); assertEquals("see [docs](https://".length, link.start)
    }

    @Test fun whatTheBarWritesIsAlwaysTheStrictMarkdownAndSurvivesTheRoundTrip() {
        val bar = fmt("Hello world", 0, 5, Op.Bold).text
        assertEquals(bar, de.swovo.opendesk.core.support.KbMarkdown.toMarkdown(de.swovo.opendesk.core.support.KbMarkdown.toHtml(bar)))
    }
}

class KbFormStateTest {
    private val article = KbArticle("a1", "c1", "Refund policy", "refund-policy", "Short", "<h2>Intro</h2><p>Text</p>", KbStatus.Published)

    @Test fun anUntouchedFormSendsTheStoredBodyAndNoSlug() {
        val input = KbArticleForm.of(article).toInput(isUpdate = true)
        assertNull("an unchanged body is not sent at all", input.bodyHtml); assertNull(input.json()["body_html"]); assertNull(input.slug); assertEquals("c1", input.collectionId); assertEquals(KbStatus.Published, input.status)
    }

    @Test fun aChangedBodyIsSentAsTheHtmlOfItsMarkdownAndNeverBefore() {
        val form = KbArticleForm.of(article)
        assertEquals("## Intro\n\nText", form.markdown)
        assertEquals("<h2>Intro</h2><p>Changed</p>", form.copy(markdown = "## Intro\n\nChanged").toInput(true).bodyHtml)
    }

    @Test fun aBodyTheTextEditorCannotCarryIsSentBackAsItWasEvenIfTheFormWasEdited() {
        val table = article.copy(bodyHtml = "<table><tr><td>x</td></tr></table>")
        val form = KbArticleForm.of(table); assertFalse(form.bodyEditable)
        // (Repair S1: the stored body is no longer sent back; a read-only body is never part of an update.)
        assertNull(form.copy(title = "New title", markdown = "typed over it").toInput(true).bodyHtml); assertNull(form.copy(title = "x").toInput(true).json()["body_html"])
    }

    @Test fun theSlugFollowsTheTitleUntilItIsEditedAndIsSentOnlyThen() {
        val created = KbArticleForm().withTitle("Getting started!"); assertEquals("getting-started", created.slug); assertEquals("getting-started", created.toInput(false).slug)
        val edited = created.withSlug("custom").withTitle("Other"); assertEquals("custom", edited.slug)
        val updated = KbArticleForm.of(article).withTitle("Refund rules"); assertEquals("refund-rules", updated.slug); assertNull("an existing article's address is not changed by retitling", updated.toInput(true).slug)
        assertEquals("custom", KbArticleForm.of(article).withSlug("custom").toInput(true).slug)
    }

    @Test fun problemsAreFixedTextAndACollectionMustBeOneTheListHolds() {
        val form = KbArticleForm(title = " ", slug = "Bad Slug", collectionId = "c9")
        assertEquals(setOf(FormProblem.NoTitle, FormProblem.BadSlug, FormProblem.BadCollection), form.problems(setOf("c1")).toSet())
        assertTrue(KbArticleForm(title = "T", slug = "ok-slug", collectionId = "c1").problems(setOf("c1")).isEmpty())
    }

    @Test fun theBodyOfTheJsonIsTheFormsAndASealedDraftComesBackOverTheForm() {
        val form = KbArticleForm.of(article).withTitle("Typed title").copy(markdown = "## Intro\n\nDraft words", status = KbStatus.Draft)
        val back = KbArticleForm.of(article).withSealed(form.draftJson())
        assertEquals("Typed title", back.title); assertEquals("## Intro\n\nDraft words", back.markdown); assertEquals(KbStatus.Draft, back.status)
        val table = KbArticleForm.of(article.copy(bodyHtml = "<table></table>")).withSealed(form.draftJson()); assertEquals("", table.markdown)
        assertEquals("garbage is ignored", KbArticleForm.of(article), KbArticleForm.of(article).withSealed("not json"))
    }

    @Test fun anAiDraftFillsTheFormButNeverOverwritesAnEditedAddress() {
        val form = KbArticleForm().withSlug("mine").withDraft(KbArticleDraft("Refund steps", "<p>Do this</p>", "Short"))
        assertEquals("Refund steps", form.title); assertEquals("mine", form.slug); assertEquals("Do this", form.markdown); assertEquals("Short", form.excerpt)
    }

    @Test fun aNewArticleSendsItsBodyAndItsCollectionAsNullWhenNone() {
        val input = KbArticleForm(title = "T", markdown = "Hello").toInput(false)
        assertEquals("<p>Hello</p>", input.bodyHtml); assertNull(input.collectionId)
        assertEquals(JsonNull, input.json()["collection_id"])
    }
}

class RepairBodyOnlyWhenChangedTest {
    private val article = KbArticle("a1", "c1", "Refund policy", "refund-policy", "Short", "<h2>Intro</h2><p>Text</p>", KbStatus.Published)
    private val entry = ChangelogEntry("e1", "New inbox", "new-inbox", "Short", "<p>Body</p>", listOf("Fixes"), KbStatus.Published, "2026-03-05T08:30:00Z")

    @Test fun anUpdateThatOnlyChangesTheTitleCarriesNoBodyForArticlesAndEntries() {
        val a = KbArticleForm.of(article).withTitle("Retitled").toInput(isUpdate = true).json()
        assertNull(a["body_html"]); assertEquals(JsonPrimitive("Retitled"), a["title"])
        val e = ChangelogForm.of(entry).withTitle("Retitled").toInput(isUpdate = true).json()
        assertNull(e["body_html"]); assertEquals(JsonPrimitive("Retitled"), e["title"])
    }

    @Test fun aChangedBodyIsPresentAndACreateAlwaysSendsItsBody() {
        assertEquals(JsonPrimitive("<h2>Intro</h2><p>Changed</p>"), KbArticleForm.of(article).copy(markdown = "## Intro\n\nChanged").toInput(true).json()["body_html"])
        assertEquals(JsonPrimitive("<p>New words</p>"), ChangelogForm.of(entry).copy(markdown = "New words").toInput(true).json()["body_html"])
        assertEquals(JsonPrimitive("<p>Hi</p>"), KbArticleForm(title = "T", markdown = "Hi").toInput(false).json()["body_html"])
        assertEquals(JsonPrimitive("<p>Hi</p>"), ChangelogForm(title = "T", markdown = "Hi").toInput(false).json()["body_html"])
    }

    @Test fun aReadOnlyBodyIsNeverSent() {
        val table = article.copy(bodyHtml = "<table><tr><td>x</td></tr></table>")
        assertNull(KbArticleForm.of(table).copy(title = "x", markdown = "typed").toInput(true).json()["body_html"])
        assertNull(ChangelogForm.of(entry.copy(bodyHtml = "<table></table>")).copy(markdown = "typed").toInput(true).json()["body_html"])
    }
}

class FormBufferTest {
    @Test fun anUntouchedFormFollowsTheRecordAndATouchedOneKeepsWhatWasTyped() {
        val buffer = FormBuffer<String>()
        assertEquals("v1", buffer.current("v1")); assertEquals("a newer record while untouched is shown", "v2", buffer.current("v2"))
        buffer.edit("typed"); assertEquals("typed", buffer.current("v3")); assertTrue(buffer.touched)
        buffer.reset(); assertEquals("v4", buffer.current("v4")); assertFalse(buffer.touched)
    }
}

class ChangelogFormTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val entry = ChangelogEntry("e1", "New inbox", "new-inbox", "Short", "<p>Body</p>", listOf("Fixes"), KbStatus.Published, "2026-03-05T08:30:00Z")

    @Test fun theDateIsReadInThePhonesZoneAndSentAsUtc() {
        val form = ChangelogForm.of(entry, zone); assertEquals("2026-03-05", form.date); assertEquals("09:30", form.time)
        assertEquals("2026-03-05T08:30:00Z", form.copy(dateEdited = true).publishedAt()); assertEquals("2026-03-05T08:00:00Z", form.withTime("").publishedAt())
    }

    @Test fun theExcerptAndTheDateAreSentOnlyWhenChanged() {
        val untouched = ChangelogForm.of(entry, zone).toInput(true); assertNull(untouched.excerpt); assertFalse(untouched.datePatched); assertNull("repair S1: an unchanged body is not sent", untouched.bodyHtml)
        val changed = ChangelogForm.of(entry, zone).withDate("2026-04-01").copy(excerpt = "New", excerptEdited = true).toInput(true)
        assertEquals("New", changed.excerpt); assertTrue(changed.datePatched); assertEquals("2026-04-01T07:30:00Z", changed.publishedAt)
        val cleared = ChangelogForm.of(entry, zone).withDate("").withTime("").toInput(true); assertTrue(cleared.datePatched); assertNull(cleared.publishedAt)
    }

    @Test fun categoriesFollowTheRulesAndCanBeRemoved() {
        var form = ChangelogForm()
        for (c in listOf("a", "b", "c", "d", "e")) form = form.addCategory(c).first
        assertEquals(ChangelogCategories.Problem.Full, form.addCategory("f").second); assertEquals(ChangelogCategories.Problem.Duplicate, form.addCategory("A").second)
        assertEquals(listOf("a", "b", "c", "d"), form.removeCategory("E").categories)
    }

    @Test fun invalidDatesAndSlugsAreProblemsNotGuesses() {
        assertEquals(setOf(FormProblem.NoTitle, FormProblem.BadDate), ChangelogForm(title = "", date = "31/03/2026").problems().toSet())
        assertEquals(setOf(FormProblem.BadDate), ChangelogForm(title = "T", date = "2026-03-31", time = "25:99").problems().toSet())
        assertTrue(ChangelogForm(title = "T", date = "2026-03-31", time = "14:30").problems().isEmpty()); assertTrue(ChangelogForm(title = "T").problems().isEmpty())
    }

    @Test fun aSealedDraftComesBackBoundedAndOverTheForm() {
        val form = ChangelogForm.of(entry, zone).withTitle("Typed").copy(categories = listOf("x", "y"), markdown = "Typed body")
        val back = ChangelogForm.of(entry, zone).withSealed(form.draftJson()); assertEquals("Typed", back.title); assertEquals(listOf("x", "y"), back.categories); assertEquals("Typed body", back.markdown)
        val long = ChangelogForm.of(entry, zone).withSealed("""{"t":"t","s":"s","se":false,"c":["1234567890123456789012345678901234567890","a","b","c","d","e","f"],"p":false,"d":"2026-01-01xxxx","tm":"10:00xxx","b":null}""")
        assertEquals(5, long.categories.size); assertEquals(32, long.categories.first().length); assertEquals("2026-01-01", long.date)
    }

    @Test fun aNewEntryDatesNothingUnlessAskedAndSendsItsBody() {
        val input = ChangelogForm(title = "T", markdown = "Hi", status = KbStatus.Published).toInput(false)
        assertFalse(input.datePatched); assertEquals("<p>Hi</p>", input.bodyHtml); assertEquals("t", "T".lowercase())
    }
}
