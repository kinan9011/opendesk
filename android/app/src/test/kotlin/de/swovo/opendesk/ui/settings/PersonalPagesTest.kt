package de.swovo.opendesk.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import de.swovo.opendesk.core.model.Availability
import de.swovo.opendesk.core.model.NotifChannel
import de.swovo.opendesk.core.model.MemberProfile
import de.swovo.opendesk.core.model.NotificationPrefs
import de.swovo.opendesk.core.model.NotificationTeamPref
import de.swovo.opendesk.core.model.NotificationTypePrefs
import de.swovo.opendesk.core.model.PushDevice
import de.swovo.opendesk.core.model.User
import de.swovo.opendesk.ui.theme.OpendeskTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h3000dp-xhdpi")
class PersonalPagesTest {
    @get:Rule val rule = createComposeRule()
    private val log = mutableListOf<String>()
    private val profileActions = ProfileActions(
        saveName = { _, n -> log += "name:$n"; null }, saveProfile = { _, n -> log += "profile:${n.title}"; null }, setAvailability = { log += "avail:$it"; null },
        resendVerification = { log += "resend"; null }, choosePhoto = { log += "photo" }, removePhoto = { log += "remove-photo"; null }, editSignature = { log += "signature" },
    )

    @Test fun theProfileFormsFollowTheStoreWhenARecordArrivesLate() {
        var profile by mutableStateOf<MemberProfile?>(null)
        rule.setContent { OpendeskTheme { ProfilePage(User("u1", "ada@acme.com", "Ada"), profile, Availability.Online, false, null, profileActions) } }
        rule.onNodeWithTag("profile-title").assertDoesNotExist()
        profile = MemberProfile("Lead", "1", "she")
        rule.waitForIdle()
        rule.onNodeWithTag("profile-title").assertTextContains("Lead")
        profile = MemberProfile("Director", "1", "she")
        rule.waitForIdle()
        rule.onNodeWithTag("profile-title").assertTextContains("Director")
    }

