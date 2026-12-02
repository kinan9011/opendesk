package de.swovo.opendesk.demo

import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.model.ContactRef
import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.MemberUser
import de.swovo.opendesk.core.model.ReplyAddress
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.SavedReply
import de.swovo.opendesk.core.model.SavedView
import de.swovo.opendesk.core.model.Tag
import de.swovo.opendesk.core.model.Team
import de.swovo.opendesk.core.model.TicketFilters
import de.swovo.opendesk.core.model.UserRef
import de.swovo.opendesk.core.support.Clock
import de.swovo.opendesk.core.support.SystemClock
import java.time.Instant

/**
 * The people, labels and clock of the demo workspace, shared by every area. Invented names; every address is on a reserved
 * example domain. Times are relative to [clock] (the moment the demo was entered), so "an hour ago" is always an hour ago.
 */
class DemoWorld(val clock: Clock = SystemClock) {
    private val started = clock.nowMs()
    fun iso(hoursAgo: Double): String = Instant.ofEpochMilli(started - (hoursAgo * 3_600_000).toLong()).toString()
    fun nowIso(): String = Instant.ofEpochMilli(clock.nowMs()).toString()

    val me = UserRef(DemoSeed.USER_ID, DemoSeed.user.name, DemoSeed.user.email)
    val priya = UserRef("usr-demo-2", "Priya Nair", "priya@cedar.example")
    val leo = UserRef("usr-demo-3", "Leo Park", "leo@cedar.example")
    val mia = UserRef("usr-demo-4", "Mia Costa", "mia@cedar.example")
    val omar = UserRef("usr-demo-5", "Omar Haddad", "omar@cedar.example")
    val agents = listOf(me, priya, leo, mia, omar)

    val members = mutableListOf(
        member(omar, Role.Owner, Availability.Online, 0), member(priya, Role.Admin, Availability.Online, 3), member(me, Role.Agent, Availability.Online, 5),
        member(leo, Role.Agent, Availability.Away, 2), member(mia, Role.Agent, Availability.Online, 4),
    )
    private fun member(u: UserRef, role: Role, a: Availability, open: Int) = Member(MemberUser(u.id, u.name, u.email), role, a, a, open)

    val teams = listOf(
        Team("team-support", "Support", listOf(me.id, priya.id, leo.id)),
        Team("team-billing", "Billing", listOf(mia.id, omar.id)),
    )
    val mailbox = ReplyAddress(id = "mbx-help", name = "Help", email = "help@cedar.example", displayName = "Cedar Works Help", sending = "smtp", teamId = "team-support")

    val tags = listOf(
        Tag("tag-billing", "Billing", "#2563eb", appliesTo = listOf("tickets")), Tag("tag-bug", "Bug", "#dc2626", appliesTo = listOf("tickets")),
        Tag("tag-idea", "Feature request", "#7048e8", appliesTo = listOf("tickets")), Tag("tag-setup", "Onboarding", "#16a34a", appliesTo = listOf("tickets")),
    )

    val views = mutableListOf(
        SavedView("view-waiting", "Waiting on us", shared = true, filters = TicketFilters(status = listOf("open"), assignee = "me"), position = 0),
        SavedView("view-urgent", "Urgent", shared = true, filters = TicketFilters(priority = listOf("urgent", "high")), position = 1),
    )

    val savedReplies = mutableListOf(
        SavedReply("sr-thanks", "Thanks for waiting", "thanks", "<p>Thanks for your patience, I have the answer below.</p>"),
        SavedReply("sr-details", "Ask for details", "details", "<p>Could you tell me a little more about what you see on your side?</p>"),
        SavedReply("sr-closing", "Closing", "done", "<p>I'm marking this as solved. Reply here if you need anything else.</p>"),
    )

    /** The customers of the demo (contacts and the people on tickets). Plain names, nobody real. */
    val people = listOf(
        ContactRef("con-1", "ana.ferreira@orchard.example", "Ana Ferreira"), ContactRef("con-2", "tom.beck@lanternworks.example", "Tom Beck"),
        ContactRef("con-3", "ines.moreno@quayside.example", "Ines Moreno"), ContactRef("con-4", "kai.sorensen@birchlane.example", "Kai Sorensen"),
        ContactRef("con-5", "noor.malik@tidepool.example", "Noor Malik"), ContactRef("con-6", "jonas.weber@orchard.example", "Jonas Weber"),
        ContactRef("con-7", "lucia.rossi@quayside.example", "Lucia Rossi"), ContactRef("con-8", "ben.okafor@lanternworks.example", "Ben Okafor"),
        ContactRef("con-9", "sara.lindqvist@birchlane.example", "Sara Lindqvist"), ContactRef("con-10", "dev.patel@tidepool.example", "Dev Patel"),
        ContactRef("con-11", "emma.clarke@harborview.example", "Emma Clarke"), ContactRef("con-12", "marco.silva@harborview.example", "Marco Silva"),
    )
    fun person(id: String): ContactRef = people.first { it.id == id }

    /** The company a contact belongs to: the one whose domain is the address's (`DemoDirectoryArea` builds the companies from the same rule). */
    val companyByDomain = mapOf("orchard.example" to "co-1", "lanternworks.example" to "co-2", "quayside.example" to "co-3", "birchlane.example" to "co-4", "tidepool.example" to "co-5", "harborview.example" to "co-6")
    fun companyIdOf(email: String?): String? = email?.substringAfter('@', "")?.lowercase()?.let { companyByDomain[it] }
}
