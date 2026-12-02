package de.swovo.opendesk.core.settings.agent

import de.swovo.opendesk.core.settings.SettingsPage
import java.time.LocalDate

/**
 * What the agent overview does with what the server answers, from `internal/ai/agent_api.go` (`reportRange` 337: `from` and `to` as `YYYY-MM-DD`, a date `to` is inclusive, `to` after
 * `from` and at most 367 days apart), `internal/ai/agentsetup/agentsetup.go` (the eight step ids) and `internal/ai/agent_review.go` (`ImproveInput`: a question of 3 to 4,000 characters and an
 * answer of 1 to 4,000, both after a trim). Nothing here is read from an answer's own words: the setup steps are named by id, with the app's own copy.
 */
object OverviewRules {
    enum class Range(val days: Int, val label: String) { Week(7, "7 days"), Month(30, "30 days"), Quarter(90, "90 days") }

    /** The `from` and `to` of a range ending on [today] (UTC, as the server reads a bare date): the last [Range.days] days, today included. */
    fun dates(range: Range, today: LocalDate): Pair<String, String> = today.minusDays((range.days - 1).toLong()).toString() to today.toString()

    /** A share as a whole percent, or a dash when there is nothing to divide by. */
    fun percent(n: Int, of: Int): String = if (of <= 0) "–" else "${Math.round(n * 100.0 / of)}%"

    const val QUESTION_MIN = 3
    const val QUESTION_MAX = 4000
    const val ANSWER_MAX = 4000

    private fun chars(s: String) = s.codePointCount(0, s.length)

    /** The line for a better answer the server would refuse, or null. The text is counted in characters after a trim, as the server counts it. */
    fun improveProblem(question: String, answer: String): String? {
        val q = chars(question.trim()); val a = chars(answer.trim())
        return when {
            q < QUESTION_MIN || q > QUESTION_MAX -> "The question is 3 to 4000 characters."
            a < 1 || a > ANSWER_MAX -> "The answer is 1 to 4000 characters."
            else -> null
        }
    }

    /** One step of the setup checklist: the app's own words, and the page that does it (null: the step names nothing the app can open). */
    data class Step(val title: String, val why: String, val action: String, val page: SettingsPage?)

    private val steps = mapOf(
        "ai_on" to Step("Turn on AI", "The agent needs AI switched on for the workspace before it can answer anyone.", "Open AI settings", SettingsPage.Ai),
        "identity" to Step("Name your agent and tell it how to help", "A name, a picture and instructions make answers sound like your team.", "Set up the bot", SettingsPage.Bots),
        "knowledge" to Step("Give it something to know", "The agent answers only from published help articles and ready knowledge sources.", "Add knowledge", SettingsPage.Knowledge),
        "tools" to Step("Connect tools", "Let the agent look up orders or accounts in your own systems.", "Connect a tool", SettingsPage.Tools),
        "playground" to Step("Test it in the playground", "Ask a few real questions and check the answers before visitors do.", "Open the playground", SettingsPage.Playground),
        "widget" to Step("Install the chat widget", "Visitors reach the agent through the widget on your site.", "Open widgets", SettingsPage.Brands),
        "answers_on" to Step("Let the agent answer chats", "Turn on answers so the agent replies to visitors and hands off when it should.", "Open behaviour", SettingsPage.Behaviour),
        "email_answers" to Step("Answer email too", "Turn the agent on for a mailbox to draft or send email replies.", "Open mailboxes", SettingsPage.Mailboxes),
    )

    /** The copy and target of a setup step id; an id the app does not know is null (it is shown by its title as plain text, with no action). */
    fun step(id: String): Step? = steps[id]
    val stepIds: Set<String> get() = steps.keys

    fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

    /** `slug__tool` as the report names a tool, shown as `slug · tool`. */
    fun toolName(raw: String): String = raw.replace("__", " · ")

    /** The share of calls that failed, as the iOS page words it for a screen reader. */
    fun failedShare(calls: Int, errors: Int): String = "${percent(errors, calls)} of calls failed"
}
