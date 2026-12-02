package de.swovo.opendesk.core.stores.settings.spec

import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.spec.FlagField
import de.swovo.opendesk.core.settings.spec.MultiField
import de.swovo.opendesk.core.settings.spec.PickField
import de.swovo.opendesk.core.settings.spec.ReadOnlyField
import de.swovo.opendesk.core.settings.spec.RecordsField
import de.swovo.opendesk.core.settings.spec.RefField
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.settings.spec.SpecRule
import de.swovo.opendesk.core.settings.spec.TextField
import de.swovo.opendesk.core.settings.spec.WholeField
import de.swovo.opendesk.core.settings.spec.RealField
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What the Inbox settings records carry, from the Go handlers (`internal/helpdesk/resources`: `labels.go` `tagBody` 104 and `tagGroupBody` 700,
 * `fields.go` `fieldCreateBody` 31 and `fieldPatchBody` 42, `settings.go` `slaPolicyWriteBody` 42). A key that is create-only is in `create` and not in `edit`.
 */
object InboxSpecs {
    val colors = listOf("gray", "red", "orange", "amber", "yellow", "lime", "green", "teal", "cyan", "blue", "indigo", "violet", "purple", "pink", "rose")
    val scopes = listOf("tickets", "contacts", "companies")
    val priorities = listOf("low", "normal", "high", "urgent")
    val fieldTypes = listOf("text", "long_text", "number", "select", "multi_select", "date", "checkbox", "url", "email", "user")
    val entities = listOf("ticket", "contact", "company")
    /** The server's label name rule (`domain.CleanTagName`): letters, numbers, spaces and - _ . / : & + #. */
    private val tagChars = Regex("""^[\p{L}\p{N} _.:/&+#-]+$""")

    // ---- labels ----
    private val tagCommon = listOf(
        TextField("name", "Name", 50, min = 1, pattern = tagChars), PickField("color", "Colour", colors, autoLabel = "Automatic"), TextField("description", "Description", 300),
        RefField("group_id", "Group", nullable = true), MultiField("applies_to", "Applies to", scopes, min = 1, max = 3, byDefault = scopes),
    )
    val tagPage = SpecPage(create = tagCommon, edit = tagCommon + listOf(FlagField("archived", "Archived"), ReadOnlyField("usage", "Used")))
    val tags = SpecListConfig(
        listPath = "v1/tags", itemPath = { "v1/tags/$it" }, page = tagPage, write = Capability.write(SettingsPage.Labels), eventPrefix = "tag.", reorderPath = "v1/tags/reorder",
    )

    private val groupCommon = listOf(TextField("name", "Name", 50, min = 1), PickField("color", "Colour", colors, nullable = true), FlagField("exclusive", "At most one label of the group per record"))
    val groupPage = SpecPage(create = groupCommon, edit = groupCommon)
    val groups = SpecListConfig(
        listPath = "v1/tag-groups", itemPath = { "v1/tag-groups/$it" }, page = groupPage, write = Capability.write(SettingsPage.Labels), eventPrefix = "tag_group.", reorderPath = "v1/tag-groups/reorder",
    )