    @Test fun savingIsOfferedOnlyForAChange() {
        rule.setContent { OpendeskTheme { ProfilePage(User("u1", "ada@acme.com", "Ada"), MemberProfile("Lead"), null, false, null, profileActions) } }
        rule.onNodeWithTag("profile-save").assertIsNotEnabled()
        rule.onNodeWithTag("profile-name-save").assertIsNotEnabled()
        rule.onNodeWithTag("profile-title").performTextReplacement("Head")
        rule.onNodeWithTag("profile-save").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf("profile:Head"), log)
    }

    @Test fun anUnconfirmedEmailOffersTheResendAndTheSignatureGoesToTheWeb() {
        rule.setContent { OpendeskTheme { ProfilePage(User("u1", "ada@acme.com", "Ada", emailVerified = false), MemberProfile(), null, false, null, profileActions) } }
        rule.onNodeWithTag("profile-resend").performClick()
        rule.onNodeWithTag("profile-signature").performClick()
        rule.waitForIdle()
        assertEquals(listOf("resend", "signature"), log)
    }

    @Test fun theRemovePhotoLinkIsOfferedOnlyForAnUploadedPhoto() {
        rule.setContent { OpendeskTheme { ProfilePage(User("u1", "a", "Ada", avatarSource = "google"), MemberProfile(), null, false, null, profileActions) } }
        rule.onNodeWithTag("profile-photo-remove").assertDoesNotExist()
    }

    @Test fun appearanceChipsReachTheirHandlers() {
        var mode = "system"
        rule.setContent { OpendeskTheme { AppearancePage(mode, "24h", { mode = it }, { log += "clock:$it"; null }) } }
        rule.onNodeWithTag("theme-dark").performClick()
        rule.onNodeWithTag("clock-12h").performClick()
        rule.waitForIdle()
        assertEquals("dark", mode)
        assertEquals(listOf("clock:12h"), log)
    }

    private val prefs = NotificationPrefs(
        types = listOf(NotificationTypePrefs("assigned", "tickets", email = true, push = true, desktop = false)),
        teams = listOf(NotificationTeamPref("t1", "Support", true)),
    )
    private val actions = NotificationActions(
        setChannel = { t, c, v -> log += "chan:$t:${c.wire}:$v"; null }, setTeamNotify = { i, v -> log += "team:$i:$v"; null }, setCadence = { log += "cad:$it"; null }, setDigestHour = { log += "hour:$it"; null },
        useDeviceTimezone = { log += "tz"; null }, pause = { log += "pause:$it"; null }, resubscribe = { log += "resub"; null }, sendTest = { log += "test"; null },
    )

    @Test fun switchesSendTheTypeTheChannelAndTheNewValue() {
        rule.setContent { OpendeskTheme { NotificationsPage(prefs, null, null, actions) } }
        rule.onNodeWithTag("chan-assigned-desktop").performClick()
        rule.onNodeWithTag("chan-assigned-email").performClick()
        rule.onNodeWithTag("team-notify-t1").performClick()
        rule.onNodeWithTag("cadence-daily").performClick()
        rule.onNodeWithTag("pause-7").performClick()
        rule.waitForIdle()
        assertEquals(listOf("chan:assigned:desktop:true", "chan:assigned:email:false", "team:t1:false", "cad:daily", "pause:7"), log)
    }

    @Test fun theDigestHourShowsOnlyForADailyCadenceAndAPauseOffersResume() {
        var p by mutableStateOf(prefs)
        rule.setContent { OpendeskTheme { NotificationsPage(p, null, null, actions) } }
        rule.onNodeWithTag("digest-9").assertDoesNotExist()
        p = prefs.copy(emailCadence = "daily", pausedUntil = "2027-01-01T10:00:00Z")
        rule.waitForIdle()
        rule.onNodeWithTag("digest-9").assertIsDisplayed()
        rule.onNodeWithTag("notifications-resume").performClick()
        rule.waitForIdle()
        assertTrue(log.contains("pause:null"))
    }

    @Test fun loadingAndErrorsAreSaidAndAnUnsubscribedWorkspaceOffersResubscribe() {
        var p by mutableStateOf<NotificationPrefs?>(null)
        rule.setContent { OpendeskTheme { NotificationsPage(p, null, null, actions) } }
        rule.onNodeWithTag("settings-page").assertIsDisplayed()
        p = prefs.copy(unsubscribedAt = "2026-01-01T00:00:00Z")
        rule.waitForIdle()
        rule.onNodeWithTag("notifications-resubscribe").performClick()
        rule.waitForIdle()
        assertEquals(listOf("resub"), log)
    }

    @Test fun theDevicePageMutesPerPhoneAndNeverOffersRemovingThisOne() {
        val devices = listOf(PushDevice("d1", "android", "Pixel", current = true, mutedTypes = listOf("assigned")), PushDevice("d2", "ios", "iPhone"))
        rule.setContent { OpendeskTheme { DevicePage("Notifications are on.", devices, listOf("assigned" to "Assigned", "mentioned" to "Mentioned"), true, { d, t, m -> log += "mute:$d:$t:$m"; null }, { log += "remove:$it"; null }) } }
        rule.onNodeWithTag("device-push-line").assertTextContains("Notifications are on.")
        rule.onNodeWithTag("device-remove-d1").assertDoesNotExist()
        rule.onNodeWithTag("device-remove-d2").assertIsDisplayed()
        rule.onNodeWithTag("mute-d2-mentioned").performClick()
        rule.waitForIdle()
        assertEquals(listOf("mute:d2:mentioned:true"), log)
    }

    @Test fun aboutShowsTheVersionTheDeviceAndTheServer() {
        rule.setContent { OpendeskTheme { AboutPage("1.2.3", "Pixel 9", "opendesk.sh") } }
        rule.onNodeWithTag("about-version").assertIsDisplayed()
        rule.onNodeWithTag("about-server").assertIsDisplayed()
    }
}
