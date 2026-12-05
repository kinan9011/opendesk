package de.swovo.opendesk.ui.ticket

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.core.model.ReplyDraft
import de.swovo.opendesk.core.stores.HeldSend
import de.swovo.opendesk.core.support.ScheduleTime
import de.swovo.opendesk.ui.auth.PrimaryButton
import de.swovo.opendesk.ui.auth.SecondaryButton
import de.swovo.opendesk.ui.components.SheetHeader
import de.swovo.opendesk.ui.components.tap
import de.swovo.opendesk.ui.shortcuts.trackTyping
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.glass
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The time a reply is scheduled for, in the device's zone and the reader's language. */
fun scheduleLabel(sendAt: String, zone: ZoneId, locale: Locale): String =
    runCatching { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(locale).withZone(zone).format(Instant.parse(sendAt)) }.getOrDefault(sendAt)

/**
 * What the ticket shows about the member's own scheduled reply: when it goes, with Send now, Change time and Cancel; or, when its scheduled send did not
 * go out, why, in plain words (the draft is theirs again). Nothing for a draft that is neither.
 */
@Composable
fun ScheduledReplyRow(draft: ReplyDraft, zone: ZoneId, locale: Locale, busy: Boolean, onSendNow: () -> Unit, onChange: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = OpendeskTheme.colors
    val schedule = draft.schedule
    if (schedule != null) {
        Row(modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 6.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
            Text(
                stringResource(R.string.scheduled_for, scheduleLabel(schedule.sendAt, zone, locale)), style = OdType.text(13.5f, FontWeight.Medium), color = c.fg,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp).testTag("scheduled-pill"),
            )
            ScheduleAction(stringResource(R.string.scheduled_send_now), stringResource(R.string.scheduled_send_now), !busy, onSendNow, "scheduled-send-now")
            ScheduleAction(stringResource(R.string.scheduled_change), stringResource(R.string.scheduled_change), !busy, onChange, "scheduled-change")
            ScheduleAction(stringResource(R.string.action_cancel), stringResource(R.string.scheduled_cancel_desc), !busy, onCancel, "scheduled-cancel")
        }
    } else draft.error?.let { why ->
        Text(
            why, style = OdType.text(13f, FontWeight.Medium), color = c.dangerFg,
            modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("scheduled-error"),
        )
    }
}

@Composable
private fun ScheduleAction(label: String, description: String, enabled: Boolean, onClick: () -> Unit, tag: String) {
    val c = OpendeskTheme.colors
    Box(Modifier.tap(enabled = enabled, onClick = onClick).semantics { contentDescription = description }.testTag(tag), Alignment.Center) {
        Text(label, style = OdType.text(13.5f, FontWeight.SemiBold), color = if (enabled) c.fg else c.fg3, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

/**
 * The sheet that picks the time to send a reply: the date and the time typed in the device's zone (as the changelog form takes them), starting an hour
 * ahead or at [initial]. Scheduling is offered only for a time that is more than a minute away and within a year; the reason it is not is said under the fields.
 */
@Composable
fun ScheduleSheetContent(now: Instant, zone: ZoneId, initial: Instant?, onSchedule: (Instant) -> Unit, onDismiss: () -> Unit) {
    val c = OpendeskTheme.colors
    val start = remember(initial) { initial?.let { ScheduleTime.fields(it, zone) } ?: ScheduleTime.suggested(now, zone) }
    var date by remember { mutableStateOf(start.first) }
    var time by remember { mutableStateOf(start.second) }
    val checked = ScheduleTime.check(date, time, zone, now)
    val dateLabel = stringResource(R.string.schedule_date)
    val timeLabel = stringResource(R.string.schedule_time)
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).testTag("schedule-sheet"), Arrangement.spacedBy(10.dp)) {
        SheetHeader(stringResource(R.string.schedule_title), modifier = Modifier.padding(horizontal = 0.dp), subtitle = stringResource(R.string.schedule_hint, zone.id))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                date, { date = it }, singleLine = true, label = { Text(dateLabel) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.weight(1.4f).trackTyping().semantics { contentDescription = dateLabel }.testTag("schedule-date"),
            )
            OutlinedTextField(
                time, { time = it }, singleLine = true, label = { Text(timeLabel) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f).trackTyping().semantics { contentDescription = timeLabel }.testTag("schedule-time"),
            )
        }
        (checked as? ScheduleTime.Result.Bad)?.let { bad ->
            Text(
                stringResource(
                    when (bad.reason) {
                        ScheduleTime.Reason.BadDate -> R.string.schedule_bad_date
                        ScheduleTime.Reason.BadTime -> R.string.schedule_bad_time
                        ScheduleTime.Reason.TooSoon -> R.string.schedule_too_soon
                        ScheduleTime.Reason.TooFar -> R.string.schedule_too_far
                    },
                ),
                style = OdType.text(12.5f, FontWeight.Medium), color = c.dangerFg, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("schedule-error"),
            )
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
            SecondaryButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f), tag = "schedule-cancel")
            PrimaryButton(stringResource(R.string.schedule_confirm), { (checked as? ScheduleTime.Result.Ok)?.let { onSchedule(it.at) } }, Modifier.weight(1f), enabled = checked is ScheduleTime.Result.Ok, tag = "schedule-confirm")
        }
    }
}

