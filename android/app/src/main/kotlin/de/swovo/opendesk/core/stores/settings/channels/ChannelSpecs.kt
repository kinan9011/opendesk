package de.swovo.opendesk.core.stores.settings.channels

import de.swovo.opendesk.core.settings.Capability
import de.swovo.opendesk.core.settings.DisplayName
import de.swovo.opendesk.core.settings.FileTypes
import de.swovo.opendesk.core.settings.FromName
import de.swovo.opendesk.core.settings.SettingsPage
import de.swovo.opendesk.core.settings.spec.FieldSpec
import de.swovo.opendesk.core.settings.spec.FlagField
import de.swovo.opendesk.core.settings.spec.MultiField
import de.swovo.opendesk.core.settings.spec.PickField
import de.swovo.opendesk.core.settings.spec.ReadOnlyField
import de.swovo.opendesk.core.settings.spec.RecordsField
import de.swovo.opendesk.core.settings.spec.RefField
import de.swovo.opendesk.core.settings.spec.SecretField
import de.swovo.opendesk.core.settings.spec.SpecPage
import de.swovo.opendesk.core.settings.spec.StringListField
import de.swovo.opendesk.core.settings.spec.TextField
import de.swovo.opendesk.core.settings.spec.WholeField
import de.swovo.opendesk.core.stores.settings.spec.SpecListConfig
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What the Channels settings records carry, from the Go handlers. Every key is one the handler's body struct has; a key the page does not draw is never sent.
 * Mailboxes: `internal/email/api_mailboxes.go` `updateMailboxInput` 84, `mailboxConfigPatch` 62, `applyPatch` 858, `validateMailbox` 1064; there is **no native create**
 * (a mailbox needs credentials and a sign-in check; "Add a mailbox" is the own-origin web page).
 */
object ChannelSpecs {
    private val tls = listOf("tls", "starttls", "none")

    // ---- mailboxes ----
    private val mailboxName = TextField("name", "Name", 64, min = 1, rule = { DisplayName.problem("Name", it) })
    private val senderName = TextField("display_name", "Sender name", 64, rule = { DisplayName.problem("Sender name", it, optional = true) })
    private val senderFormat = TextField("from_name_format", "Sender name format", 80, rule = { FromName.problem("Sender name format", it, FromName.HELPDESK) })
    private val team = RefField("team_id", "Team", nullable = true, clearsWithEmpty = true)
    private val brand = RefField("brand_id", "Brand")
    private val status = PickField("status", "Mailbox is", listOf("active", "disabled"))
    private val imap: List<FieldSpec> = listOf(
        TextField("config.imap_host", "Receiving server", 253), WholeField("config.imap_port", "Receiving port", 1..65535), TextField("config.imap_username", "Receiving user", 254),
        PickField("config.imap_tls", "Receiving security", tls), SecretField("password", "Receiving password"),
    )
    private val smtp: List<FieldSpec> = listOf(
        TextField("config.smtp_host", "Sending server", 253), WholeField("config.smtp_port", "Sending port", 1..65535), TextField("config.smtp_username", "Sending user", 254),
        PickField("config.smtp_tls", "Sending security", tls), SecretField("smtp_password", "Sending password"),
    )
    private val mailboxShown = listOf(ReadOnlyField("email", "Address"), ReadOnlyField("forwarding_address", "Forwarding address"))

    /** Everything an update may carry (the store diffs against this). */
    val mailboxPage = SpecPage(create = emptyList(), edit = listOf(mailboxName, senderName, senderFormat, team, brand, status) + imap + smtp)

    /** What a form draws for one mailbox: the sender, and the server settings of the sides it uses (IMAP only for a mailbox that reads over IMAP, SMTP only for one that sends over SMTP). */
    fun mailboxFormPage(record: JsonObject): SpecPage {
        val inbound = (record["inbound_kind"] as? JsonPrimitive)?.content
        val outbound = (record["outbound_kind"] as? JsonPrimitive)?.content
        return SpecPage(create = emptyList(), edit = mailboxShown + listOf(mailboxName, senderName, senderFormat, team, brand, status) + (if (inbound == "imap") imap else emptyList()) + (if (outbound == "smtp") smtp else emptyList()))
    }

    /** A change that touches the connection (a server setting or a password) signs in to the servers first (`verify`) and goes through the sign-in check. */
    private fun touchesConnection(body: JsonObject) = body.containsKey("config") || body.containsKey("password") || body.containsKey("smtp_password")

    val mailboxes = SpecListConfig(
        listPath = "v1/mailboxes", itemPath = { "v1/mailboxes/$it" }, page = mailboxPage, write = Capability.write(SettingsPage.Mailboxes), eventPrefix = "mailbox.", paged = true,
        patchExtras = { body -> if (touchesConnection(body)) buildJsonObject { put("verify", true) } else JsonObject(emptyMap()) },
        signsIn = ::touchesConnection,
    )

