package de.swovo.opendesk.core.stores.settings.agent

import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.agent.AgentRules
import de.swovo.opendesk.core.settings.botlook.BotLooks
import de.swovo.opendesk.core.settings.agent.AgentText
import de.swovo.opendesk.core.settings.agent.McpRules
import de.swovo.opendesk.core.settings.spec.ChoiceField
import de.swovo.opendesk.core.settings.spec.FieldSpec
import de.swovo.opendesk.core.settings.spec.FlagField
import de.swovo.opendesk.core.settings.spec.MultiField
import de.swovo.opendesk.core.settings.spec.RealField
import de.swovo.opendesk.core.settings.spec.RecordsField
import de.swovo.opendesk.core.settings.spec.SecretField
import de.swovo.opendesk.core.settings.spec.WholeField
import de.swovo.opendesk.core.stores.settings.spec.SpecSingletonConfig
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.booleanOrNull
import de.swovo.opendesk.core.settings.spec.ObjectField
import de.swovo.opendesk.core.settings.spec.PickField
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.settings.spec.SpecRule
import de.swovo.opendesk.core.settings.spec.StringListField
import de.swovo.opendesk.core.settings.spec.TextField
import de.swovo.opendesk.core.settings.spec.at
import de.swovo.opendesk.core.stores.settings.spec.SpecListConfig
import kotlinx.serialization.json.JsonPrimitive

/** The agent pages' records: the fields each may carry, with the Go file and line of the handler that decides what the server takes. */
object AgentSpecs {
    // ---- bots (internal/ai/bots/api.go create 322, update 380; rules bots.go 430-560; look.go 213) ----
    val TONES = listOf("friendly", "professional", "playful", "concise", "warm", "custom")
    val REPLY_LENGTHS = listOf("short", "medium", "detailed")
    val EMOJI_LEVELS = listOf("none", "some", "lots")

    private fun text(key: String, label: String, max: Int) = TextField(key, label, max, rule = { AgentRules.botText(label, it, max, false).problem })
    private fun lines(key: String, label: String, max: Int) = TextField(key, label, max, multiline = true, rule = { AgentRules.botText(label, it, max, true).problem })

    private val name = TextField("name", "Name", AgentRules.BOT_NAME_MAX, min = 1, rule = { AgentRules.botName(it).problem })
    private val role = text("role", "Role", 60)
    private val language = TextField("language", "Language", 40, rule = { AgentRules.language(it).problem })
    private val look = ObjectField("look", "Look", default = BotLooks.OLLIE.toJson(), check = { BotLooks.problem(it) })
    private val tone = PickField("personality.tone", "Tone", TONES, default = "friendly")
    /** A new bot has no box for the words of a custom tone, so it cannot pick one: it can after it is made. */
    private val toneNew = PickField("personality.tone", "Tone", TONES - "custom", default = "friendly")
    private val replyLength = PickField("personality.reply_length", "Reply length", REPLY_LENGTHS, default = "short")
    private val emoji = PickField("personality.emoji", "Emoji", EMOJI_LEVELS, default = "none")
    private val customTone = text("personality.custom_tone", "Custom tone", 200)
    private val instructions = TextField("personality.instructions", "Instructions", 4000, multiline = true, rule = { AgentRules.instructions(it).problem })
    private val greeting = lines("personality.greeting", "Greeting", 300)
    private val handoff = lines("personality.handoff_message", "Handoff message", 300)
    private val signOff = lines("personality.sign_off", "Email sign-off", 200)
    private val topics = StringListField("personality.blocked_topics", "Topics to decline", 20, 100) { AgentRules.botTopics(listOf(it)).problem }

    /** A custom tone needs its words (`Apply` bots.go 553): looked at on what the bot will be after this change. */
    private val customToneNeedsWords = SpecRule { base, body ->
        val toneNow = ((body.at("personality.tone") ?: base.at("personality.tone")) as? JsonPrimitive)?.content
        val wordsNow = ((body.at("personality.custom_tone") ?: base.at("personality.custom_tone")) as? JsonPrimitive)?.content.orEmpty()
        if (toneNow == "custom" && wordsNow.isBlank()) "Describe the custom tone." else null
    }