/**
 * The replies waiting out the undo hold, over everything (the app root): a countdown and Undo for each, wherever the person has gone since pressing Send.
 * Each countdown has its own clock, so only its number is drawn again; nothing is posted until it reaches zero.
 */
@Composable
fun HeldSendsBar(held: List<HeldSend>, onUndo: (String) -> Unit, modifier: Modifier = Modifier) {
    if (held.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
        for (h in held) HeldRow(h, onUndo)
    }
}

/** Says that a held reply could not be sent (its words are still the ticket's draft); goes by itself after a few seconds or on a tap. */
@Composable
fun HeldFailedNotice(failed: HeldSend?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (failed == null) return
    val c = OpendeskTheme.colors
    LaunchedEffect(failed.id) { delay(6000); onDismiss() }
    Text(
        stringResource(R.string.held_not_sent), style = OdType.text(13.5f, FontWeight.Medium), color = c.dangerFg,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).glass(RoundedCornerShape(16.dp)).tap(onClick = onDismiss).padding(14.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }.testTag("held-failed"),
    )
}

@Composable
private fun HeldRow(h: HeldSend, onUndo: (String) -> Unit) {
    val c = OpendeskTheme.colors
    val undoWords = stringResource(R.string.held_undo_desc)
    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 6.dp).testTag("held-send"), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        HeldCountdown(h, Modifier.weight(1f).padding(vertical = 12.dp), c.fg)
        Box(Modifier.tap { onUndo(h.id) }.semantics { contentDescription = undoWords }.testTag("held-undo"), Alignment.Center) {
            Text(stringResource(R.string.held_undo), style = OdType.text(14f, FontWeight.SemiBold), color = c.fg, modifier = Modifier.padding(horizontal = 10.dp))
        }
    }
}

/** The seconds left, counted on the frame clock from when it first showed; only the whole second shown is read by the text, so it is drawn once a second. */
@Composable
private fun HeldCountdown(h: HeldSend, modifier: Modifier, color: androidx.compose.ui.graphics.Color) {
    val total = remember(h.id) { (h.releaseAtMs - System.currentTimeMillis()).coerceAtLeast(0) }
    var elapsed by remember(h.id) { mutableLongStateOf(0) }
    LaunchedEffect(h.id) {
        val begun = withFrameMillis { it }
        while (true) { delay(200); elapsed = withFrameMillis { it } - begun }
    }
    val left by remember(h.id) { derivedStateOf { ((total - elapsed + 999) / 1000).toInt().coerceAtLeast(0) } }
    Text(
        if (h.label.isBlank()) stringResource(R.string.held_sending, left) else stringResource(R.string.held_sending_to, h.label, left),
        style = OdType.text(14f, FontWeight.Medium), color = color, modifier = modifier.testTag("held-countdown"),
    )
}
