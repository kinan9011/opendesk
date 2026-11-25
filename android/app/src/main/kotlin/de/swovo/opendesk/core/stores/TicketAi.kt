package de.swovo.opendesk.core.stores

import de.swovo.opendesk.core.ai.AiNotice
import de.swovo.opendesk.core.model.AIAnswer
import de.swovo.opendesk.core.model.AIDraft
import de.swovo.opendesk.core.model.AISummary
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.HtmlResult
import de.swovo.opendesk.core.model.KBSource
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.SuggestedReply
import de.swovo.opendesk.core.model.SuggestedReplyEnvelope
import de.swovo.opendesk.core.model.SuggestionField
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiRequest
import de.swovo.opendesk.core.support.HtmlText
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class RewriteMode(val wire: String) { Friendlier("friendlier"), MoreFormal("more_formal"), Shorter("shorter"), Longer("longer"), FixGrammar("fix_grammar"), Simplify("simplify") }

data class TicketAiState(
    val summary: AISummary? = null,
    val suggestedReply: SuggestedReply? = null,
    /** Which action is running; one at a time. */
    val busy: String? = null,
    val notice: AiNotice? = null,
    /** Ollie's answer to a question about the ticket, as plain text, with the articles it used. */
    val answer: String? = null,
    val sources: List<KBSource> = emptyList(),
)

/**
 * The AI parts of one ticket (iOS `TicketStore` AI half): summary, suggested reply, draft, rewrite, translate, ask, triage. Every request
 * carries only what the person asked for: the instruction typed, the composer text they chose to rewrite or translate, the question
 * typed, or nothing. Answers come back as text and are inserted as plain text (never HTML; the composer escapes it again when it sends).
 * Failures are fixed [AiNotice]s. Memory only.
 */
class TicketAi(ticketId: String, private val api: ApiClient) {
    val ticketId: String = Ids.require(ticketId)
    private val mutable = MutableStateFlow(TicketAiState())
    val state: StateFlow<TicketAiState> = mutable.asStateFlow()

    private suspend fun <T> run(name: String, block: suspend () -> T): T? {
        if (mutable.value.busy != null) return null
        mutable.update { it.copy(busy = name, notice = null) }
        return try {
            block()
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mutable.update { it.copy(notice = AiNotice.of(e)) }
            null
        } finally {
            mutable.update { it.copy(busy = null) }
        }
    }

    /** What the ticket already carries (`custom.ai_summary`), shown until a new one is asked for. */
    fun setSummary(summary: AISummary?) { mutable.update { it.copy(summary = summary) } }

    suspend fun loadSuggestedReply() {
        try { mutable.update { it.copy(suggestedReply = api.get<SuggestedReplyEnvelope>("v1/tickets/$ticketId/ai/suggested-reply").suggestedReply?.takeIf { r -> r.isPending }) } }
        catch (c: CancellationException) { throw c } catch (_: Exception) { }
    }

    /** A newer message means the suggestion no longer answers the latest one. */
    fun dropSuggestedReply() { mutable.update { it.copy(suggestedReply = null) } }

    suspend fun summarize() { run("summary") { api.post<AISummary>("v1/tickets/$ticketId/ai/summary", jsonBody()) }?.let { s -> mutable.update { it.copy(summary = s) } } }

    /** A draft reply as plain text for the composer, or null. [instructions] is what the person typed to steer it (nothing else is sent). */
    suspend fun draft(instructions: String?): String? = run("draft") {
        val d = api.post<AIDraft>("v1/tickets/$ticketId/ai/draft", jsonBody("instructions" to instructions?.trim()?.takeIf { it.isNotEmpty() }))
        d.bodyText.ifEmpty { HtmlText.toPlain(d.bodyHtml) }
    }

    /** The composer's own text rewritten: only the text the person chose to rewrite is sent, and what comes back is text. */
    suspend fun rewrite(text: String, mode: RewriteMode, instructions: String? = null): String? {
        if (text.isBlank()) return null
        return run("rewrite") { HtmlText.toPlain(api.post<HtmlResult>("v1/ai/rewrite", jsonBody("html" to HtmlText.fromPlain(text), "mode" to mode.wire, "instructions" to instructions?.trim()?.takeIf { it.isNotEmpty() })).value) }
    }

    suspend fun translate(text: String, target: String): String? {
        if (text.isBlank() || !LANG.matches(target)) return null
        return run("translate") {
            val r = api.post<de.swovo.opendesk.core.model.AITranslation>("v1/ai/translate", jsonBody("html" to HtmlText.fromPlain(text), "target" to target))
            (r.html?.let { HtmlText.toPlain(it) } ?: r.text).orEmpty()
        }
    }

    suspend fun ask(question: String) {
        val q = question.trim().take(500).ifEmpty { return }
        run("ask") { api.post<AIAnswer>("v1/tickets/$ticketId/ai/ask", jsonBody("question" to q)) }?.let { a -> mutable.update { it.copy(answer = HtmlText.toPlain(a.answerHtml), sources = a.sources) } }
    }

    fun clearAnswer() { mutable.update { it.copy(answer = null, sources = emptyList()) } }

    /** Ollie triages the ticket (priority, labels, sentiment); with [apply] it sets them. The ticket's own events bring the result back. */
    suspend fun triage(apply: Boolean) { run("triage") { api.post<kotlinx.serialization.json.JsonElement>("v1/tickets/$ticketId/ai/triage", jsonBody("apply" to apply)) } }

    suspend fun dismissSuggestion(field: SuggestionField) { run("dismiss") { api.delete("v1/tickets/$ticketId/ai/suggestions/${field.wire}") } }

    /** Sends Ollie's suggested reply as it is: one action, one key (a retry of it replays). */
    suspend fun sendSuggestedReply(reply: SuggestedReply): Message? {
        Ids.require(reply.id)
        val sent = run("suggested") { api.post<Message>("v1/tickets/$ticketId/ai/suggested-reply/${reply.id}/send", jsonBody(), idempotencyKey = "suggested-reply-${reply.id}") }
        if (sent != null) mutable.update { it.copy(suggestedReply = null) }
        return sent
    }

    suspend fun dismissSuggestedReply(reply: SuggestedReply) {
        Ids.require(reply.id)
        // The card goes only when the dismissal really ran (not when Ollie was busy and the call was skipped).
        if (run("dismiss") { api.delete("v1/tickets/$ticketId/ai/suggested-reply/${reply.id}") } != null) mutable.update { it.copy(suggestedReply = null) }
    }

    private companion object { val LANG = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,2}$") }
}

/** The languages Ollie translates a reply into (as the iPhone app lists them); a target outside the list is never sent. */
object TranslateTargets {
    val all: List<Pair<String, String>> = listOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "pt" to "Portuguese",
        "it" to "Italian", "nl" to "Dutch", "pl" to "Polish", "ja" to "Japanese", "zh" to "Chinese",
    )
    fun of(code: String): Pair<String, String>? = all.firstOrNull { it.first == code }
}
