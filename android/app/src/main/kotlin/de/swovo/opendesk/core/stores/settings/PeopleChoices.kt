package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Member
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.Role
import de.swovo.opendesk.core.model.TeamFull
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.core.stores.Bound
import de.swovo.opendesk.core.support.Ids
import kotlinx.coroutines.CancellationException

data class PersonChoice(val id: String, val name: String, val email: String, val role: Role)
data class TeamChoice(val id: String, val name: String, val private: Boolean)

/**
 * The people and teams a picker offers, read by the page's own store (`GET /v1/members`, `GET /v1/teams`, both open to every member). Each list has its own error: a list that could not be read
 * offers nothing and says so, it is never "no people". Names are cleaned and bounded; ids are filtered.
 */
data class PeopleChoices(
    val loaded: Boolean = false, val people: List<PersonChoice> = emptyList(), val peopleError: String? = null, val teams: List<TeamChoice> = emptyList(), val teamsError: String? = null,
) {
    companion object {
        /** Reads both lists (at most 50 pages of 100 each). Null when the account or workspace changed meanwhile: nothing of the old one is returned. */
        suspend fun read(api: ApiClient, bound: Bound): PeopleChoices? {
            var people = emptyList<PersonChoice>(); var peopleError: String? = null
            var teams = emptyList<TeamChoice>(); var teamsError: String? = null
            try {
                val all = mutableListOf<PersonChoice>(); var cursor: String? = null; var pages = 0
                do {
                    val page: Page<Member> = api.get("v1/members", buildMap { put("limit", "100"); cursor?.let { put("cursor", it) } }, bound.scope)
                    page.data.filter { Ids.ok(it.user.id) }.mapTo(all) { PersonChoice(it.user.id, PlainText.clean(it.user.name, 80), PlainText.clean(it.user.email.orEmpty(), 120), it.role) }
                    cursor = page.nextCursor
                } while (cursor != null && ++pages < 50)
                people = all.sortedBy { it.name.lowercase().ifEmpty { it.email.lowercase() } }
            } catch (cancelled: CancellationException) { throw cancelled } catch (error: Throwable) { peopleError = error.userMessage }
            try {
                val all = mutableListOf<TeamChoice>(); var cursor: String? = null; var pages = 0
                do {
                    val page: Page<TeamFull> = api.get("v1/teams", buildMap { put("limit", "100"); cursor?.let { put("cursor", it) } }, bound.scope)
                    page.data.filter { Ids.ok(it.id) }.mapTo(all) { TeamChoice(it.id, PlainText.clean(it.name, 80), it.private) }
                    cursor = page.nextCursor
                } while (cursor != null && ++pages < 50)
                teams = all.sortedBy { it.name.lowercase() }
            } catch (cancelled: CancellationException) { throw cancelled } catch (error: Throwable) { teamsError = error.userMessage }
            return if (bound.live()) PeopleChoices(true, people, peopleError, teams, teamsError) else null
        }
    }
}