    // ---- brands (internal/helpdesk/brands/api.go brandCreate 41, brandPatch 50; brands.go cleanBrandName 401, cleanColor 412, cleanLocale 420, cleanTitle 428, CleanSlug 333) ----
    private val slug = Regex("^[a-z0-9]+(-[a-z0-9]+)*$")
    private val hex = Regex("^#[0-9a-fA-F]{6}$")
    private val locale = Regex("^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8}){0,3}$")
    private val brandName = TextField("name", "Name", 60, min = 1, rule = { DisplayName.problem("Brand name", it) })
    private fun slugProblem(t: String) = if (t.length < 3 || !slug.matches(t)) "The address is 3 to 40 lowercase letters, digits and single dashes." else null
    /** A new brand may leave the address out (the server derives it from the name, `brands/api.go` 35); a brand that has one cannot have it emptied. */
    private val brandSlugNew = TextField("slug", "Help center address", 40, rule = { s -> s.lowercase().let { if (it.isEmpty()) null else slugProblem(it) } })
    private val brandSlug = TextField("slug", "Help center address", 40, rule = { s -> slugProblem(s.lowercase()) })
    private val brandColor = TextField("color", "Colour (#rrggbb)", 7, pattern = hex)
    private val brandLocale = TextField("locale", "Language (for example en or pt-BR)", 35, pattern = locale)
    private val brandTitle = TextField("help_center.title", "Help center title", 100, rule = { if (it.any { c -> c == '<' || c == '>' || c == '`' || c.isISOControl() }) "The title can't contain markup." else null })

    /** A new brand starts with the help center on, as the server makes it when the key is left out. */
    val brandPage = SpecPage(
        create = listOf(brandName, brandSlugNew, brandColor, brandLocale, FlagField("help_center.enabled", "Help center", onByDefault = true)),
        edit = listOf(brandName, brandSlug, brandColor, brandLocale, FlagField("help_center.enabled", "Help center"), brandTitle),
    )
    val brands = SpecListConfig(
        listPath = "v1/brands", itemPath = { "v1/brands/$it" }, page = brandPage, write = Capability.write(SettingsPage.Brands), eventPrefix = "brand.",
    )

    // ---- widgets (internal/helpdesk/widget/widgets.go widgetCreate 85, widgetPatch 93; settings.go widgetSettingsPatch 36, applyPatch 160, cleanOrigin 119) ----
    /** Unicode format characters (a zero-width joiner, a bidi mark): the server refuses them in every visitor-facing text (`widget/settings.go` `cleanLabel` 85, `cleanText` 334, `cleanGreeting`). */
    private fun hasFormat(s: String) = s.codePoints().anyMatch { Character.getType(it) == Character.FORMAT.toInt() }
    /** A line of text: no `<` `>`, no control character, no format character. [newlineOk]: the multi-line texts (`cleanText`, `cleanGreeting`) allow a newline and no other control character. */
    private fun plain(label: String, newlineOk: Boolean = false): (String) -> String? = { s -> if (s.any { c -> c == '<' || c == '>' || (c.isISOControl() && !(newlineOk && c == '\n')) } || hasFormat(s)) "$label can't contain markup or hidden characters." else null }
    private fun origin(s: String): String? {
        val u = runCatching { java.net.URI(s.trim().trimEnd('/')) }.getOrNull()
        val host = u?.host?.lowercase()
        val ok = u != null && host != null && u.userInfo == null && (u.path.isNullOrEmpty() || u.path == "/") && u.query == null && u.fragment == null &&
            (u.scheme.equals("https", true) || (u.scheme.equals("http", true) && (host == "localhost" || host == "127.0.0.1" || host.endsWith(".localhost"))))
        return if (ok) null else "A site looks like https://example.com."
    }
    private val widgetName = TextField("name", "Name", 60, min = 1, rule = plain("Name"))
    private val widgetFields: List<FieldSpec> = listOf(
        FlagField("settings.enabled", "Chat is on"),
        TextField("settings.greeting", "Greeting", 300, rule = { s -> if (s.any { c -> c.isISOControl() && c != '\n' } || hasFormat(s)) "The greeting can't contain hidden characters." else null }), TextField("settings.intro", "Introduction", 200, rule = plain("Introduction", newlineOk = true)),
        FlagField("settings.require_email", "Ask for an email address first"),
        TextField("settings.color", "Colour (#rrggbb, empty for the brand's)", 7, pattern = hex),
        PickField("settings.theme", "Theme", listOf("auto", "light", "dark")), PickField("settings.position", "Side", listOf("right", "left")),
        PickField("settings.launcher", "Launcher", listOf("icon", "label")), TextField("settings.launcher_label", "Launcher label", 24, rule = plain("Launcher label")),
        PickField("settings.radius", "Corners", listOf("square", "soft", "round")),
        TextField("settings.title", "Title", 40, rule = plain("Title")), TextField("settings.subtitle", "Subtitle", 80, rule = plain("Subtitle")),
        FlagField("settings.show_team", "Show the team"), FlagField("settings.sound", "Play sounds"), FlagField("settings.email_follow_up", "Follow up by email"),
        FlagField("settings.attachments", "Allow files"), FlagField("settings.voice_messages", "Allow voice messages"), WholeField("settings.voice_max_seconds", "Longest voice message (seconds)", 5..300),
        TextField("settings.offline_message", "Message when nobody is online", 300, rule = plain("The message", newlineOk = true)),
        StringListField("settings.allowed_origins", "Sites that may show the widget", maxItems = 20, itemMax = 200, check = ::origin),
        StringListField("settings.suggestions", "Suggested questions", maxItems = 4, itemMax = 60, check = { s -> if (s.trim().codePointCount(0, s.trim().length) < 2) "A suggestion needs at least 2 characters." else plain("A suggestion")(s) }),
        WholeField("settings.offset_x", "Distance from the side (pixels)", 0..200), WholeField("settings.offset_y", "Distance from the bottom (pixels)", 0..200),
        MultiField("settings.attachment_types", "File types visitors may send", FileTypes.ids, max = 50),
        RecordsField("settings.topics", "Topics visitors pick first", 8, check = ::topicProblem),
    )

