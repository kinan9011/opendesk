package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.WhatsAppButton
import de.swovo.opendesk.core.model.WhatsAppTemplate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppTemplatesTest {
    private fun template(
        body: String = "Hello {{1}}, your order {{2}} shipped.", header: String = "", headerContent: String = "", status: String = "APPROVED",
        buttons: List<WhatsAppButton> = emptyList(), id: String = "tpl1",
    ) = WhatsAppTemplate(id = id, connectionId = "c1", name = "shipped", language = "en", category = "UTILITY", status = status, headerType = header, headerContent = headerContent, bodyContent = body, buttons = buttons)

    private fun form(t: WhatsAppTemplate, params: Map<String, String> = emptyMap(), headerText: String = "", buttons: Map<Int, String> = emptyMap(), media: String? = null) =
        WhatsAppTemplates.Form(t, params, headerText, buttons, media)

    // MARK: placeholders

    @Test fun placeholdersByNumberKeepTheOrderTheyAppear() {
        assertEquals(listOf("2", "1"), WhatsAppTemplates.placeholders("Order {{2}} for {{1}}"))
    }

    @Test fun placeholdersByNameAndSpacesInsideTheBraces() {
        assertEquals(listOf("name", "order_id"), WhatsAppTemplates.placeholders("Hi {{name}}, {{ order_id }} is ready"))
    }

    @Test fun aRepeatedPlaceholderIsOneField() {
        assertEquals(listOf("1"), WhatsAppTemplates.placeholders("{{1}} and again {{1}}"))
    }

    @Test fun textWithNoPlaceholderOrAHalfOpenOneHasNone() {
        assertEquals(emptyList<String>(), WhatsAppTemplates.placeholders("Plain text"))
        assertEquals(emptyList<String>(), WhatsAppTemplates.placeholders("Broken {{1 and {2}} and {{}} and {{a b}}"))
        assertEquals(emptyList<String>(), WhatsAppTemplates.placeholders(""))
    }

    // MARK: what is offered

    @Test fun onlyApprovedTemplatesWithAHeaderTheAppCanFillAreOffered() {
        val list = listOf(
            template(id = "ok"), template(id = "paused", status = "PAUSED"), template(id = "pending", status = "PENDING"), template(id = "rejected", status = "REJECTED"),
            template(id = "lower", status = "approved"), template(id = "loc", header = "LOCATION"), template(id = "img", header = "IMAGE"), template(id = "txt", header = "TEXT", headerContent = "Hi"),
        )
        assertEquals(listOf("ok", "lower", "img", "txt"), WhatsAppTemplates.approved(list).map { it.id })
    }

    // MARK: the form

    @Test fun aMissingValueIsRefusedByName() {
        val f = form(template(), mapOf("1" to "Bo"))
        assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.Missing("2")), f.problems())
        assertFalse(f.valid)
    }

    @Test fun aBlankValueIsMissingToo() {
        assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.Missing("1"), WhatsAppTemplates.Problem.Missing("2")), form(template(), mapOf("1" to "  ", "2" to "")).problems())
    }

    @Test fun aFilledFormHasNoProblem() {
        assertTrue(form(template(), mapOf("1" to "Bo", "2" to "#42")).valid)
        assertTrue(form(template(body = "No variables here")).valid)
    }

    @Test fun aValueOf1024CharactersPassesAndOneMoreIsRefused() {
        val t = template(body = "Code {{1}}")
        assertTrue(form(t, mapOf("1" to "a".repeat(1024))).valid)
        assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.TooLong("1", 1024)), form(t, mapOf("1" to "a".repeat(1025))).problems())
    }

    @Test fun fiftyValuesPassAndFiftyOneAreRefused() {
        fun many(n: Int) = template(body = (1..n).joinToString(" ") { "{{$it}}" })
        fun values(n: Int) = (1..n).associate { it.toString() to "v" }
        assertTrue(form(many(50), values(50)).valid)
        assertTrue(form(many(51), values(51)).problems().contains(WhatsAppTemplates.Problem.TooMany))
    }

    @Test fun aTextHeaderVariableNeedsItsValueUpTo60Characters() {
        val t = template(body = "Body", header = "TEXT", headerContent = "Order {{1}}")
        assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.MissingHeaderText), form(t).problems())
        assertTrue(form(t, headerText = "x".repeat(60)).valid)
        assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.HeaderTextTooLong(60)), form(t, headerText = "x".repeat(61)).problems())
    }

    @Test fun aFixedTextHeaderAsksForNothing() {
        assertTrue(form(template(body = "Body", header = "TEXT", headerContent = "Our shop")).valid)
    }

    @Test fun aMediaHeaderNeedsAFile() {
        for (kind in listOf("IMAGE", "VIDEO", "DOCUMENT")) {
            val t = template(body = "Body", header = kind)
            assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.MissingHeaderFile), form(t).problems())
            assertTrue(form(t, media = "att1").valid)
        }
    }

    @Test fun aUrlButtonWithAVariableNeedsAValueAndAStaticOneDoesNot() {
        val buttons = listOf(WhatsAppButton("QUICK_REPLY", "Thanks"), WhatsAppButton("URL", "Track", "https://x.test/t/{{1}}"), WhatsAppButton("URL", "Site", "https://x.test"))
        val t = template(body = "Body", buttons = buttons)
        assertEquals(listOf(WhatsAppTemplates.UrlButton(1, "Track", "https://x.test/t/{{1}}", true), WhatsAppTemplates.UrlButton(2, "Site", "https://x.test", false)), WhatsAppTemplates.urlButtons(t))
        assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.MissingButton(1)), form(t).problems())
        assertTrue(form(t, buttons = mapOf(1 to "abc")).valid)
        assertEquals(listOf<WhatsAppTemplates.Problem>(WhatsAppTemplates.Problem.ButtonTooLong(1, 2000)), form(t, buttons = mapOf(1 to "a".repeat(2001))).problems())
        assertTrue(form(t, buttons = mapOf(1 to "a".repeat(2000))).valid)
    }

    // MARK: what is sent

    @Test fun theBodySendsTheTemplateIdAndTheValuesAsTyped() {
        val body = form(template(), mapOf("1" to " Bo ", "2" to "#42")).body()
        assertEquals("tpl1", body["template_id"]!!.jsonPrimitive.content)
        assertEquals(mapOf("1" to "Bo", "2" to "#42"), body["params"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content })
        assertFalse(body.containsKey("header_text")); assertFalse(body.containsKey("header_media_id")); assertFalse(body.containsKey("button_urls"))
    }

    @Test fun theBodyNeverCarriesTheTemplatesOwnTextOrAFilledMessage() {
        val body = form(template(), mapOf("1" to "Bo", "2" to "#42")).body().toString()
        assertFalse(body.contains("Hello")); assertFalse(body.contains("shipped"))
    }

    @Test fun headerAndButtonValuesGoUnderTheirOwnKeys() {
        val t = template(body = "Body {{name}}", header = "TEXT", headerContent = "Order {{1}}", buttons = listOf(WhatsAppButton("URL", "Track", "https://x.test/{{1}}")))
        val body = form(t, mapOf("name" to "Bo"), headerText = "A1", buttons = mapOf(0 to "zz")).body()
        assertEquals("A1", body["header_text"]!!.jsonPrimitive.content)
        assertEquals(mapOf("0" to "zz"), body["button_urls"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content })
        assertEquals("Bo", body["params"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        val media = form(template(body = "Body", header = "IMAGE"), media = "att9").body()
        assertEquals("att9", media["header_media_id"]!!.jsonPrimitive.content)
    }

    @Test fun anInvalidFormBuildsNoBody() {
        assertNull(form(template(), mapOf("1" to "Bo")).bodyOrNull())
    }

    // MARK: the preview (display only)

    @Test fun thePreviewShowsValuesWhereTyped_andTheNameWhereNot() {
        assertEquals("Hello Bo, your order {{2}} shipped.", WhatsAppTemplates.preview("Hello {{1}}, your order {{2}} shipped.", mapOf("1" to "Bo")))
        assertEquals("Hello Bo, your order #42 shipped.", WhatsAppTemplates.preview("Hello {{1}}, your order {{2}} shipped.", mapOf("1" to "Bo", "2" to "#42")))
        assertEquals("A {{x}} B", WhatsAppTemplates.preview("A {{ x }} B", mapOf("x" to "  ")))
    }

    @Test fun aTypedValueThatLooksLikeAPlaceholderIsNotFilledAgain() {
        assertEquals("Hi {{2}} and 9", WhatsAppTemplates.preview("Hi {{1}} and {{2}}", mapOf("1" to "{{2}}", "2" to "9")))
    }

    // MARK: free-form replies

    @Test fun aFreeFormReplyKeepsTheLimitsOfTheContract() {
        assertNull(WhatsAppLimits.problem(text = "a".repeat(4096), files = 0))
        assertEquals(WhatsAppLimits.Problem.TextTooLong, WhatsAppLimits.problem(text = "a".repeat(4097), files = 0))
        assertNull(WhatsAppLimits.problem(text = "a".repeat(1024), files = 1))
        assertEquals(WhatsAppLimits.Problem.CaptionTooLong, WhatsAppLimits.problem(text = "a".repeat(1025), files = 1))
        assertNull(WhatsAppLimits.problem(text = "", files = 1))
        assertEquals(WhatsAppLimits.Problem.OneFile, WhatsAppLimits.problem(text = "x", files = 2))
    }
}
