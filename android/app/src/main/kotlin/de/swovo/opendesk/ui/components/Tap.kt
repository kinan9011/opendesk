package de.swovo.opendesk.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

/**
 * The one way a thing in this app is tapped: a button for a screen reader (a role, so it is announced as one), laid out at
 * least 48 dp in both directions (the size a thumb needs), with the plain `clickable` behaviour otherwise. A control that
 * is a switch, a checkbox or a tab says so by passing its own [role]. `SemanticsAudit` and `SourceInvariantsTest` hold
 * every screen to it: no `clickable` outside this file.
 */
fun Modifier.tap(enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier =
    this.minimumInteractiveComponentSize().clickable(enabled = enabled, role = role, onClick = onClick)

/** The same tap for a control that shows its own press (the iPhone's small scale, `pressScale`) instead of a ripple: pass the [source] both read. */
fun Modifier.tapPressed(source: MutableInteractionSource, enabled: Boolean = true, role: Role = Role.Button, onClick: () -> Unit): Modifier =
    this.minimumInteractiveComponentSize().clickable(interactionSource = source, indication = null, enabled = enabled, role = role, onClick = onClick)

/** [tapPressed] that also does something on a long press (the Account tab opens the account switcher); the press is spoken as a button with both actions. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tapPressedOrHold(source: MutableInteractionSource, onLongClick: () -> Unit, role: Role = Role.Button, onClick: () -> Unit): Modifier =
    this.minimumInteractiveComponentSize().combinedClickable(interactionSource = source, indication = null, role = role, onLongClick = onLongClick, onClick = onClick)
