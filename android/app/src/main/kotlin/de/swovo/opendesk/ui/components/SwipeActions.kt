package de.swovo.opendesk.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.Hue
import de.swovo.opendesk.ui.theme.LocalReduceMotion
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.rememberHaptics
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** One button a row reveals when it is swiped: a label, an icon and the colour behind them. The first is the nearest to the row. */
class SwipeAction(val label: String, val icon: ImageVector, val fill: Color, val tag: String, val ink: Color = OdWhite, val onClick: () -> Unit)

/** The usual colours of the actions a list's rows reveal (`.swipeActions` on the iPhone): red for Delete, grey for Archive, indigo for Duplicate. */
object SwipeTone {
    val Delete: Color @Composable get() = Hue.Red.solid
    val Archive: Color @Composable get() = Hue.Gray.solid
    val Duplicate: Color @Composable get() = Hue.Indigo.solid
}

/** The glyphs of those actions. */
object SwipeIcon {
    val Delete: ImageVector get() = Icons.Outlined.DeleteOutline
    val Archive: ImageVector get() = Icons.Outlined.Archive
    val Copy: ImageVector get() = Icons.Outlined.ContentCopy
}

/**
 * A row that swipes to the left and stays open on its [actions] (the iPhone's trailing `.swipeActions`, with no full swipe: an action is a tap
 * on its button, and a delete asks to confirm in its own sheet). It opens past half the way or with a flick and closes again by a swipe back.
 * Each button is also in the row's semantics, so a screen reader reaches them without the gesture. [shape] clips what is revealed (a card's corners).
 */
@Composable
fun SwipeActionsRow(actions: List<SwipeAction>, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = RectangleShape, content: @Composable () -> Unit) {
    if (!enabled || actions.isEmpty()) { Box(modifier) { content() }; return }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val cell = 76.dp
    val reveal = with(LocalDensity.current) { (cell * actions.size).toPx() }
    val offset = remember { Animatable(0f) }
    val still = LocalReduceMotion.current
    fun settle(open: Boolean) = scope.launch { offset.animateTo(if (open) -reveal else 0f, if (still) snap() else Feel.Snappy.spec()) }
    val drag = rememberDraggableState { delta -> scope.launch { offset.snapTo((offset.value + delta).coerceIn(-reveal, 0f)) } }
    Box(modifier.clip(shape)) {
        Row(Modifier.matchParentSize(), Arrangement.End) {
            for (a in actions.reversed()) {
                Column(
                    Modifier.width(cell).fillMaxHeight().background(a.fill)
                        .tap(onClick = { haptics.tap(); settle(false); a.onClick() })
                        .clearAndSetSemantics { testTag = a.tag; role = Role.Button; contentDescription = a.label; onClick { a.onClick(); true } },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Icon(a.icon, contentDescription = null, tint = a.ink, modifier = Modifier.size(20.dp))
                    Text(a.label, style = OdType.text(11.5f, FontWeight.Medium), color = a.ink, maxLines = 1)
                }
            }
        }
        Box(
            Modifier.offset { IntOffset(offset.value.roundToInt(), 0) }.draggable(
                drag, Orientation.Horizontal,
                onDragStopped = { velocity -> settle(open = offset.value < -reveal / 2 || velocity < -900f) },
            ),
        ) { content() }
    }
}