    val botPage = SpecPage(
        create = listOf<FieldSpec>(name, role, language, look, toneNew, replyLength, emoji),
        edit = listOf(name, role, language, look, tone, customTone, replyLength, emoji, instructions, greeting, handoff, signOff, topics),
        rules = listOf(customToneNeedsWords),
    )

    /** The words of the server's `422` for a reorder that went stale (`reorder` bots/api.go 606): one line for an unknown, a repeated or a missing id. */
    val bots = SpecListConfig(
        listPath = "v1/bots", itemPath = { "v1/bots/$it" }, page = botPage, write = Capability.write(SettingsPage.Bots), eventPrefix = "bot.",
        reorderPath = "v1/bots/reorder", staleWords = listOf("must list every bot of the workspace once"),
    )

    // ---- behaviour (ai/handlers.go update 126, hd/ai.go ValidateAIPatch 153): read inside `/v1/ai/config` (`features`), changed by `PATCH /v1/ai/settings` ----
    /** [models] are the ids `GET /v1/ai/models` listed (empty until read, or when it could not be): the model field offers only those. */
    fun behaviourPage(models: () -> List<String>) = SpecPage(
        create = emptyList(),
        edit = listOf(
            FlagField("widget_answers", "Let the agent answer chats"), ChoiceField("widget_model", "Agent model", models),
            WholeField("widget_max_replies", "Replies per conversation", 1..100),
            StringListField("widget_blocked_topics", "Topics to decline", 20, 100) { AgentRules.workspaceTopics(listOf(it)).problem },
            RealField("widget_monthly_cap_usd", "Monthly spending cap (US dollars, 0 is none)", 0.0, 10_000.0), FlagField("widget_collect_email", "Ask for an email before handing off"),
        ),
    )