    /** A topic (`widget/settings.go` `cleanTopics` 288, `cleanLabel` 85): the label has its whitespace collapsed, is 2 to 40 characters and has no `<` `>`, control or format character; the team is none or an id. At most 8 topics. */
    internal fun topicProblem(t: JsonObject): String? {
        val label = de.swovo.opendesk.core.settings.agent.AgentRules.fields((t["label"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()).joinToString(" ")
        val n = label.codePointCount(0, label.length)
        if (n < 2 || n > 40) return "A topic is 2 to 40 characters."
        plain("A topic")(label)?.let { return it }
        val team = (t["team_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        if (team.isNotEmpty() && !de.swovo.opendesk.core.support.Ids.ok(team)) return "A topic's team isn't valid."
        return null
    }

    /** A widget is made from its name, brand and team only: the server fills every setting, so a form never draws a setting it would not send (and what is stored is the default). */
    val widgetPage = SpecPage(
        create = listOf(widgetName, RefField("brand_id", "Brand"), RefField("team_id", "Team", nullable = true)),
        edit = listOf(widgetName, RefField("brand_id", "Brand"), RefField("team_id", "Team", nullable = true)) + widgetFields,
    )
    val widgets = SpecListConfig(
        listPath = "v1/widgets", itemPath = { "v1/widgets/$it" }, page = widgetPage, write = Capability.write(SettingsPage.Brands), eventPrefix = "widget.",
    )

    // ---- routing rules (internal/helpdesk/routing/api.go routingRuleBody 25, apply 36; rules.go cleanName 165: 1 to 80 characters, no `<` `>` or control) ----
    private val ruleName = TextField("name", "Name", 80, min = 1, rule = { s -> if (s.any { c -> c == '<' || c == '>' || c.isISOControl() }) "The name can't contain markup." else null })

    /** A rule is edited here (name, on or off, match, team); its conditions and a new rule are on the web (a rule needs at least one condition, so there is no native create). */
    val rulePage = SpecPage(create = emptyList(), edit = listOf(ruleName, FlagField("enabled", "On"), PickField("match", "Match", listOf("all", "any")), RefField("team_id", "Team")))

    /** The server's three refusals of a reorder that went stale (`routing/api.go` `reorder` 318): an id that is not a rule, a repeated id, a list that is not every rule. */
    val routingRules = SpecListConfig(
        listPath = "v1/routing-rules", itemPath = { "v1/routing-rules/$it" }, page = rulePage, write = Capability.write(SettingsPage.Routing), eventPrefix = "routing_rule.",
        reorderPath = "v1/routing-rules/reorder", staleWords = listOf("must be routing rule ids", "must not repeat", "must list every routing rule"),
    )

    // ---- phone (internal/phone/api.go update 201: name, reuse_days 0..90, assign_answered, insight_cards; a connect is the store's own call: provider, name, every credential) ----
    val phonePage = SpecPage(
        create = emptyList(),
        edit = listOf(
            TextField("name", "Name", 80, min = 1, rule = { DisplayName.problem("Name", it) }), ReadOnlyField("account_name", "Account"),
            WholeField("reuse_days", "Reuse a ticket solved within (days)", 0..90), FlagField("assign_answered", "Assign an answered call to the member who took it"),
            FlagField("insight_cards", "Show the caller in the provider's app"),
        ),
    )
    /** A connection's webhook address can end with a secret: it is cut out of every record the list keeps (it is shown on the secure overlay only). */
    val phone = SpecListConfig(
        listPath = "v1/phone/connections", itemPath = { "v1/phone/connections/$it" }, page = phonePage, write = Capability.write(SettingsPage.Phone), eventPrefix = "phone_connection.",
        sanitize = { JsonObject(it - "webhook_url") },
    )

    // ---- support channels (internal/supportchannels/api.go list 104: read only here; a rename is the store's own call because the server needs every credential again, 184) ----
    val supportPage = SpecPage(create = emptyList(), edit = emptyList())
    val supportChannels = SpecListConfig(
        listPath = "v1/support-channels/connections", itemPath = { "v1/support-channels/connections/$it" }, page = supportPage, write = Capability.write(SettingsPage.SupportChannels),
        eventPrefix = "support_channel_connection.",
    )
}
