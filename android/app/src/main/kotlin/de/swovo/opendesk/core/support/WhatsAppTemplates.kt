package de.swovo.opendesk.core.support

import de.swovo.opendesk.core.model.WhatsAppTemplate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * An approved WhatsApp template and the values that fill it (contracts/whatsapp.md "Templates"). The values go to the server as typed; Meta fills
 * the message the customer receives from its own approved template. The client never builds that text: [preview] is a display copy for the agent.
 */
object WhatsAppTemplates {
    const val MAX_VALUES = 50
    const val MAX_VALUE = 1024
    const val MAX_HEADER = 60
    const val MAX_BUTTON = 2000
    private const val OPEN = "{{"
    private const val CLOSE = "}}"

    /** A placeholder in a text: its key (a name or a number) and the range `[start, end)` of the whole `{{ }}`. */
    private data class Mark(val key: String, val start: Int, val end: Int)

    private fun keyChar(c: Char) = c.code < 128 && (c.isLetterOrDigit() || c == '_')

    /** Every well formed placeholder, in the order it appears: two braces, a key of letters, digits and `_` (spaces around it allowed), two braces. */
    private fun marks(text: String): List<Mark> {
        val out = mutableListOf<Mark>()
        var from = 0
        while (true) {
            val open = text.indexOf(OPEN, from)
            if (open < 0) break
            val close = text.indexOf(CLOSE, open + OPEN.length)
            val key = if (close < 0) null else text.substring(open + OPEN.length, close).trim()
            if (close >= 0 && !key.isNullOrEmpty() && key.all(::keyChar)) { out += Mark(key, open, close + CLOSE.length); from = close + CLOSE.length } else from = open + 1
        }
        return out
    }

    /** A placeholder's key as it reads in the template, for a field's label. */
    fun tag(key: String): String = OPEN + key + CLOSE

    /** The distinct placeholders of a text, in the order they first appear (what Meta expects). */
    fun placeholders(text: String): List<String> = marks(text).map { it.key }.distinct()

    /** Only what Meta approved, and with a header the app can fill (none, text, image, video or document). */
    fun approved(list: List<WhatsAppTemplate>): List<WhatsAppTemplate> =
        list.filter { it.status.trim().equals("APPROVED", ignoreCase = true) && headerKind(it) in HEADERS }

    private val HEADERS = setOf("", "TEXT", "IMAGE", "VIDEO", "DOCUMENT")

    fun headerKind(t: WhatsAppTemplate): String = t.headerType.trim().uppercase()

    /** The media header kind (IMAGE, VIDEO or DOCUMENT) that needs a file, else null. */
    fun mediaHeader(t: WhatsAppTemplate): String? = headerKind(t).takeIf { it == "IMAGE" || it == "VIDEO" || it == "DOCUMENT" }

    /** The variable of a text header, else null (a fixed header asks for nothing). */
    fun headerVariable(t: WhatsAppTemplate): String? = if (headerKind(t) == "TEXT") placeholders(t.headerContent).firstOrNull() else null

    /** The size a header file of this kind may have, in bytes. */
    fun mediaLimit(kind: String): Long = when (kind) { "IMAGE" -> 5L shl 20; "VIDEO" -> 16L shl 20; else -> 25L shl 20 }

    /** A URL button: [index] is its place among all the template's buttons (the key Meta expects), [variable] when its address has a placeholder to fill. */
    data class UrlButton(val index: Int, val text: String, val url: String, val variable: Boolean)

    fun urlButtons(t: WhatsAppTemplate): List<UrlButton> =
        t.buttons.mapIndexedNotNull { i, b -> if (b.type?.trim().equals("URL", ignoreCase = true)) UrlButton(i, b.text.orEmpty(), b.url.orEmpty(), (b.url ?: "").contains(OPEN)) else null }

    sealed interface Problem {
        data class Missing(val name: String) : Problem
        data class TooLong(val name: String, val max: Int) : Problem
        data object TooMany : Problem
        data object MissingHeaderText : Problem
        data class HeaderTextTooLong(val max: Int) : Problem
        data object MissingHeaderFile : Problem
        data class MissingButton(val index: Int) : Problem
        data class ButtonTooLong(val index: Int, val max: Int) : Problem
    }

