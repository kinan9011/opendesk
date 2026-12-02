package de.swovo.opendesk.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.model.NotifChannel
import de.swovo.opendesk.core.model.MemberProfile
import de.swovo.opendesk.core.model.NotificationPrefs
import de.swovo.opendesk.core.model.NotificationTypeNames
import de.swovo.opendesk.core.model.PushDevice
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.core.model.on
import de.swovo.opendesk.core.settings.PlainText
import de.swovo.opendesk.ui.auth.ErrorText
import de.swovo.opendesk.ui.auth.FieldKind
import de.swovo.opendesk.ui.auth.OdTextField
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.auth.TextLink
import de.swovo.opendesk.ui.auth.rememberSubmit
import de.swovo.opendesk.ui.components.ActionChip
import de.swovo.opendesk.ui.components.Chip
import de.swovo.opendesk.ui.components.SelectBox
import de.swovo.opendesk.ui.theme.OpendeskTheme
import kotlinx.coroutines.launch

/** What the profile page can do; each returns the person-facing error line, or null when it worked. */
class ProfileActions(
    val saveName: suspend (current: String, next: String) -> String?,
    val saveProfile: suspend (current: MemberProfile, next: MemberProfile) -> String?,
    val setAvailability: suspend (Availability) -> String?,
    val resendVerification: suspend () -> String?,
    val choosePhoto: () -> Unit,
    val removePhoto: suspend () -> String?,
    val editSignature: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilePage(user: User, profile: MemberProfile?, availability: Availability?, photoBusy: Boolean, loadError: String?, actions: ProfileActions, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var resent by remember { mutableStateOf(false) }
    val nameSubmit = rememberSubmit()
    val profileSubmit = rememberSubmit()
    // Seeded from the current record and re-seeded when a newer one arrives (a form never holds an old copy).
    var name by remember(user.id, user.name) { mutableStateOf(user.name) }
    val seed = profile ?: MemberProfile()
    var title by remember(profile) { mutableStateOf(seed.title) }
    var phone by remember(profile) { mutableStateOf(seed.phone) }
    var pronouns by remember(profile) { mutableStateOf(seed.pronouns) }
    val colors = OpendeskTheme.colors

    SettingsPageScaffold("Profile", modifier, onBack) {
        (notice ?: loadError)?.let { ErrorText(it) }
        SettingsSection("Availability", footer = "Away and offline stop new tickets being assigned to you automatically.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in listOf(Availability.Online to "Online", Availability.Away to "Away", Availability.Offline to "Offline")) {
                    Chip(label, availability == value, { scope.launch { notice = actions.setAvailability(value) } }, tag = "availability-${label.lowercase()}")
                }
            }
        }
        SettingsSection("Name") {
            OdTextField("Your name", name, { name = it.take(80) }, FieldKind.Name, tag = "profile-name")
            nameSubmit.error?.let { ErrorText(it) }
            PrimaryButton("Save name", { scope.launch { nameSubmit.run { actions.saveName(user.name, name)?.let { throw UiMessage(it) } } } }, enabled = name.trim() != user.name.trim() && name.isNotBlank(), busy = nameSubmit.busy, tag = "profile-name-save")
        }
        SettingsSection("Photo") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                SecondaryButton(if (photoBusy) "Uploading" else "Choose a photo", { if (!photoBusy) actions.choosePhoto() }, tag = "profile-photo-choose")
                if (user.avatarSource == "upload") TextLink("Remove photo", { scope.launch { notice = actions.removePhoto() } }, tag = "profile-photo-remove")
            }
        }
        SettingsSection("Email", footer = "Sign-in and notification emails go here. To change it, use the web app.") {
            SettingsRow(user.email, subtitle = if (user.emailVerified == false) "Not confirmed" else null, tag = "profile-email")
            if (user.emailVerified == false) TextLink(if (resent) "Sent. Check your inbox" else "Send the confirmation email again", { if (!resent) scope.launch { notice = actions.resendVerification(); resent = notice == null } }, tag = "profile-resend")
        }
        SettingsSection("Your profile in this workspace", footer = "Customers see these on your replies.") {
            if (profile == null) Text("Loading", style = MaterialTheme.typography.bodySmall, color = colors.fg3) else {
                OdTextField("Job title", title, { title = it.take(MemberProfile.TITLE_MAX) }, FieldKind.Name, tag = "profile-title")
                OdTextField("Phone", phone, { phone = it.take(MemberProfile.PHONE_MAX) }, FieldKind.Address, tag = "profile-phone")
                OdTextField("Pronouns", pronouns, { pronouns = it.take(MemberProfile.PRONOUNS_MAX) }, FieldKind.Name, tag = "profile-pronouns")
                profileSubmit.error?.let { ErrorText(it) }
                val changed = title.trim() != seed.title || phone.trim() != seed.phone || pronouns.trim() != seed.pronouns
                PrimaryButton("Save profile", { scope.launch { profileSubmit.run { actions.saveProfile(seed, MemberProfile(title, phone, pronouns, seed.signatureHtml))?.let { throw UiMessage(it) } } } }, enabled = changed, busy = profileSubmit.busy, tag = "profile-save")
                SettingsRow("Edit your signature on the web", subtitle = "Rich text is edited on the web", tag = "profile-signature") { actions.editSignature() }
            }
        }
    }
}

