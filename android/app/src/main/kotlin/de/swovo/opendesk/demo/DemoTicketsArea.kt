package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Activity
import de.swovo.opendesk.core.model.ActivityActor
import de.swovo.opendesk.core.model.AppNotification
import de.swovo.opendesk.core.model.Attachment
import de.swovo.opendesk.core.model.Channel
import de.swovo.opendesk.core.model.ContactRef
import de.swovo.opendesk.core.model.MailboxCount
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Message
import de.swovo.opendesk.core.model.MessageAuthor
import de.swovo.opendesk.core.model.MessageKind
import de.swovo.opendesk.core.model.NotificationTicket
import de.swovo.opendesk.core.model.Priority
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.model.Tag
import de.swovo.opendesk.core.model.TagRef
import de.swovo.opendesk.core.model.SharedDraft
import de.swovo.opendesk.core.model.SharedDraftBy
import de.swovo.opendesk.core.model.SideThread
import de.swovo.opendesk.core.model.SideThreadCreated
import de.swovo.opendesk.core.model.ThreadStatus
import de.swovo.opendesk.core.model.Team
import de.swovo.opendesk.core.model.Ticket
import de.swovo.opendesk.core.model.TicketCounts
import de.swovo.opendesk.core.model.TicketListSummary
import de.swovo.opendesk.core.model.TicketStatus
import de.swovo.opendesk.core.model.TeamCount
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.model.CustomFieldDef
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.net.ApiJson
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicInteger

/**
 * The inbox, the ticket, its thread and the notifications, answered from memory. A write changes the lists the next read
 * sees (a reply is in the thread and in the row's preview, a status moves the ticket between folders); nothing is kept
 * anywhere else. The shapes follow `internal/helpdesk` (the Go handlers), not the iPhone demo's.
 */
internal class DemoTicketsArea(private val world: DemoWorld, private val backend: DemoBackend) : DemoBackend.Area {
    private val tickets = mutableListOf<Ticket>()
    private val messages = HashMap<String, MutableList<Message>>()
    private val activities = HashMap<String, MutableList<Activity>>()
    private val notifications = mutableListOf<AppNotification>()
    private val serial = AtomicInteger(1000)
    private var nextNumber = 0
    /** A merged ticket: source id to the ticket it went into (it stays, closed and empty, and leaves every list). */
    private val merged = HashMap<String, String>()
    private val threads = HashMap<String, MutableList<SideThread>>()
    private val drafts = HashMap<String, SharedDraft>()
    /** The member's reply drafts (`reply-draft`): kept only while a reply is scheduled or its words wait to be taken back. */
    private val replyDrafts = HashMap<String, de.swovo.opendesk.core.model.ReplyDraft>()

    private class Seed(val subject: String, val contact: String, val status: TicketStatus, val assignee: UserRef?, val priority: Priority, val channel: Channel, val tags: List<String>, val hoursAgo: Double, val thread: List<Pair<Boolean, String>>, val team: String = "team-support")

    init {
        val me = world.me
        val seeds = listOf(
            Seed("Invoice shows the wrong company name", "con-1", TicketStatus.Open, null, Priority.Normal, Channel.Email, listOf("tag-billing"), 1.2, listOf(true to "Hello, the invoice for March shows Orchard Studio but we are called Orchard Studios. Can you fix it before our accountant closes the books on Friday?")),
            Seed("Can't log in on my phone", "con-2", TicketStatus.Open, me, Priority.High, Channel.Chat, listOf("tag-bug"), 0.4, listOf(true to "I sign in and the app just spins. It works on my laptop.", false to "Thanks Tom. Which version of the app do you have? Settings, then About shows it."), ),
            Seed("How do I add a teammate?", "con-3", TicketStatus.Pending, me, Priority.Low, Channel.Email, listOf("tag-setup"), 26.0, listOf(true to "We just signed up. How do we invite two colleagues?", false to "You can invite people from Settings, then Members. Tell me if you get stuck and I will walk you through it.")),
            Seed("Export my data as a spreadsheet", "con-4", TicketStatus.Open, world.priya, Priority.Normal, Channel.Email, listOf("tag-idea"), 5.5, listOf(true to "Is there a way to export all of last quarter's tickets to a spreadsheet? Our finance team wants it.")),
            Seed("Refund for a duplicate charge", "con-5", TicketStatus.Open, null, Priority.Urgent, Channel.Email, listOf("tag-billing"), 0.9, listOf(true to "I was charged twice this month. Please refund one of the charges. I attached the receipts."), "team-billing"),
            Seed("The widget covers my cookie banner", "con-6", TicketStatus.Open, world.leo, Priority.Normal, Channel.Chat, listOf("tag-bug"), 7.0, listOf(true to "The chat bubble sits right on top of our cookie banner on small screens.", false to "That is a fair catch. I can move it up on mobile. Could you share the page address?")),
            Seed("Dark mode for the help center", "con-7", TicketStatus.Open, null, Priority.Low, Channel.Email, listOf("tag-idea"), 30.0, listOf(true to "Our readers asked for a dark mode on the help center. Is it planned?")),
            Seed("Thank you!", "con-8", TicketStatus.Solved, me, Priority.Low, Channel.Email, emptyList(), 52.0, listOf(true to "Just wanted to say the last fix worked perfectly.", false to "Great to hear, Ben. Enjoy!")),
            Seed("Change the email that gets alerts", "con-9", TicketStatus.Open, me, Priority.Normal, Channel.Email, listOf("tag-setup"), 3.0, listOf(true to "We changed our shared mailbox. How do we update where alerts go?")),
            Seed("Slow search on large inbox", "con-10", TicketStatus.Pending, world.mia, Priority.High, Channel.Email, listOf("tag-bug"), 18.0, listOf(true to "Searching our inbox takes about ten seconds now.", false to "Thanks Dev. We are looking at it and will update you tomorrow.")),
            Seed("Where can I read the terms?", "con-11", TicketStatus.Solved, world.priya, Priority.Low, Channel.Chat, emptyList(), 70.0, listOf(true to "Where can I find your terms of service?", false to "They are in the footer of our website. Here is the link: https://example.com/terms")),
            Seed("Add a second brand to our account", "con-12", TicketStatus.Open, null, Priority.Normal, Channel.Email, listOf("tag-setup"), 9.0, listOf(true to "We run two shops. Can we show a different logo for each on the help center?")),
            Seed("You won a prize, click here", "con-4", TicketStatus.Open, null, Priority.Low, Channel.Email, emptyList(), 15.0, listOf(true to "Congratulations, claim your reward now."), "team-support"),
        )
        seeds.forEachIndexed { i, s ->
            val id = "tkt-${i + 1}"
            val thread = s.thread.mapIndexed { n, (inbound, text) ->
                val hours = s.hoursAgo + (s.thread.size - 1 - n) * 2.0
                Message(
                    id = "msg-${i + 1}-${n + 1}", ticketId = id, kind = MessageKind.Reply, direction = if (inbound) "inbound" else "outbound",
                    author = if (inbound) MessageAuthor("contact", contact = world.person(s.contact)) else MessageAuthor("user", user = s.assignee ?: me),
                    bodyHtml = "<p>${text.escapeHtml()}</p>", bodyText = text, subject = s.subject, fromEmail = if (inbound) world.person(s.contact).email.orEmpty() else "help@cedar.example",
                    fromName = if (inbound) world.person(s.contact).name else (s.assignee ?: me).name, to = listOf(if (inbound) "help@cedar.example" else world.person(s.contact).email.orEmpty()),
                    deliveryStatus = if (inbound) "" else if (s.channel == Channel.Chat) "none" else "sent", createdAt = world.iso(hours),
                )
            }
            messages[id] = thread.toMutableList()
            // A teammate's internal note: the screen shows it, and it is not the demo member's to edit or delete.
            if (i == 0) messages[id]!! += Message(
                id = "msg-1-note", ticketId = id, kind = MessageKind.Note, direction = "outbound", author = MessageAuthor("user", user = world.priya),
                bodyHtml = "<p>Billing confirmed the new name. Please correct it on the next invoice too.</p>", bodyText = "Billing confirmed the new name. Please correct it on the next invoice too.",
                subject = s.subject, fromEmail = "help@cedar.example", fromName = world.priya.name, createdAt = world.iso(s.hoursAgo / 2),
            )
            val last = thread.last()
            nextNumber = 1200 + i + 1
            tickets += Ticket(
                id = id, number = nextNumber, subject = s.subject, status = s.status, priority = s.priority, channel = s.channel, mailboxId = world.mailbox.id,
                contact = world.person(s.contact), assignee = s.assignee, teamId = s.team, tags = s.tags.map { t -> world.tags.first { it.id == t }.ref },
                lastMessageAt = last.createdAt, lastCustomerMessageAt = thread.lastOrNull { it.isInbound }?.createdAt, lastMessagePreview = last.bodyText.take(140),
                messageCount = thread.size, spam = s.subject.startsWith("You won"), createdAt = thread.first().createdAt, updatedAt = last.createdAt,
            )
            activities[id] = mutableListOf(Activity("act-$id-1", id, ActivityActor("system"), "created", JsonNull, thread.first().createdAt))
        }
        listOf(
            Triple("customer_replied", "tkt-2", 0.4), Triple("assigned", "tkt-9", 3.0), Triple("new_ticket", "tkt-5", 0.9), Triple("mentioned", "tkt-6", 6.0), Triple("customer_replied", "tkt-3", 26.0),
        ).forEachIndexed { i, (type, ticket, hours) ->
            val t = tickets.first { it.id == ticket }
            notifications += AppNotification("ntf-${i + 1}", type, NotificationTicket(t.id, t.number, t.subject), buildJsonObject { put("contact", buildJsonObject { put("name", t.contact?.name.orEmpty()) }) }, readAt = if (i >= 3) world.iso(hours) else null, createdAt = world.iso(hours))
        }
    }