    // ---- custom fields ----
    private val optionId = Regex("^[a-z0-9_-]{1,40}$")
    private fun optionProblem(o: JsonObject): String? {
        val label = (o["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        val id = (o["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val color = (o["color"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when {
            label.isEmpty() -> "Every option needs a name."
            label.length > 60 -> "Keep an option's name to 60 characters."
            id != null && !optionId.matches(id) -> "An option's id is not in the right form."
            color != null && color !in colors -> "An option's colour is not in the list."
            else -> null
        }
    }
    private val selectTypes = setOf("select", "multi_select")

    fun fieldPage(entity: String): SpecPage {
        val rules = listOf(
            SpecRule { base, body ->
                val type = (body["type"] as? JsonPrimitive)?.content ?: (base["type"] as? JsonPrimitive)?.content
                val options = body["options"] as? JsonArray
                if (options != null && options.isNotEmpty() && type !in selectTypes) "Only select fields have options." else null
            },
            SpecRule { _, body -> if ((body["required_on_solve"] as? JsonPrimitive)?.content == "true" && entity != "ticket") "Required on solve is for ticket fields only." else null },
        )
        val common = listOf(TextField("name", "Name", 60, min = 1), RecordsField("options", "Options", 200, check = ::optionProblem), FlagField("required_on_solve", "Required to solve"), TextField("description", "Description", 300))
        return SpecPage(
            create = common + listOf(PickField("type", "Type", fieldTypes, required = true), TextField("key", "Key", 40, pattern = Regex("^[a-z][a-z0-9_]{0,39}$"))),
            edit = common + listOf(FlagField("archived", "Archived"), ReadOnlyField("type", "Type"), ReadOnlyField("key", "Key")),
            rules = rules,
        )
    }

    fun fields(entity: String) = SpecListConfig(
        listPath = "v1/custom-fields", itemPath = { "v1/custom-fields/$it" }, page = fieldPage(entity), write = Capability.write(SettingsPage.CustomFields), eventPrefix = "custom_field.",
        listQuery = mapOf("entity" to entity), createExtra = buildJsonObject { put("entity", entity) }, reorderPath = "v1/custom-fields/reorder",
        reorderBody = { ids -> buildJsonObject { put("entity", entity); put("ids", JsonArray(ids.map { JsonPrimitive(it) })) } },
    )

    // ---- SLA policies ----
    private val slaCommon = listOf(
        TextField("name", "Name", 200, min = 1), PickField("priority", "Priority", priorities, nullable = true),
        WholeField("first_response_minutes", "First response", 1..525_600), WholeField("resolution_minutes", "Resolution", 1..525_600),
        FlagField("business_hours", "Count business hours only"), FlagField("enabled", "On", onByDefault = true), RefField("team_id", "Team", nullable = true),
    )
    val slaPage = SpecPage(create = slaCommon, edit = slaCommon)
    val sla = SpecListConfig(
        listPath = "v1/sla-policies", itemPath = { "v1/sla-policies/$it" }, page = slaPage, write = Capability.write(SettingsPage.Sla), eventPrefix = "sla_policy.",
    )

    // ---- assignment and triage (routing.go `assignmentPatch` 42, `triagePatch` 62) ----
    val assignModes = listOf("none", "round_robin", "load_balanced")
    val notifyModes = listOf("auto", "everyone", "leads", "off")
    val triageFields = listOf("priority", "severity", "labels", "team")

    private fun ruleProblem(o: JsonObject): String? {
        val type = (o["target_type"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val target = (o["target_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val mode = (o["mode"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when {
            type != "mailbox" && type != "team" -> "A rule is for a mailbox or a team."
            target == null || !de.swovo.opendesk.core.support.Ids.ok(target) -> "A rule names a mailbox or a team from the list."
            mode !in assignModes -> "A rule needs a way to assign."
            else -> null
        }
    }

    val assignmentPage = SpecPage(
        create = emptyList(),
        edit = listOf(
            PickField("mode", "Default way to assign", assignModes), WholeField("auto_away_minutes", "Away after (minutes, 0 is off)", 0..1440),
            PickField("new_ticket_notify", "Who hears of a new ticket", notifyModes), FlagField("followup_keeps_assignee", "A follow-up goes to the closed ticket's assignee"),
            PickField("chat_mode", "Way to assign chats", assignModes), ReadOnlyField("chat_skill_id", "Chat skill"), RecordsField("rules", "Rules", 200, check = ::ruleProblem),
        ),
        rules = listOf(
            SpecRule { _, body -> (body["auto_away_minutes"] as? JsonPrimitive)?.content?.toIntOrNull()?.takeIf { it in 1..9 }?.let { "Away after is 0 (off) or 10 to 1440 minutes." } },
            SpecRule { _, body ->
                val rules = (body["rules"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
                val keys = rules.map { "${(it["target_type"] as? JsonPrimitive)?.content}:${(it["target_id"] as? JsonPrimitive)?.content}" }
                if (keys.toSet().size != keys.size) "Each mailbox and team takes one rule." else null
            },
        ),
    )
    val assignment = SpecSingletonConfig("v1/assignment", assignmentPage, Capability.write(SettingsPage.Assignment))

    val triagePage = SpecPage(
        create = emptyList(),
        edit = listOf(
            FlagField("auto_triage", "Triage new tickets"), MultiField("fields", "What triage may set", triageFields, max = 4), FlagField("assign_after_triage", "Assign after triage"),
            RealField("threshold", "Confidence needed to apply (0.5 to 0.99)", 0.5, 0.99), ReadOnlyField("engine", "Engine", pick = "provider"),
        ),
    )
    val triage = SpecSingletonConfig("v1/triage", triagePage, Capability.write(SettingsPage.Triage))

    // ---- automations (settings.go `automationWriteBody` 130): the rules themselves (conditions, actions) are never in a body from the phone ----
    val triggers = listOf("ticket_created", "customer_replied", "agent_replied", "ticket_updated", "call_ended")
    val callFields = listOf("call_outcome", "call_direction", "call_missed_reason", "call_time", "call_line", "call_tag")

    /** What the server checks when a trigger changes, against the rules the automation already has (`hd.ValidateActionTrigger`, `UsesCallFields`). */
    fun triggerProblem(base: JsonObject, trigger: String): String? {
        val actions = (base["actions"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("type") as? JsonPrimitive)?.content }
        val fields = (base["conditions"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("field") as? JsonPrimitive)?.content }
        return when {
            trigger != "ticket_created" && "merge_into_open_ticket" in actions -> "This automation merges tickets, which only works when a ticket is created."
            trigger == "ticket_updated" && "run_procedure" in actions -> "This automation runs a procedure, which doesn't work when a ticket is updated."
            trigger != "call_ended" && fields.any { it in callFields } -> "This automation has call conditions, which need the call ended trigger."
            else -> null
        }
    }
    private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())

    val automationPage = SpecPage(
        create = emptyList(),
        edit = listOf(TextField("name", "Name", 200, min = 1), PickField("trigger", "When", triggers), FlagField("enabled", "On")),
        rules = listOf(SpecRule { base, body -> (body["trigger"] as? JsonPrimitive)?.content?.let { triggerProblem(base, it) } }),
    )
    val automations = SpecListConfig(
        listPath = "v1/automations", itemPath = { "v1/automations/$it" }, page = automationPage, write = Capability.write(SettingsPage.Automations), eventPrefix = "automation.",
    )

    // ---- the workspace's AI settings (`hd.AISettingsPatch`, ai/handlers.go 126): read inside `/v1/ai/config`, changed by `PATCH /v1/ai/settings` ----
    val aiPage = SpecPage(
        create = emptyList(),
        edit = listOf(
            FlagField("enabled", "AI on for this workspace"), FlagField("auto_triage", "Triage new tickets"), FlagField("auto_summarize", "Summarise tickets"), FlagField("widget_answers", "Answer in the chat widget"),
            FlagField("assistant", "Ollie, the assistant"), FlagField("assistant_peer", "Agent-to-agent"), FlagField("draft_tools", "Drafts look up facts with connected tools"),
            TextField("tone", "Reply tone", 200, pattern = Regex("^[^<>`]*$")), PickField("reply_language", "Reply language", listOf("customer", "workspace")), TextField("instructions", "Instructions", 2000),
            WholeField("widget_max_replies", "Widget replies in one conversation", 1..100), RealField("widget_monthly_cap_usd", "Widget monthly cap (US dollars, 0 is none)", 0.0, 10_000.0), FlagField("widget_collect_email", "The widget asks for an email"),
        ),
    )
    val ai = SpecSingletonConfig("v1/ai/settings", aiPage, Capability.write(SettingsPage.Ai), readPath = "v1/ai/config", select = { (it["features"] as? JsonObject) ?: JsonObject(emptyMap()) },
        available = { (it["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true })

    // ---- integrations (integrations/api.go 420): name and on/off; connecting is the web's ----
    val integrationPage = SpecPage(create = emptyList(), edit = listOf(TextField("name", "Name", 64, min = 1), FlagField("enabled", "On")))
    val integrations = SpecListConfig(
        listPath = "v1/integrations", itemPath = { "v1/integrations/$it" }, page = integrationPage, write = Capability.write(SettingsPage.Integrations), eventPrefix = "integration.",
    )
}