    fun behaviour(models: () -> List<String>) = SpecSingletonConfig(
        "v1/ai/settings", behaviourPage(models), Capability.write(SettingsPage.Behaviour), readPath = "v1/ai/config", select = { (it["features"] as? JsonObject) ?: JsonObject(emptyMap()) },
        available = { (it["enabled"] as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull ?: true }, refusal = { if (AgentText.codeOf(it) == "ai_disabled") AgentText.AI_DISABLED else null },
    )

    // ---- knowledge (internal/ai/knowledge/api.go create 117 / 440, rules 277-400, update 173 / 640); three lists over `?kind=` ----
    private val sourceNameNew = TextField("name", "Name (optional)", 100, rule = { if (it.isEmpty()) null else AgentRules.knowledgeName(it).problem })
    private val sourceName = TextField("name", "Name", 100, min = 1, rule = { AgentRules.knowledgeName(it).problem })
    private val sourceEnabled = FlagField("enabled", "Used for answers")
    private val siteUrl = TextField("website.url", "Address", 2000, min = 1, rule = { McpRules.siteUrlProblem(it) })
    private val maxPages = WholeField("website.max_pages", "Pages to read", 1..500, default = 100)
    private val recrawl = PickField("website.recrawl", "Read it again", listOf("off", "weekly"), default = "weekly")
    private val include = StringListField("website.include", "Only these paths", 20, 200) { AgentRules.prefixes(listOf(it)).problem }
    private val exclude = StringListField("website.exclude", "Skip these paths", 20, 200) { AgentRules.prefixes(listOf(it)).problem }
    private val question = TextField("snippet.question", "Question", 300, min = 1, rule = { AgentRules.snippetQuestion(it).problem })
    private val answer = TextField("snippet.answer", "Answer", 4000, min = 1, multiline = true, rule = { AgentRules.snippetAnswer(it).problem })

    val websitePage = SpecPage(create = listOf(sourceNameNew, siteUrl, maxPages, recrawl, include, exclude), edit = listOf(sourceName, sourceEnabled, siteUrl, maxPages, recrawl, include, exclude))
    val snippetPage = SpecPage(create = listOf(sourceNameNew, question, answer), edit = listOf(sourceName, sourceEnabled, question, answer))
    val filePage = SpecPage(create = emptyList(), edit = listOf(sourceName, sourceEnabled))

    fun knowledge(kind: String, page: SpecPage) = SpecListConfig(
        listPath = "v1/ai/knowledge", itemPath = { "v1/ai/knowledge/$it" }, page = page, write = Capability.write(SettingsPage.Knowledge), eventPrefix = "ai_knowledge.",
        refusal = { if (AgentText.codeOf(it) == "knowledge_limit") AgentText.KNOWLEDGE_LIMIT else null }, listQuery = mapOf("kind" to kind), createExtra = kotlinx.serialization.json.buildJsonObject { kotlinx.serialization.json.JsonPrimitive(kind).let { put("kind", it) } },
    )

    // ---- procedures (internal/ai/procedures.go create 119, rules 213-300) ----
    /** [bots] are the ids of the workspace's bots as read (empty until read, or when it could not be). */
    fun procedurePage(bots: () -> List<String> = { emptyList() }): SpecPage {
        val name = TextField("name", "Name", 80, min = 1, rule = { AgentRules.procedureName(it).problem })
        val whenLine = TextField("when", "Use this when", 300, min = 1, rule = { AgentRules.procedureWhen(it).problem })
        val instructions = TextField("instructions", "Instructions", 8000, min = 1, multiline = true, rule = { AgentRules.procedureInstructions(it).problem })
        val enabled = FlagField("enabled", "On", onByDefault = true)
        val channels = MultiField("channels", "Where it applies", listOf("chat", "email"), byDefault = listOf("chat", "email"))
        val botIds = MultiField("bot_ids", "Only for these bots (none: every bot)", emptyList(), max = 50, byDefault = emptyList(), source = bots)
        return SpecPage(create = listOf(name, whenLine, instructions, enabled, channels, botIds), edit = listOf(name, whenLine, instructions, enabled, channels, botIds))
    }

    val procedurePage: SpecPage = procedurePage()

    fun procedures(bots: () -> List<String>) = SpecListConfig(
        listPath = "v1/ai/procedures", itemPath = { "v1/ai/procedures/$it" }, page = procedurePage(bots), write = Capability.write(SettingsPage.Procedures), eventPrefix = "ai_procedure.",
    )

    // ---- tool servers (internal/ai/mcp/handlers.go create 265, update 351, `applyAuth` 114, `validHeaderName` 66, `validSecretValue` 74) ----
    private val toolName = TextField("name", "Name", 60, min = 1, rule = { McpRules.nameProblem(it) })
    private val toolUrl = TextField("url", "Address", 2000, min = 1, rule = { McpRules.urlProblem(it) })
    private val toolEnabled = FlagField("enabled", "On")
    private val authKind = PickField("auth.kind", "Sign-in", listOf("none", "bearer", "header"), default = "none")
    private val authToken = SecretField("auth.token", "Bearer token", maxBytes = 16_384) { McpRules.secretProblem("The token", it) }
    private val authHeaderName = TextField("auth.header_name", "Header name", McpRules.HEADER_NAME_MAX, rule = { if (it.isEmpty()) null else McpRules.headerNameProblem(it) })
    private val authHeaderValue = SecretField("auth.header_value", "Header value", maxBytes = 16_384) { McpRules.secretProblem("The header value", it) }

    private fun kindOf(record: JsonObject, body: JsonObject) = ((body.at("auth.kind") ?: record.at("auth.kind")) as? JsonPrimitive)?.content ?: "none"

    /** What the server would refuse about a sign-in and a new address, looked at on what the server will be after this change (`applyAuth`, and "Enter the token again for the new address"). */
    private val authRules = SpecRule { base, body ->
        val creating = base.isEmpty()
        val kindNow = kindOf(base, body)
        val kindBefore = if (creating) "none" else kindOf(base, JsonObject(emptyMap()))
        val token = (body.at("auth.token") as? JsonPrimitive)?.content.orEmpty()
        val value = (body.at("auth.header_value") as? JsonPrimitive)?.content.orEmpty()
        val headerName = ((body.at("auth.header_name") ?: base.at("auth.header_name")) as? JsonPrimitive)?.content.orEmpty()
        val urlChanged = !creating && body["url"] != null
        when {
            kindNow == "oauth" && (token.isNotEmpty() || value.isNotEmpty()) -> "This server signs in with OAuth on the web. A token or header value typed here isn't used."
            kindNow == "none" && (token.isNotEmpty() || value.isNotEmpty()) -> "Choose Bearer token or Custom header for a secret, or clear it."
            kindNow == "bearer" && token.isEmpty() && (creating || kindBefore != "bearer") -> "Enter the bearer token."
            kindNow == "header" && headerName.isBlank() -> "Enter the header name."
            kindNow == "header" && value.isEmpty() && (creating || kindBefore != "header") -> "Enter the header value."
            urlChanged && kindNow == "bearer" && token.isEmpty() -> "Enter the token again for the new address."
            urlChanged && kindNow == "header" && value.isEmpty() -> "Enter the header value again for the new address."
            else -> null
        }
    }

    val toolPage = SpecPage(
        create = listOf(toolName, toolUrl, authKind, authToken, authHeaderName, authHeaderValue),
        edit = listOf(toolName, toolUrl, toolEnabled, PickField("auth.kind", "Sign-in", listOf("none", "bearer", "header")), authToken, authHeaderName, authHeaderValue),
        rules = listOf(authRules),
    )

    val tools = SpecListConfig(
        listPath = "v1/ai/mcp-servers", itemPath = { "v1/ai/mcp-servers/$it" }, page = toolPage, write = Capability.write(SettingsPage.Tools), eventPrefix = "ai_mcp_server.",
        refusal = { AgentText.codeOf(it)?.let { code -> mapOf("unknown_tool" to AgentText.TOOL_UNKNOWN, "conflict" to AgentText.TOOL_CONFLICT)[code] } },
        signsIn = { body -> body["url"] != null || body["auth"] != null },
        // The server needs `auth.kind` in every `auth` object: it is the record's own, or the one being chosen.
        patchFrom = { record, body ->
            val auth = body["auth"] as? JsonObject
            if (auth == null) JsonObject(emptyMap()) else JsonObject(mapOf("auth" to JsonObject(auth + ("kind" to JsonPrimitive(kindOf(record, body))))))
        },
    )

    // ---- agent tests (internal/ai/agent_tests.go create 150, rules 236-345): the conversation and the expectations are lists the server replaces whole ----
    private fun JsonObject.line(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    private fun rowsOf(a: kotlinx.serialization.json.JsonArray) = a.filterIsInstance<JsonObject>().map { it.line("role") to it.line("text") }
    private fun expectationRowsOf(a: kotlinx.serialization.json.JsonArray) = a.filterIsInstance<JsonObject>().map { it.line("kind") to it.line("value") }

    private val testMessages = RecordsField("messages", "Conversation", 6, default = listOf(kotlinx.serialization.json.buildJsonObject { put("role", "visitor"); put("text", "") }), check = { AgentRules.testMessageProblem(it.line("role"), it.line("text")) })
    private val testExpectations = RecordsField("expectations", "What the answer must do", 10, check = { AgentRules.expectation(it.line("kind"), it.line("value")).problem })
    private val testRules = SpecRule { base, body ->
        val messages = body["messages"] as? kotlinx.serialization.json.JsonArray
        val expectations = body["expectations"] as? kotlinx.serialization.json.JsonArray
        when {
            base.isEmpty() && messages == null -> "Write the conversation: at least a message from the visitor."
            base.isEmpty() && expectations == null -> "Say what the answer must do."
            messages != null -> AgentRules.testMessagesProblem(rowsOf(messages))
            expectations != null -> AgentRules.expectations(expectationRowsOf(expectations)).problem
            else -> null
        } ?: if (messages != null && expectations != null) AgentRules.expectations(expectationRowsOf(expectations)).problem else null
    }

    val testPage = SpecPage(
        create = listOf(TextField("name", "Name (optional)", 200), testMessages, testExpectations),
        edit = listOf(TextField("name", "Name", 200, min = 1), testMessages, testExpectations),
        rules = listOf(testRules),
    )

    val tests = SpecListConfig(
        listPath = "v1/ai/agent/tests", itemPath = { "v1/ai/agent/tests/$it" }, page = testPage, write = Capability.write(SettingsPage.Tests), eventPrefix = "ai_agent_test.",
    )
}