    @Synchronized fun forContact(id: String): List<Ticket> = tickets.filter { it.contact?.id == id && !it.spam && it.id !in merged }.sortedByDescending { it.lastMessageAt }

    private fun String.escapeHtml() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    /** What the server's outbox would publish after a write, so the lists and the open ticket the person sees follow it. */
    private fun announce(type: String, ticket: Ticket, message: Message? = null) {
        val data = buildJsonObject {
            put("ticket_id", ticket.id)
            if (message == null) put("ticket", ApiJson.encodeToJsonElement(Ticket.serializer(), ticket)) else put("message", ApiJson.encodeToJsonElement(Message.serializer(), message))
        }
        backend.publish(type, data)
    }

    private fun ticket(id: String): Int = tickets.indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That ticket does not exist.") }

    private fun userById(id: String?): UserRef? = world.agents.firstOrNull { it.id == id }

    /** The keys of a ticket list query (`listIn` in tickets.go, and `ticketBulkQuery`'s body): the rest of a GET's query (sort, limit, cursor) is not a filter, and Go ignores what it does not know there. */
    private val filterKeys = setOf(
        "status", "priority", "severity", "assignee", "team_id", "team_not", "mailbox_id", "mailbox_not", "received_at", "brand_id", "widget_id", "tag", "tag_not", "untagged",
        "channel", "channel_not", "contact_id", "contact_not", "company_not", "view_id", "q", "spam", "merged",
    )
    private val statuses = listOf("open", "pending", "on_hold", "solved", "closed")
    private val priorities = listOf("low", "normal", "high", "urgent")
    private val severities = listOf("sev1", "sev2", "sev3", "sev4", "none")
    private val channelWords = listOf("email", "chat", "api", "portal", "phone")
    /** The teams the demo member is in (`team_id=mine`). */
    private val myTeams = setOf("team-support")

    private fun words(v: String?): List<String> = v.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    private fun validEnum(raw: String?, allowed: List<String>, name: String) {
        for (w in words(raw)) if (w !in allowed) problem(422, "validation_failed", "$name must be one of ${allowed.joinToString(", ")}")
    }

    /** A saved view's filters as the query's own words, so a view and a request merge the way `mergeFilters` does (the request's non-empty keys win). */
    private fun viewWords(f: de.swovo.opendesk.core.model.TicketFilters): Map<String, String> = buildMap {
        f.status?.let { put("status", it.joinToString(",")) }; f.priority?.let { put("priority", it.joinToString(",")) }; f.severity?.let { put("severity", it.joinToString(",")) }
        f.assignee?.let { put("assignee", it) }; f.teamId?.let { put("team_id", it) }; f.teamNot?.let { put("team_not", it) }; f.mailboxId?.let { put("mailbox_id", it) }
        f.mailboxNot?.let { put("mailbox_not", it) }; f.contactNot?.let { put("contact_not", it) }; f.companyNot?.let { put("company_not", it) }; f.tag?.let { put("tag", it) }
        f.tagNot?.let { put("tag_not", it) }; f.channel?.let { put("channel", it) }; f.channelNot?.let { put("channel_not", it.joinToString(",")) }; f.q?.let { put("q", it) }
        f.brandId?.let { put("brand_id", it) }; f.widgetId?.let { put("widget_id", it) }; f.receivedAt?.let { put("received_at", it) }; if (f.untagged == true) put("untagged", "true")
    }.filterValues { it.isNotEmpty() }