    /** What the agent filled in for one template; [problems] is empty when it may be sent. */
    class Form(val template: WhatsAppTemplate, val params: Map<String, String>, val headerText: String, val buttonValues: Map<Int, String>, val headerMediaId: String?) {
        val placeholders: List<String> = placeholders(template.bodyContent)
        private val headerVariable = headerVariable(template)
        private val mediaKind = mediaHeader(template)
        private val valueButtons = urlButtons(template).filter { it.variable }

        fun problems(): List<Problem> = buildList {
            if (placeholders.size > MAX_VALUES) add(Problem.TooMany)
            for (p in placeholders) {
                val v = params[p].orEmpty().trim()
                if (v.isEmpty()) add(Problem.Missing(p)) else if (v.length > MAX_VALUE) add(Problem.TooLong(p, MAX_VALUE))
            }
            if (headerVariable != null) {
                val v = headerText.trim()
                if (v.isEmpty()) add(Problem.MissingHeaderText) else if (v.length > MAX_HEADER) add(Problem.HeaderTextTooLong(MAX_HEADER))
            }
            if (mediaKind != null && headerMediaId.isNullOrBlank()) add(Problem.MissingHeaderFile)
            for (b in valueButtons) {
                val v = buttonValues[b.index].orEmpty().trim()
                if (v.isEmpty()) add(Problem.MissingButton(b.index)) else if (v.length > MAX_BUTTON) add(Problem.ButtonTooLong(b.index, MAX_BUTTON))
            }
        }

        val valid: Boolean get() = problems().isEmpty()

        /** The send body (`WhatsAppTemplateSendBody`): the template's id and the values. Refuses a form that has a problem, so nothing incomplete is ever asked of the server. */
        fun body(): JsonObject {
            require(valid) { "the template form is not complete" }
            return buildJsonObject {
                put("template_id", JsonPrimitive(template.id))
                if (placeholders.isNotEmpty()) put("params", buildJsonObject { for (p in placeholders) put(p, JsonPrimitive(params[p].orEmpty().trim())) })
                if (headerVariable != null) put("header_text", JsonPrimitive(headerText.trim()))
                if (mediaKind != null) put("header_media_id", JsonPrimitive(headerMediaId.orEmpty()))
                if (valueButtons.isNotEmpty()) put("button_urls", buildJsonObject { for (b in valueButtons) put(b.index.toString(), JsonPrimitive(buttonValues[b.index].orEmpty().trim())) })
            }
        }

        fun bodyOrNull(): JsonObject? = if (valid) body() else null
    }

    /**
     * The text with the typed values shown where its placeholders are, for the agent to read before sending: a value that is empty leaves the placeholder.
     * One pass, so a value that looks like a placeholder is not filled again. Display only: it is never sent, Meta fills what the customer gets.
     */
    fun preview(text: String, values: Map<String, String>): String {
        val out = StringBuilder(text.length + 32)
        var at = 0
        for (m in marks(text)) {
            out.append(text, at, m.start)
            val v = values[m.key].orEmpty().trim()
            if (v.isNotEmpty()) out.append(v) else out.append(OPEN).append(m.key).append(CLOSE)
            at = m.end
        }
        return out.append(text, at, text.length).toString()
    }
}

/** What a free-form WhatsApp reply may carry (contracts/whatsapp.md "The 24-hour window"): one file at most, a caption of 1024 characters, else 4096. */
object WhatsAppLimits {
    const val TEXT = 4096
    const val CAPTION = 1024

    enum class Problem { OneFile, CaptionTooLong, TextTooLong }

    fun problem(text: String, files: Int): Problem? = when {
        files > 1 -> Problem.OneFile
        files == 1 -> if (text.length > CAPTION) Problem.CaptionTooLong else null
        else -> if (text.length > TEXT) Problem.TextTooLong else null
    }

    fun words(p: Problem): String = when (p) {
        Problem.OneFile -> "WhatsApp takes one file per message. Remove the file to attach another."
        Problem.CaptionTooLong -> "A caption on a file can be 1,024 characters at most."
        Problem.TextTooLong -> "A WhatsApp message can be 4,096 characters at most."
    }
}