/** The theme (this phone) and the clock (the account's). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearancePage(themeMode: String, timeFormat: String?, onTheme: (String) -> Unit, onTimeFormat: suspend (String) -> String?, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    SettingsPageScaffold("Appearance", modifier, onBack) {
        SettingsSection("Theme", footer = "Applies to this phone.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in listOf("system" to "Automatic", "light" to "Light", "dark" to "Dark")) Chip(label, themeMode == value, { onTheme(value) }, tag = "theme-$value")
            }
        }
        SettingsSection("Clock", footer = "Times in the app, for every workspace.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in listOf("auto" to "Automatic", "12h" to "12 hour", "24h" to "24 hour")) Chip(label, (timeFormat ?: "auto") == value, { scope.launch { notice = onTimeFormat(value) } }, tag = "clock-$value")
            }
            notice?.let { ErrorText(it) }
        }
    }
}

/** This phone's notifications and the account's other phones, with what each one mutes. */
@Composable
fun DevicePage(
    pushLine: String,
    devices: List<PushDevice>,
    pushTypes: List<Pair<String, String>>,
    canMute: Boolean,
    onMute: suspend (deviceId: String, type: String, muted: Boolean) -> String?,
    onRemove: suspend (deviceId: String) -> String?,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<PushDevice?>(null) }
    SettingsPageScaffold("This device", modifier, onBack) {
        notice?.let { ErrorText(it) }
        SettingsSection("Notifications on this phone") { Text(pushLine, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("device-push-line")) }
        for (d in devices) {
            SettingsSection(PlainText.clean(d.name, 60).ifEmpty { "Phone" } + if (d.current) " (this phone)" else "", footer = listOfNotNull(d.platform, d.appVersion?.let { "v$it" }).joinToString(" · ")) {
                if (canMute) pushTypes.forEach { (type, label) ->
                    ToggleRow("Mute: $label", type in d.mutedTypes, { muted -> scope.launch { notice = onMute(d.id, type, muted) } }, tag = "mute-${d.id}-$type")
                }
                if (!d.current) TextLink("Remove this phone", { removing = d }, tag = "device-remove-${d.id}")
            }
        }
    }
    removing?.let { d ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { removing = null }) {
            ConfirmPlanContent(de.swovo.opendesk.core.settings.ConfirmPlan("Remove this phone?", listOf("“${PlainText.clean(d.name, 60)}”, so it stops getting notifications"), "Remove"), { removing = null; scope.launch { notice = onRemove(d.id) } }, { removing = null })
        }
    }
}