    /** `ticketListQuery`: the view (when asked for) merged with the request, then checked word by word. A value Go would refuse is a 422 here. */
    private fun resolveFilters(q: Map<String, String>): Map<String, String> {
        val request = q.filterKeys { it in filterKeys && it != "view_id" }.filterValues { it.isNotEmpty() }.toMutableMap()
        if (request["untagged"] == "false") request.remove("untagged")
        val view = q["view_id"]?.takeIf { it.isNotEmpty() }
        val base = view?.let { id -> viewWords((world.views.firstOrNull { it.id == id } ?: problem(422, "validation_failed", "view not found")).filters ?: de.swovo.opendesk.core.model.TicketFilters()) }.orEmpty()
        val out = base.toMutableMap().also { it.putAll(request) }
        if (base["untagged"] == "true" || request["untagged"] == "true") out["untagged"] = "true"
        validEnum(out["status"], statuses, "status"); validEnum(out["priority"], priorities, "priority"); validEnum(out["severity"], severities, "severity"); validEnum(out["channel_not"], channelWords, "channel_not")
        for (key in listOf("spam", "merged")) out[key]?.let { if (it !in listOf("true", "false", "any")) problem(422, "validation_failed", "$key must be true, false or any") }
        return out
    }

    /** `applyFilters` (list.go) for one ticket, over words [resolveFilters] has checked. A merged ticket is left out unless `merged=true`; the demo never shows a merged source in a list. */
    private fun matches(t: Ticket, f: Map<String, String>): Boolean {
        if ((f["merged"] == "true") != (t.id in merged)) return false
        when (f["spam"]) { "true" -> if (!t.spam) return false; "any" -> Unit; else -> if (t.spam) return false }
        f["status"]?.let { s -> if (statusWire(t.status) !in words(s)) return false }
        f["priority"]?.let { p -> if (t.priority.name.lowercase() !in words(p)) return false }
        f["severity"]?.let { sv -> val have = t.severity?.name?.lowercase() ?: "none"; if (have !in words(sv)) return false }
        f["assignee"]?.let { a -> when (a) { "none" -> if (t.assignee != null) return false; "me" -> if (t.assignee?.id != DemoSeed.USER_ID) return false; else -> if (t.assignee?.id != a) return false } }
        fun teamIn(raw: String): Boolean = words(raw).any { w -> when (w) { "none" -> t.teamId == null; "mine" -> t.teamId in myTeams; else -> t.teamId == w } }
        f["team_id"]?.let { if (!teamIn(it)) return false }
        f["team_not"]?.let { if (teamIn(it)) return false }
        f["mailbox_id"]?.let { if (t.mailboxId != it) return false }
        f["mailbox_not"]?.let { if (t.mailboxId != null && t.mailboxId in words(it)) return false }
        f["contact_id"]?.let { if (t.contact?.id != it) return false }
        f["contact_not"]?.let { if (t.contact?.id != null && t.contact?.id in words(it)) return false }
        f["company_not"]?.let { if (world.companyIdOf(t.contact?.email) in words(it)) return false }
        f["brand_id"]?.let { return false }  // the demo workspace has no brand or widget: a ticket is on neither
        f["widget_id"]?.let { return false }
        f["received_at"]?.let { addr -> if (t.mailboxId == null || !world.mailbox.email.equals(addr.trim(), true)) return false }
        f["tag"]?.let { names -> val w = words(names).map { it.lowercase() }; if (t.tags.none { it.name.lowercase() in w }) return false }
        f["tag_not"]?.let { names -> val w = words(names).map { it.lowercase() }; if (t.tags.any { it.name.lowercase() in w }) return false }
        if (f["untagged"] == "true" && t.tags.isNotEmpty()) return false
        f["channel"]?.let { if (t.channel.name.lowercase() != it) return false }
        f["channel_not"]?.let { if (t.channel.name.lowercase() in words(it)) return false }
        f["q"]?.takeIf { it.isNotBlank() }?.let { text -> if (!t.subject.contains(text, true) && !t.lastMessagePreview.contains(text, true) && t.contact?.name?.contains(text, true) != true) return false }
        return true
    }

    private fun statusWire(s: TicketStatus) = if (s == TicketStatus.OnHold) "on_hold" else s.name.lowercase()

    private fun counts(): TicketCounts {
        val live = tickets.filter { !it.spam && it.id !in merged }
        val waiting = live.filter { it.status in listOf(TicketStatus.Open, TicketStatus.Pending, TicketStatus.OnHold) }
        return TicketCounts(
            unassigned = waiting.count { it.assignee == null }, mine = waiting.count { it.assignee?.id == DemoSeed.USER_ID }, open = live.count { it.status == TicketStatus.Open },
            pending = live.count { it.status == TicketStatus.Pending || it.status == TicketStatus.OnHold }, onHold = live.count { it.status == TicketStatus.OnHold },
            solved = live.count { it.status == TicketStatus.Solved || it.status == TicketStatus.Closed }, spam = tickets.count { it.spam && it.id !in merged },
            views = world.views.associate { v -> val f = resolveFilters(mapOf("view_id" to v.id)); v.id to tickets.count { matches(it, f) } },
            teams = world.teams.associate { team -> team.id to TeamCount(open = waiting.count { it.teamId == team.id }, unassigned = waiting.count { it.teamId == team.id && it.assignee == null }) },
            myTeams = TeamCount(open = waiting.count { it.teamId == "team-support" }, unassigned = waiting.count { it.teamId == "team-support" && it.assignee == null }),
            mailboxes = mapOf(world.mailbox.id to MailboxCount(unassigned = waiting.count { it.assignee == null }, mine = waiting.count { it.assignee?.id == DemoSeed.USER_ID }, open = live.count { it.status == TicketStatus.Open }, pending = live.count { it.status == TicketStatus.Pending })),
        )
    }

    private fun touch(index: Int, change: (Ticket) -> Ticket): Ticket {
        val updated = change(tickets[index]).copy(updatedAt = world.nowIso())
        tickets[index] = updated
        return updated
    }

    private fun log(ticket: String, type: String, data: JsonObject = JsonObject(emptyMap())) {
        activities.getOrPut(ticket) { mutableListOf() } += Activity("act-${serial.incrementAndGet()}", ticket, ActivityActor("user", world.me), type, data, world.nowIso())
    }

