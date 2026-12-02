package de.swovo.opendesk.core.stores.settings

import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.model.EmptyBody
import de.swovo.opendesk.core.model.MemberProfile
import de.swovo.opendesk.core.model.Page
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.model.jsonBody
import de.swovo.opendesk.core.net.ApiClient
import de.swovo.opendesk.core.net.ApiJson
import de.swovo.opendesk.core.net.WorkspaceScope
import de.swovo.opendesk.core.net.userMessage
import de.swovo.opendesk.core.settings.SettingsStore
import de.swovo.opendesk.core.stores.Bound
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class ProfileState(
    val profile: MemberProfile? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val photoBusy: Boolean = false,
)

/**
 * The person's own profile: name, photo and email confirmation (the account's, no workspace in the request), and the profile customers see in the
 * open workspace (title, phone, pronouns). The signature is rich text and stays on the web. A save sends only what changed.
 */
class ProfileStore(private val api: ApiClient, private val bound: Bound, private val meId: () -> String?, private val refreshMe: suspend () -> Unit) : SettingsStore {
    private val mutable = MutableStateFlow(ProfileState())
    val state: StateFlow<ProfileState> = mutable.asStateFlow()
    private val account = Sender(bound, workspaceLevel = false)
    private val workspace = Sender(bound)
    @Volatile private var generation = 0

    /** The workspace profile is on the member list, not on `/v1/me`: every page, since the person may sit past the first hundred. */
    suspend fun load() {
        val gen = ++generation
        val me = meId() ?: return
        mutable.value = mutable.value.copy(loading = true)
        try {
            var cursor: String? = null
            var found: MemberProfile? = null
            var pages = 0
            do {
                val query = buildMap { put("limit", "100"); cursor?.let { put("cursor", it) } }
                val page: Page<JsonObject> = api.get("v1/members", query, bound.scope)
                found = page.data.firstOrNull { row -> row["user"]?.jsonObject?.get("id")?.jsonPrimitive?.content == me }?.let { row ->
                    row["profile"]?.let { runCatching { ApiJson.decodeFromJsonElement(MemberProfile.serializer(), it) }.getOrNull() } ?: MemberProfile()
                }
                cursor = page.nextCursor
            } while (found == null && cursor != null && ++pages < 50)
            if (gen == generation && bound.live()) mutable.value = ProfileState(found ?: MemberProfile())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (gen == generation) mutable.value = mutable.value.copy(loading = false, error = error.userMessage)
        }
    }

    /** `PATCH /v1/me {name}`: only when it changed. */
    suspend fun saveName(current: String, next: String): String? = account.act {
        val name = next.trim()
        if (name.isEmpty()) throw Invalid("Enter your name.")
        if (name == current.trim()) return@act
        api.patch<User>("v1/me", jsonBody("name" to name), WorkspaceScope.None)
        runCatching { refreshMe() }
    }

    /** The clock the app shows times in: `auto`, `12h` or `24h`, account-wide. */
    suspend fun setTimeFormat(format: String): String? = account.act {
        if (format !in listOf("auto", "12h", "24h")) throw Invalid("Pick a clock.")
        api.patch<User>("v1/me", jsonBody("time_format" to format), WorkspaceScope.None)
        runCatching { refreshMe() }
    }

    /** `PUT /v1/me/avatar`: the prepared JPEG (square, at most 512 px). */
    suspend fun uploadAvatar(jpeg: ByteArray): String? {
        mutable.value = mutable.value.copy(photoBusy = true, error = null)
        var line: String? = null
        try {
            val result = account.attempt {
                api.uploadAs("PUT", "v1/me/avatar", "avatar.jpg", jpeg, User.serializer(), WorkspaceScope.None)
                runCatching { refreshMe() }
            }
            line = result.exceptionOrNull()?.let(::uploadLine)
            return line
        } finally {
            // The answer goes into the state the page shows, not only into a return value nobody reads.
            mutable.value = mutable.value.copy(photoBusy = false, error = line)
        }
    }

    suspend fun removeAvatar(): String? = account.act {
        api.delete("v1/me/avatar", workspace = WorkspaceScope.None)
        runCatching { refreshMe() }
    }

    /** The picker gave something that is not a usable image. */
    fun reportPhotoRefused() { mutable.value = mutable.value.copy(error = "That photo can't be used. Pick a PNG, JPEG, GIF or WebP image.") }

    suspend fun resendVerification(): String? = account.act { api.post<EmptyBody>("v1/auth/email/resend", null, WorkspaceScope.None) }

    /** Title, phone and pronouns: only the lines that changed are sent (limits 80, 40, 40; the server cleans them). */
    suspend fun saveProfile(current: MemberProfile, next: MemberProfile): String? = workspace.act {
        val title = next.title.trim(); val phone = next.phone.trim(); val pronouns = next.pronouns.trim()
        if (title.length > MemberProfile.TITLE_MAX || phone.length > MemberProfile.PHONE_MAX || pronouns.length > MemberProfile.PRONOUNS_MAX) throw Invalid("A line is too long.")
        val body = jsonBody(
            "title" to title.takeIf { it != current.title }, "phone" to phone.takeIf { it != current.phone }, "pronouns" to pronouns.takeIf { it != current.pronouns },
        )
        if (body.isEmpty()) return@act
        val answer: JsonObject = api.patch("v1/members/me/profile", body, bound.scope)
        val saved = answer["profile"]?.let { runCatching { ApiJson.decodeFromJsonElement(MemberProfile.serializer(), it) }.getOrNull() }
        if (bound.live()) mutable.value = mutable.value.copy(profile = saved ?: current.copy(title = title, phone = phone, pronouns = pronouns))
    }

    suspend fun setAvailability(value: Availability): String? = workspace.act {
        val wire = when (value) { Availability.Online -> "online"; Availability.Away -> "away"; Availability.Offline -> "offline" }
        api.patch<JsonObject>("v1/members/me/availability", jsonBody("availability" to wire), bound.scope)
        runCatching { refreshMe() }
    }

    override fun stop() { generation++ }
}