/** What the person hears: the email schedule and pause (the account's), and each type's channels for this workspace. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotificationsPage(
    prefs: NotificationPrefs?,
    error: String?,
    notice: String?,
    actions: NotificationActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    fun run(block: suspend () -> String?) { scope.launch { problem = block() } }
    SettingsPageScaffold("Notifications", modifier, onBack) {
        (problem ?: error)?.let { ErrorText(it) }
        notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3, modifier = Modifier.testTag("notifications-notice")) }
        if (prefs == null) { if (error == null) Text("Loading", style = MaterialTheme.typography.bodySmall); return@SettingsPageScaffold }
        if (!prefs.emailVerified) Text("Notification emails go to a confirmed address only. Confirm yours on the Profile page.", style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
        SettingsSection("Email", footer = "The schedule applies to every workspace.") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((value, label) in NotificationPrefs.CADENCES) Chip(label, prefs.emailCadence == value, { run { actions.setCadence(value) } }, tag = "cadence-$value")
            }
            if (prefs.emailCadence == "daily") {
                Text("Send at", style = MaterialTheme.typography.labelMedium, color = OpendeskTheme.colors.fg3)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (h in listOf(6, 7, 8, 9, 10, 12, 14, 17, 18)) Chip("%02d:00".format(h), prefs.digestHour == h, { run { actions.setDigestHour(h) } }, tag = "digest-$h")
                }
            }
            SettingsRow("Time zone", subtitle = PlainText.clean(prefs.timezone, 64), tag = "notifications-timezone")
            TextLink("Use this phone's time zone", { run { actions.useDeviceTimezone() } }, tag = "notifications-use-timezone")
        }
        SettingsSection("Pause", footer = "Nothing is emailed, pushed or shown on the desktop meanwhile. It stays in the app.") {
            if (prefs.pausedUntil != null) {
                SettingsRow("Paused until ${prefs.pausedUntil.take(16).replace('T', ' ')}", tag = "notifications-paused")
                SecondaryButton("Resume now", { run { actions.pause(null) } }, tag = "notifications-resume")
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((days, label) in listOf(1 to "1 day", 7 to "1 week", 30 to "30 days")) ActionChip("Pause $label", { run { actions.pause(days) } }, tag = "pause-$days")
                }
            }
        }
        val groups = prefs.types.groupBy { it.group }
        for ((group, rows) in groups) {
            SettingsSection(NotificationTypeNames.group(group)) {
                for (t in rows) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(NotificationTypeNames.type(t.type), style = MaterialTheme.typography.bodyLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (channel in NotifChannel.entries) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SelectBox(t.on(channel), { v -> run { actions.setChannel(t.type, channel, v) } }, "${NotificationTypeNames.type(t.type)}: ${channel.label}", tag = "chan-${t.type}-${channel.wire}")
                                Text(channel.label, style = MaterialTheme.typography.bodySmall, color = OpendeskTheme.colors.fg3)
                            }
                        }
                    }
                }
            }
        }
        if (prefs.teams.isNotEmpty()) SettingsSection("Teams", footer = "Off: you hear nothing about a team's tickets that nobody has taken.") {
            for (t in prefs.teams) ToggleRow(PlainText.clean(t.name, 60), t.notify, { v -> run { actions.setTeamNotify(t.id, v) } }, tag = "team-notify-${t.id}")
        }
        if (prefs.unsubscribedAt != null) SettingsSection("Email is off", footer = "You used an unsubscribe link in this workspace.") { SecondaryButton("Turn email back on", { run { actions.resubscribe() } }, tag = "notifications-resubscribe") }
        if (prefs.emailVerified) TextLink("Send me a test email", { run { actions.sendTest() } }, tag = "notifications-test")
    }
}

class NotificationActions(
    val setChannel: suspend (type: String, channel: NotifChannel, value: Boolean) -> String?,
    val setTeamNotify: suspend (id: String, value: Boolean) -> String?,
    val setCadence: suspend (String) -> String?,
    val setDigestHour: suspend (Int) -> String?,
    val useDeviceTimezone: suspend () -> String?,
    val pause: suspend (days: Int?) -> String?,
    val resubscribe: suspend () -> String?,
    val sendTest: suspend () -> String?,
)

@Composable
fun AboutPage(version: String, device: String, server: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    SettingsPageScaffold("About", modifier, onBack) {
        SettingsSection(null) {
            SettingsRow("Version", trailing = version, tag = "about-version")
            SettingsRow("This device", trailing = device, tag = "about-device")
            SettingsRow("Server", trailing = server, tag = "about-server")
        }
    }
}