    @Synchronized
    override fun handle(call: DemoBackend.Call): DemoBackend.Reply? {
        // Lookups the inbox and the ticket draw from.
        if (call.match("GET", "members") != null) return many(Member.serializer(), world.members)
        if (call.match("GET", "teams") != null) return many(Team.serializer(), world.teams)
        if (call.match("GET", "tags") != null) return many(Tag.serializer(), world.tags)
        if (call.match("GET", "views") != null) return many(SavedView.serializer(), world.views)
        if (call.match("GET", "saved-replies") != null) return many(SavedReply.serializer(), world.savedReplies)
        if (call.match("GET", "mailboxes") != null) return many(ReplyAddress.serializer(), listOf(world.mailbox))
        if (call.match("GET", "custom-fields") != null) return many(CustomFieldDef.serializer(), emptyList())
        if (call.match("GET", "ticket-panels") != null) return many(Team.serializer(), emptyList())

        // The list, its counts and its summary.
        if (call.match("GET", "tickets/counts") != null) return one(TicketCounts.serializer(), counts())
        if (call.match("GET", "tickets/summary") != null) {
            val filters = resolveFilters(call.query)
            val rows = tickets.filter { matches(it, filters) }
            return one(TicketListSummary.serializer(), TicketListSummary(complete = true, total = rows.size, awaiting = rows.count { it.status == TicketStatus.Open }, urgent = rows.count { it.priority == Priority.Urgent }))
        }
        if (call.match("GET", "tickets") != null) {
            val filters = resolveFilters(call.query)
            val rows = tickets.filter { matches(it, filters) }.sortedByDescending { it.lastMessageAt }
            val offset = call.query["cursor"]?.toIntOrNull() ?: 0
            val limit = (call.query["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 100)
            val slice = rows.drop(offset).take(limit)
            return many(Ticket.serializer(), slice, if (offset + slice.size < rows.size) (offset + slice.size).toString() else null)
        }
        if (call.match("GET", "search") != null) {
            val text = call.query["q"].orEmpty()
            val searchFilters = resolveFilters(mapOf("q" to text))
            val rows = tickets.filter { matches(it, searchFilters) }.take(20)
            val people = world.people.filter { text.isNotBlank() && (it.name.contains(text, true) || it.email.orEmpty().contains(text, true)) }.take(8).map { de.swovo.opendesk.core.model.ContactSummary(it.id, it.email, it.name) }
            return obj("tickets" to ApiJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(Ticket.serializer()), rows), "contacts" to ApiJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(de.swovo.opendesk.core.model.ContactSummary.serializer()), people))
        }
        if (call.match("POST", "tickets") != null) return create(call)
        if (call.match("POST", "tickets/bulk") != null) return bulk(call)

        // One ticket.
        call.match("GET", "tickets/*")?.let { return one(Ticket.serializer(), tickets[ticket(it[0])]) }
        call.match("DELETE", "tickets/*")?.let { id -> ticket(id[0]); deleteTicket(id[0]); return noContent }
        call.match("POST", "tickets/*/merge")?.let { id -> return mergeInto(id[0], call.fields) }
        call.match("PATCH", "tickets/*")?.let { return one(Ticket.serializer(), patch(ticket(it[0]), call.fields)) }
        call.match("GET", "tickets/*/messages")?.let { id -> ticket(id[0]); return many(Message.serializer(), messages[id[0]].orEmpty().sortedBy { it.createdAt }) }
        call.match("POST", "tickets/*/messages")?.let { return reply(ticket(it[0]), call.fields) }
        // Reply drafts (scheduled replies): a time more than a minute and at most a year ahead, the words kept until the time comes or the member cancels.
        call.match("GET", "tickets/*/reply-draft")?.let { id -> ticket(id[0]); return replyDraftBody(replyDrafts[id[0]]) }
        call.match("POST", "tickets/*/reply-draft/schedule")?.let { id -> return scheduleReply(ticket(id[0]), call.fields) }
        call.match("DELETE", "tickets/*/reply-draft/schedule")?.let { id ->
            ticket(id[0])
            val back = replyDrafts[id[0]]?.copy(schedule = null)
            if (back != null) replyDrafts[id[0]] = back
            return replyDraftBody(back)
        }
        call.match("POST", "tickets/*/reply-draft/send")?.let { id ->
            val index = ticket(id[0])
            val d = replyDrafts.remove(id[0]) ?: problem(404, "not_found", "There is no reply to send.")
            return reply(index, buildJsonObject { put("kind", "reply"); put("body_html", d.bodyHtml) })
        }
        // WhatsApp: the demo has no WhatsApp number, so these tickets are not WhatsApp tickets.
        call.match("GET", "tickets/*/whatsapp")?.let { id -> ticket(id[0]); problem(422, "not_whatsapp_ticket", "This ticket is not a WhatsApp ticket.") }
        call.match("POST", "tickets/*/whatsapp-template")?.let { id -> ticket(id[0]); problem(422, "not_whatsapp_ticket", "This ticket is not a WhatsApp ticket.") }
        if (call.match("GET", "whatsapp/templates") != null) return many(de.swovo.opendesk.core.model.WhatsAppTemplate.serializer(), emptyList())
        // `ticket-typing` (typing.go): the visitor of a chat is shown that an agent writes; other channels accept it and do nothing. The demo has no visitor.
        call.match("POST", "tickets/*/typing")?.let { id -> ticket(id[0]); return noContent }
        call.match("GET", "tickets/*/activities")?.let { id -> ticket(id[0]); return many(Activity.serializer(), activities[id[0]].orEmpty()) }
        call.match("GET", "tickets/*/threads")?.let { id -> ticket(id[0]); return many(SideThread.serializer(), threads[id[0]].orEmpty()) }
        call.match("POST", "tickets/*/threads")?.let { id -> return startThread(ticket(id[0]), call.fields) }
        call.match("POST", "tickets/*/threads/*/messages")?.let { id -> return threadMessage(ticket(id[0]), id[1], call.fields) }
        call.match("PATCH", "tickets/*/threads/*")?.let { id -> return patchThread(ticket(id[0]), id[1], call.fields) }
        call.match("PATCH", "tickets/*/messages/*")?.let { id -> return editNote(ticket(id[0]), id[1], call.fields) }
        call.match("DELETE", "tickets/*/messages/*")?.let { id -> deleteMessage(ticket(id[0]), id[1]); return noContent }
        call.match("POST", "tickets/*/messages/*/retract")?.let { id -> return retract(ticket(id[0]), id[1]) }
        call.match("GET", "messages/*/original")?.let { id ->
            val m = messages.values.flatten().firstOrNull { it.id == id[0] && it.deletedAt == null && tickets.any { t -> t.id == it.ticketId } } ?: problem(404, "not_found", "That message does not exist.")
            return obj("full_html" to JsonPrimitive(m.bodyHtml))
        }
        if (call.match("POST", "templates/preview") != null) {
            val f = call.fields
            f.text("ticket_id")?.let { ticket(it) }
            return one(de.swovo.opendesk.core.model.TemplatePreview.serializer(), de.swovo.opendesk.core.model.TemplatePreview("", f.text("body_html").orEmpty(), emptyList()))
        }
        call.match("GET", "tickets/*/variables")?.let { id -> ticket(id[0]); return obj("variables" to JsonObject(emptyMap())) }
        call.match("GET", "tickets/*/links")?.let { id -> ticket(id[0]); return many(Message.serializer(), emptyList()) }
        call.match("GET", "tickets/*/draft")?.let { id ->
            ticket(id[0])
            return obj("draft" to (drafts[id[0]]?.let { ApiJson.encodeToJsonElement(SharedDraft.serializer(), it) } ?: JsonNull))
        }
        call.match("PUT", "tickets/*/draft")?.let { id ->
            ticket(id[0])
            val html = call.fields.text("body_html").orEmpty()
            val text = html.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty() && !html.contains("<img")) problem(422, "validation_failed", "the draft is empty")
            val d = SharedDraft(id[0], html, text, SharedDraftBy("user", world.me.name, world.me), world.nowIso())
            drafts[id[0]] = d
            return one(SharedDraft.serializer(), d)
        }
        call.match("DELETE", "tickets/*/draft")?.let { id -> ticket(id[0]); drafts.remove(id[0]); return noContent }
        if (call.match("POST", "attachments") != null) return one(Attachment.serializer(), Attachment("att-${serial.incrementAndGet()}", "file.txt", "text/plain", 0, false, ""), 201)

