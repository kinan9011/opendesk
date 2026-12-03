package de.swovo.opendesk.ui.notifications

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.NotificationAdd
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.push.PushManager
import de.swovo.opendesk.ui.components.ChipButton
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.OdRadius
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme

/** What the notice says: the phone has not been asked yet, or the person said no (`NotificationsPushNotice.swift`). */
enum class PushNoticeKind(val key: String) { Denied("denied"), Ask("ask") }

/** The notice that applies, or null when notifications can be shown (or push is not on): [asked] is whether the system prompt was answered once. */
fun pushNoticeKind(status: PushManager.Status?, asked: Boolean): PushNoticeKind? =
    if (status == PushManager.Status.NeedsPermission) (if (asked) PushNoticeKind.Denied else PushNoticeKind.Ask) else null

/**
 * A calm card above the list when this phone can't show notifications yet, with the one thing that fixes it: "Turn on" asks, "Settings" opens
 * the app's notification settings. A small cross puts it away (the caller keeps which kind was put away).
 */
@Composable
fun PushNotice(kind: PushNoticeKind, onFix: () -> Unit, onHide: () -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val hue = if (kind == PushNoticeKind.Denied) Hue.Amber else Hue.Blue
    val shape = RoundedCornerShape(OdRadius.Card)
    Row(
        modifier.fillMaxWidth().clip(shape).background(c.surface).border(BorderStroke(1.dp, c.line), shape).padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp).testTag("push-notice"),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(hue.soft), Alignment.Center) {
            Icon(if (kind == PushNoticeKind.Denied) Icons.Outlined.NotificationsOff else Icons.Outlined.NotificationAdd, contentDescription = null, tint = hue.text, modifier = Modifier.size(16.dp))
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
            Text(stringResource(if (kind == PushNoticeKind.Denied) R.string.push_notice_off_title else R.string.push_notice_ask_title), style = OdType.text(14f, FontWeight.SemiBold), color = c.fg)
            Text(stringResource(if (kind == PushNoticeKind.Denied) R.string.push_notice_off_body else R.string.push_notice_ask_body), style = OdType.text(12.5f), color = c.fg3)
        }
        ChipButton(stringResource(if (kind == PushNoticeKind.Denied) R.string.push_notice_settings else R.string.push_notice_turn_on), onFix, filled = true, tag = "push-notice-fix")
        val hide = stringResource(R.string.push_notice_hide)
        Box(Modifier.width(24.dp).height(30.dp).tap(onClick = onHide).semantics { contentDescription = hide }.testTag("push-notice-hide"), Alignment.Center) {
            Icon(Icons.Outlined.Close, contentDescription = null, tint = c.fg4, modifier = Modifier.size(13.dp))
        }
    }
}