        // Notifications.
        if (call.match("GET", "notifications") != null) {
            val unread = call.query["unread"] == "true"
            val rows = notifications.filter { !unread || it.isUnread }.sortedByDescending { it.createdAt }
            return many(AppNotification.serializer(), rows)
        }
        if (call.match("POST", "notifications/read") != null) {
            val ids = call.fields.texts("ids")
            for (i in notifications.indices) if ((ids == null || notifications[i].id in ids) && notifications[i].isUnread) notifications[i] = notifications[i].copy(readAt = world.nowIso())
            return noContent
        }
        return null
    }

    private fun statusOf(wire: String): TicketStatus? = when (wire) { "open" -> TicketStatus.Open; "pending" -> TicketStatus.Pending; "on_hold" -> TicketStatus.OnHold; "solved" -> TicketStatus.Solved; "closed" -> TicketStatus.Closed; else -> null }
    private fun priorityOf(wire: String): Priority? = when (wire) { "low" -> Priority.Low; "normal" -> Priority.Normal; "high" -> Priority.High; "urgent" -> Priority.Urgent; else -> null }
    private val email = Regex("^[^\\s@,;<>]+@[^\\s@,;<>]+\\.[^\\s@,;<>]+$")
    private fun emails(list: List<String>?, what: String): List<String> = list.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.onEach { if (!email.matches(it)) problem(422, "validation_failed", "$what is not an email address: $it") }.distinct()
    private fun plainOf(html: String) = html.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()

    /** `createTicket` (internal/helpdesk/tickets/tickets.go): what is checked, in its order, and what an omitted key becomes. */
    private fun create(call: DemoBackend.Call): DemoBackend.Reply {
        val f = call.fields
        val subject = f.text("subject")?.trim().orEmpty()
        if (subject.length > 500) problem(422, "validation_failed", "subject must be at most 500 characters")
        val priority = f.text("priority")?.let { priorityOf(it) ?: problem(422, "validation_failed", "priority must be one of low, normal, high, urgent") } ?: Priority.Normal
        val status = f.text("status")?.let { statusOf(it) ?: problem(422, "validation_failed", "status must be one of open, pending, on_hold, solved, closed") } ?: TicketStatus.Open
        val channelWire = f.text("channel")
        if (channelWire != null && channelWire !in listOf("email", "api", "chat")) problem(422, "validation_failed", "channel must be one of email, api, chat")
        if (subject.isEmpty() && channelWire != "chat") problem(422, "validation_failed", "subject is required")
        val typed = f["contact"] as? JsonObject
        val contact = f.text("contact_id")?.let { id -> world.people.firstOrNull { it.id == id } ?: problem(422, "validation_failed", "contact not found in this workspace") }
            ?: typed?.text("email")?.let { e -> if (!email.matches(e.trim())) problem(422, "validation_failed", "Email is not valid."); world.people.firstOrNull { it.email.equals(e.trim(), true) } ?: ContactRef("con-new-${serial.incrementAndGet()}", e.trim(), typed.text("name").orEmpty()) }
        val mailbox = f.text("mailbox_id")?.also { if (it != world.mailbox.id) problem(422, "validation_failed", "mailbox not found in this workspace") }
        val channel = when (channelWire) { "email" -> Channel.Email; "chat" -> Channel.Chat; "api" -> Channel.Api; else -> if (mailbox != null) Channel.Email else Channel.Api }
        val kind = f.text("kind") ?: "reply"
        val inbound = f.text("direction") == "inbound"
        if (inbound) when {
            kind != "reply" -> problem(422, "validation_failed", "an inbound message is a reply, not a note")
            contact == null -> problem(422, "validation_failed", "an inbound message needs a contact to speak for")
            (f.texts("cc").orEmpty().size + f.texts("bcc").orEmpty().size) > 0 -> problem(422, "validation_failed", "cc and bcc are for messages sent")
            channel == Channel.Chat -> problem(422, "validation_failed", "a chat's visitor writes their own messages in the widget")
        }
        if (channel == Channel.Chat) problem(422, "validation_failed", "A chat opens in a widget, and the demo has none.")
        if (channel == Channel.Email) {
            if (mailbox == null) problem(422, "validation_failed", "an email ticket needs mailbox_id")
            if (kind == "reply" && !inbound && contact?.email.isNullOrEmpty()) problem(422, "validation_failed", "an email reply needs a contact with an email address")
        }
        val assignee = f.text("assignee_id")?.let { id -> userById(id) ?: problem(422, "validation_failed", "assignee_id is not a member of this workspace") }
        val id = "tkt-${serial.incrementAndGet()}"
        nextNumber = tickets.maxOf { it.number } + 1
        val body = f.text("body_html").orEmpty()
        val plain = plainOf(body)
        val now = world.nowIso()
        val message = if (plain.isEmpty() && !body.contains("<img")) null else Message(
            id = "msg-$id-1", ticketId = id, kind = if (kind == "note") MessageKind.Note else MessageKind.Reply, direction = if (inbound) "inbound" else "outbound",
            author = if (inbound) MessageAuthor("contact", contact = contact) else MessageAuthor("user", user = world.me), bodyHtml = body, bodyText = plain, subject = subject,
            fromEmail = if (inbound) contact?.email.orEmpty() else "help@cedar.example", fromName = if (inbound) contact?.name.orEmpty() else world.me.name,
            to = if (inbound) listOf("help@cedar.example") else listOfNotNull(contact?.email), deliveryStatus = if (inbound || kind == "note") "" else "sent", createdAt = now,
        )
        val ticket = Ticket(
            id = id, number = nextNumber, subject = subject, status = status, priority = priority, channel = channel, mailboxId = mailbox, contact = contact,
            assignee = assignee, teamId = f.text("team_id"), tags = f.texts("tags").orEmpty().mapNotNull { tagNamed(it) }.distinctBy { it.id },
            lastMessageAt = if (message != null && message.kind == MessageKind.Reply) now else null, lastMessagePreview = if (message != null && message.kind == MessageKind.Reply) plain.take(140) else "",
            messageCount = if (message != null && message.kind == MessageKind.Reply) 1 else 0, createdAt = now, updatedAt = now,
        )
        tickets += ticket
        messages[id] = listOfNotNull(message).toMutableList()
        activities[id] = mutableListOf(Activity("act-${serial.incrementAndGet()}", id, ActivityActor("user", world.me), "created", JsonNull, now))
        announce("ticket.created", ticket)
        return one(Ticket.serializer(), ticket, 201)
    }

    private fun deleteTicket(id: String) {
        val i = ticket(id)
        val t = tickets.removeAt(i)
        messages.remove(id); activities.remove(id); threads.remove(id); drafts.remove(id)
        notifications.removeAll { it.ticket?.id == id }
        backend.publish("ticket.deleted", buildJsonObject { put("ticket_id", t.id) })
    }

    /** `POST /v1/tickets/{id}/merge` (tickets.go merge, liveMergeTarget): the messages and labels move, the source closes and leaves the lists. */
    private fun mergeInto(srcId: String, f: JsonObject): DemoBackend.Reply {
        val si = ticket(srcId)
        var dst = f.text("into_id")?.let { id -> tickets.firstOrNull { it.id == id } } ?: problem(422, "validation_failed", "into_id is not a ticket in this workspace")
        for (round in 0 until 10) {
            val next = merged[dst.id] ?: break
            if (next == srcId) problem(409, "conflict", "the target ticket was merged into this one")
            dst = tickets.firstOrNull { it.id == next } ?: problem(422, "validation_failed", "the target ticket was merged into a ticket you cannot see")
        }
        val src = tickets[si]
        if (src.id == dst.id) problem(422, "validation_failed", "a ticket cannot be merged into itself")
        if (src.id in merged) problem(409, "conflict", "this ticket was already merged")
        if (dst.id in merged) problem(422, "validation_failed", "the target ticket was itself merged; merge into the ticket it was merged into")
        val moved = messages[src.id].orEmpty().map { it.copy(ticketId = dst.id) }
        messages.getOrPut(dst.id) { mutableListOf() }.addAll(moved)
        messages[src.id] = mutableListOf()
        threads[src.id].orEmpty().forEach { th -> threads.getOrPut(dst.id) { mutableListOf() } += th.copy(ticketId = dst.id) }
        threads.remove(src.id)
        val all = messages[dst.id].orEmpty().filter { it.kind == MessageKind.Reply && it.deletedAt == null }.sortedBy { it.createdAt }
        val di = ticket(dst.id)
        val reopen = src.status !in listOf(TicketStatus.Solved, TicketStatus.Closed) && dst.status in listOf(TicketStatus.Solved, TicketStatus.Closed)
        touch(di) { t ->
            t.copy(
                tags = (t.tags + src.tags).distinctBy { it.id }, messageCount = all.size, lastMessageAt = all.lastOrNull()?.createdAt ?: t.lastMessageAt,
                lastMessagePreview = all.lastOrNull()?.bodyText?.take(140) ?: t.lastMessagePreview, lastCustomerMessageAt = all.lastOrNull { it.isInbound }?.createdAt,
                status = if (reopen) TicketStatus.Open else t.status,
            )
        }
        touch(si) { it.copy(status = TicketStatus.Closed, messageCount = 0, snoozedUntil = null) }
        merged[src.id] = dst.id
        log(src.id, "merged", buildJsonObject { put("into", dst.id); put("into_number", dst.number) })
        log(dst.id, "merged", buildJsonObject { put("from", src.id); put("from_number", src.number) })
        announce("ticket.updated", tickets[si]); announce("ticket.updated", tickets[di])
        return one(Ticket.serializer(), tickets[di])
    }

    private fun message(ticketId: String, id: String): Int = messages[ticketId].orEmpty().indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "That message does not exist.") }

    /** `EditNote` (message_mutations.go): an internal note of the caller's own, with text. */
    private fun editNote(ti: Int, id: String, f: JsonObject): DemoBackend.Reply {
        val t = tickets[ti]; val mi = message(t.id, id); val m = messages[t.id]!![mi]
        if (m.deletedAt != null) problem(404, "not_found", "That message does not exist.")
        if (m.kind != MessageKind.Note || m.threadId != null) problem(422, "validation_failed", "only internal notes can be edited")
        if (m.author.user?.id != DemoSeed.USER_ID) problem(403, "forbidden", "You can't change this.")
        val html = f.text("body_html").orEmpty()
        if (plainOf(html).isEmpty() && !html.contains("<img")) problem(422, "validation_failed", "a note needs text or an attachment")
        val edited = m.copy(bodyHtml = html, bodyText = plainOf(html), editedAt = world.nowIso())
        messages[t.id]!![mi] = edited
        log(t.id, "note_edited", buildJsonObject { put("message_id", id) })
        backend.publish("message.updated", buildJsonObject { put("ticket_id", t.id); put("message", ApiJson.encodeToJsonElement(Message.serializer(), edited)) })
        return one(Message.serializer(), edited)
    }

    /** `DeleteMessage`: an agent (rule "own") deletes only their own notes; what is left is a marker without the words. */
    private fun deleteMessage(ti: Int, id: String) {
        val t = tickets[ti]; val mi = message(t.id, id); val m = messages[t.id]!![mi]
        if (m.deletedAt != null) return
        if (m.threadId != null) problem(422, "validation_failed", "a side conversation's messages can't be deleted")
        if (!(m.kind == MessageKind.Note && m.author.user?.id == DemoSeed.USER_ID)) problem(403, "forbidden", "You can't delete this.")
        val gone = m.copy(deletedAt = world.nowIso(), bodyHtml = "", bodyText = "")
        messages[t.id]!![mi] = gone
        log(t.id, "note_deleted", buildJsonObject { put("message_id", id) })
        backend.publish("message.updated", buildJsonObject { put("ticket_id", t.id); put("message", ApiJson.encodeToJsonElement(Message.serializer(), gone)) })
    }

    /** `retract-ticket-reply`: a chat reply of an agent that no email followed becomes an internal note. */
    private fun retract(ti: Int, id: String): DemoBackend.Reply {
        val t = tickets[ti]; val mi = message(t.id, id); val m = messages[t.id]!![mi]
        if (m.deletedAt != null) problem(404, "not_found", "That message does not exist.")
        if (m.kind != MessageKind.Reply || m.direction != "outbound" || m.author.type != "user") problem(422, "validation_failed", "only an agent's reply can be taken back")
        if (t.channel != Channel.Chat) problem(422, "validation_failed", "only a chat reply can be taken back; email is delivered when it is sent")
        if (m.deliveryStatus != "none") problem(422, "validation_failed", "this reply was also sent by email; it can't be taken back")
        if (m.author.user?.id != DemoSeed.USER_ID) problem(403, "forbidden", "You can't change this.")
        val note = m.copy(kind = MessageKind.Note)
        messages[t.id]!![mi] = note
        val replies = messages[t.id].orEmpty().filter { it.kind == MessageKind.Reply && it.deletedAt == null }.sortedBy { it.createdAt }
        touch(ti) { it.copy(messageCount = replies.size, lastMessagePreview = replies.lastOrNull()?.bodyText?.take(140).orEmpty(), lastMessageAt = replies.lastOrNull()?.createdAt) }
        log(t.id, "reply_retracted", buildJsonObject { put("message_id", id) })
        backend.publish("message.updated", buildJsonObject { put("ticket_id", t.id); put("message", ApiJson.encodeToJsonElement(Message.serializer(), note)) })
        announce("ticket.updated", tickets[ti])
        return one(Message.serializer(), note)
    }

    /** `startThread` (threads.go): the first message is an internal note; nothing is sent by the demo. */
    private fun startThread(ti: Int, f: JsonObject): DemoBackend.Reply {
        val t = tickets[ti]
        val subject = (f.text("subject") ?: "").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (subject.isEmpty()) problem(422, "validation_failed", "a thread needs a subject")
        if (subject.length > 500) problem(422, "validation_failed", "subject must be at most 500 characters")
        val to = emails(f.texts("to"), "To")
        if (to.isEmpty()) problem(422, "validation_failed", "a thread needs at least one recipient")
        val cc = emails(f.texts("cc"), "Cc")
        if (to.size > 20 || cc.size > 20) problem(422, "validation_failed", "at most 20 recipients")
        val html = f.text("body_html").orEmpty()
        if (plainOf(html).isEmpty() && !html.contains("<img")) problem(422, "validation_failed", "a message needs some text")
        val now = world.nowIso()
        val th = SideThread("thr-${serial.incrementAndGet()}", t.id, subject, to, cc, t.mailboxId, ThreadStatus.Open, f.flag("include_history") == true, world.me, 0, now, now, now)
        threads.getOrPut(t.id) { mutableListOf() } += th
        log(t.id, "thread_started", buildJsonObject { put("thread_id", th.id); put("subject", subject) })
        val first = addThreadMessage(ti, th.id, html)
        backend.publish("thread.created", buildJsonObject { put("ticket_id", t.id); put("thread", ApiJson.encodeToJsonElement(SideThread.serializer(), threads[t.id]!!.last())) })
        return one(SideThreadCreated.serializer(), SideThreadCreated(threads[t.id]!!.last(), first), 201)
    }

    private fun threadIndex(ticketId: String, id: String) = threads[ticketId].orEmpty().indexOfFirst { it.id == id }.also { if (it < 0) problem(404, "not_found", "No such thread.") }

    private fun addThreadMessage(ti: Int, threadId: String, html: String): Message {
        val t = tickets[ti]; val now = world.nowIso()
        val m = Message(
            id = "msg-${serial.incrementAndGet()}", ticketId = t.id, kind = MessageKind.Note, direction = "outbound", author = MessageAuthor("user", user = world.me), bodyHtml = html, bodyText = plainOf(html),
            subject = t.subject, fromEmail = "help@cedar.example", fromName = world.me.name, deliveryStatus = "sent", threadId = threadId, createdAt = now,
        )
        messages.getOrPut(t.id) { mutableListOf() } += m
        val k = threadIndex(t.id, threadId)
        threads[t.id]!![k] = threads[t.id]!![k].copy(messageCount = threads[t.id]!![k].messageCount + 1, lastMessageAt = now, updatedAt = now, status = ThreadStatus.Open)
        announce("message.created", t, m)
        return m
    }

    private fun threadMessage(ti: Int, threadId: String, f: JsonObject): DemoBackend.Reply {
        threadIndex(tickets[ti].id, threadId)
        val html = f.text("body_html").orEmpty()
        if (plainOf(html).isEmpty() && !html.contains("<img")) problem(422, "validation_failed", "a message needs some text")
        val m = addThreadMessage(ti, threadId, html)
        backend.publish("thread.updated", buildJsonObject { put("ticket_id", tickets[ti].id); put("thread", ApiJson.encodeToJsonElement(SideThread.serializer(), threads[tickets[ti].id]!![threadIndex(tickets[ti].id, threadId)])) })
        return one(Message.serializer(), m, 201)
    }

    private fun patchThread(ti: Int, threadId: String, f: JsonObject): DemoBackend.Reply {
        val t = tickets[ti]; val k = threadIndex(t.id, threadId)
        val status = when (f.text("status")) { "open" -> ThreadStatus.Open; "closed" -> ThreadStatus.Closed; else -> problem(422, "validation_failed", "status must be one of open, closed") }
        if (threads[t.id]!![k].status != status) {
            threads[t.id]!![k] = threads[t.id]!![k].copy(status = status, updatedAt = world.nowIso())
            log(t.id, if (status == ThreadStatus.Open) "thread_reopened" else "thread_closed", buildJsonObject { put("thread_id", threadId) })
            backend.publish("thread.updated", buildJsonObject { put("ticket_id", t.id); put("thread", ApiJson.encodeToJsonElement(SideThread.serializer(), threads[t.id]!![k])) })
        }
        return one(SideThread.serializer(), threads[t.id]!![k])
    }

    private val madeTags = HashMap<String, TagRef>()
    private fun tagNamed(raw: String): TagRef? {
        val name = raw.trim().takeIf { it.isNotEmpty() } ?: return null
        world.tags.firstOrNull { it.name.equals(name, true) }?.let { return it.ref }
        return madeTags.getOrPut(name.lowercase()) { TagRef("tag-new-${serial.incrementAndGet()}", name) }
    }

    /** The words a patch may carry, checked as `ticketPatchBody` does (an enum the server does not know is a 422) before anything is written. */
    private fun checkPatch(f: JsonObject) {
        f.text("status")?.let { if (statusOf(it) == null) problem(422, "validation_failed", "status must be one of ${statuses.joinToString(", ")}") }
        f.text("priority")?.let { if (priorityOf(it) == null) problem(422, "validation_failed", "priority must be one of ${priorities.joinToString(", ")}") }
    }

    private fun patch(index: Int, f: JsonObject): Ticket {
        checkPatch(f)
        var t = tickets[index]
        f.text("status")?.let { s -> statusOf(s)?.let { st -> if (st != t.status) log(t.id, "status_changed", buildJsonObject { put("to", s) }); t = t.copy(status = st) } }
        f.text("priority")?.let { p -> priorityOf(p)?.let { t = t.copy(priority = it) } }
        if ("assignee_id" in f) { t = t.copy(assignee = userById(f.text("assignee_id"))); log(t.id, "assigned") }
        if ("team_id" in f) t = t.copy(teamId = f.text("team_id"))
        // Labels are named, never identified (`ticketPatchBody` in tickets.go): tags replaces, then add_tags, then remove_tags; a missing label is created.
        f.texts("tags")?.let { names -> t = t.copy(tags = names.mapNotNull { tagNamed(it) }.distinctBy { it.id }) }
        f.texts("add_tags")?.let { names -> t = t.copy(tags = (t.tags + names.mapNotNull { tagNamed(it) }).distinctBy { it.id }) }
        f.texts("remove_tags")?.let { names -> val gone = names.map { it.trim().lowercase() }.toSet(); t = t.copy(tags = t.tags.filter { it.name.lowercase() !in gone }) }
        if ("snoozed_until" in f) t = t.copy(snoozedUntil = f.text("snoozed_until"))
        f.flag("spam")?.let { t = t.copy(spam = it) }
        f.text("subject")?.takeIf { it.isNotBlank() }?.let { t = t.copy(subject = it.trim()) }
        return touch(index) { t }.also { announce("ticket.updated", it) }
    }

    /** `bulk-tickets` (tickets.go ticketBulkBody{ids, query, patch, delete}): exactly one of patch or delete, exactly one of ids or query; all or nothing. */
    private fun bulk(call: DemoBackend.Call): DemoBackend.Reply {
        val f = call.fields
        val patchBody = f["patch"] as? JsonObject
        val delete = f.flag("delete") == true
        if ((patchBody == null) == !delete) problem(422, "validation_failed", "send either patch or delete: true")
        val ids = f.texts("ids").orEmpty()
        val query = f["query"] as? JsonObject
        if (ids.isEmpty() == (query == null)) problem(422, "validation_failed", "send either ids or query")
        if (ids.size > 100) problem(422, "validation_failed", "ids must have at most 100 items")
        patchBody?.let { checkPatch(it) }
        if (patchBody != null && "contact_id" in patchBody) problem(422, "validation_failed", "contact_id can only be changed on one ticket at a time")
        val chosen = if (query != null) {
            // `ticketBulkQuery` is a closed object: a key it does not have is a 422, and a list or a flag reads as the query's own words.
            val unknown = query.keys.filter { it !in filterKeys && it != "fields" }
            if (unknown.isNotEmpty()) problem(422, "validation_failed", "unexpected property: ${unknown.first()}")
            val words = query.filterKeys { it != "fields" }.mapValues { (_, v) -> (v as? kotlinx.serialization.json.JsonArray)?.joinToString(",") { (it as? JsonPrimitive)?.content.orEmpty() } ?: (v as? JsonPrimitive)?.content.orEmpty() }
            val filters = resolveFilters(words)
            tickets.filter { matches(it, filters) }.map { it.id }
        } else ids.distinct()
        chosen.forEach { ticket(it) }
        var deleted = 0; var updated = 0
        val data = mutableListOf<Ticket>()
        for (id in chosen) {
            if (delete) { deleteTicket(id); deleted++; continue }
            val i = ticket(id); val before = tickets[i]
            val after = patch(i, patchBody!!)
            if (after.copy(updatedAt = before.updatedAt) != before) updated++
            if (query == null) data += tickets[ticket(id)]
        }
        return obj("data" to ApiJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(Ticket.serializer()), data), "updated" to JsonPrimitive(updated), "deleted" to JsonPrimitive(deleted))
    }

    private fun replyDraftBody(d: de.swovo.opendesk.core.model.ReplyDraft?) = one(de.swovo.opendesk.core.model.ReplyDraftEnvelope.serializer(), de.swovo.opendesk.core.model.ReplyDraftEnvelope(d))

    private fun scheduleReply(index: Int, f: JsonObject): DemoBackend.Reply {
        val t = tickets[index]
        val at = runCatching { java.time.Instant.parse(f.text("send_at").orEmpty()) }.getOrNull() ?: problem(422, "validation_failed", "send_at must be a time like 2026-12-24T09:30:00Z")
        val now = java.time.Instant.now()
        if (!at.isAfter(now.plusSeconds(60)) || at.isAfter(now.plus(java.time.Duration.ofDays(365)))) problem(422, "validation_failed", "send_at must be more than a minute and at most a year ahead")
        val body = f["reply"] as? JsonObject
        val before = replyDrafts[t.id]
        val html = body?.text("body_html") ?: before?.bodyHtml ?: problem(422, "validation_failed", "A scheduled reply needs some text.")
        if (html.isBlank()) problem(422, "validation_failed", "A scheduled reply needs some text.")
        val d = (before ?: de.swovo.opendesk.core.model.ReplyDraft(ticketId = t.id)).copy(bodyHtml = html, updatedAt = world.nowIso(), schedule = de.swovo.opendesk.core.model.ReplySchedule(sendAt = at.toString()), sendError = "")
        replyDrafts[t.id] = d
        return replyDraftBody(d)
    }

    private fun reply(index: Int, f: JsonObject): DemoBackend.Reply {
        val t = tickets[index]
        val html = f.text("body_html").orEmpty()
        if (html.isBlank()) problem(422, "validation_failed", "A message needs some text.")
        val kind = if (f.text("kind") == "note") MessageKind.Note else MessageKind.Reply
        val plain = html.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
        val now = world.nowIso()
        val att = f.texts("attachment_ids").orEmpty().map { Attachment(it, "file.txt", "text/plain", 0, false, "") }
        val message = Message(
            id = "msg-${serial.incrementAndGet()}", ticketId = t.id, kind = kind, direction = "outbound", author = MessageAuthor("user", user = world.me), bodyHtml = html, bodyText = plain,
            subject = t.subject, fromEmail = "help@cedar.example", fromName = world.me.name, to = listOfNotNull(t.contact?.email), attachments = att, deliveryStatus = if (kind != MessageKind.Reply) "" else if (t.channel == Channel.Chat) "none" else "sent", createdAt = now,
        )
        if (kind == MessageKind.Reply) drafts.remove(t.id)
        messages.getOrPut(t.id) { mutableListOf() } += message
        touch(index) { it.copy(lastMessageAt = now, lastMessagePreview = if (kind == MessageKind.Reply) plain.take(140) else it.lastMessagePreview, messageCount = it.messageCount + 1, firstRespondedAt = it.firstRespondedAt ?: now) }
        log(t.id, if (kind == MessageKind.Note) "note_added" else "replied")
        announce("message.created", tickets[index], message)
        f.text("status")?.let { patch(index, buildJsonObject { put("status", it) }) }
        announce("ticket.updated", tickets[index])
        return one(Message.serializer(), message, 201)
    }
}
