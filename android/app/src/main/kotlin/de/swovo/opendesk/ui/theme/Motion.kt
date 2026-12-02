package de.swovo.opendesk.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.delay

/**
 * Whether motion should be left out: the system's "remove animations" setting (the animator duration scale at zero). The
 * platform's own animations (scrolling, bottom sheets, ripples) already follow it; what the app draws itself asks this.
 */
fun reduceMotion(context: Context): Boolean =
    try { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f } catch (_: SecurityException) { false }

val LocalReduceMotion = staticCompositionLocalOf { false }

/**
 * How things move: the iPhone's spring presets (`Motion.swift`), as Compose springs (stiffness = (2π / response)²). Every
 * animation the app draws goes through this file and stands still when [LocalReduceMotion] is on (`ReducedMotionTest`).
 */
enum class Feel(private val damping: Float, private val stiffness: Float) {
    /** A button pressed. */
    Press(0.75f, 815f),
    /** Tabs, toggles, a list reordering, a toast. */
    Snappy(0.86f, 385f),
    /** A search field morphing, a scroll, a panel growing. */
    Smooth(0.88f, 224f),
    /** A small fade: ease-out over 160 ms. */
    Fade(1f, 0f);

    fun <T> spec(): FiniteAnimationSpec<T> = if (this == Fade) tween(160, easing = LinearOutSlowInEasing) else spring(damping, stiffness)
}

@Composable
private fun <T> Feel.specFor(): FiniteAnimationSpec<T> = if (LocalReduceMotion.current) snap() else spec()

@Composable
fun animateOd(target: Float, feel: Feel = Feel.Snappy, label: String = "od"): State<Float> = animateFloatAsState(target, feel.specFor(), label = label)

@Composable
fun animateOdDp(target: Dp, feel: Feel = Feel.Snappy, label: String = "od"): State<Dp> = animateDpAsState(target, feel.specFor(), label = label)

@Composable
fun animateOdColor(target: Color, feel: Feel = Feel.Fade, label: String = "od"): State<Color> = animateColorAsState(target, feel.specFor(), label = label)

/** A pressed control shrinks a little (0.97 by default; 0.92 for a header button, 0.9 for the Ollie button) and springs back. */
fun Modifier.pressScale(source: InteractionSource, pressed: Float = 0.97f): Modifier = composed {
    val down by source.collectIsPressedAsState()
    val scale by animateOd(if (down) pressed else 1f, Feel.Press, "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** The size of a block follows its content. */
fun Modifier.odContentSize(): Modifier = composed { if (LocalReduceMotion.current) this else animateContentSize(Feel.Snappy.spec()) }

/** A pulse from 1 down to 0.55 and back over 0.9 s: skeleton rows waiting for data. Still at 1 when motion is reduced. */
@Composable
fun rememberPulse(): State<Float> {
    if (LocalReduceMotion.current) return remember { mutableStateOf(1f) }
    val t = rememberInfiniteTransition(label = "pulse")
    return t.animateFloat(1f, 0.55f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse")
}

/** 0 to 1 over 1.2 s, ease-out, repeating: the ripple behind a live dot. Still at 0 when motion is reduced. */
@Composable
fun rememberPing(): State<Float> {
    if (LocalReduceMotion.current) return remember { mutableStateOf(0f) }
    val t = rememberInfiniteTransition(label = "ping")
    return t.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearOutSlowInEasing)), label = "ping")
}

/** 0 to 1 over 1.1 s, linear, repeating: the three dots of someone typing. Still at 0 when motion is reduced. */
@Composable
fun rememberTypingPhase(): State<Float> {
    if (LocalReduceMotion.current) return remember { mutableStateOf(0f) }
    val t = rememberInfiniteTransition(label = "typing")
    return t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = androidx.compose.animation.core.LinearEasing)), label = "typing")
}

/** A turn of [seconds] seconds, repeating: Ollie's gradient. Still when motion is reduced. */
@Composable
fun rememberTurn(seconds: Float, label: String = "turn"): State<Float> {
    if (LocalReduceMotion.current) return remember { mutableStateOf(0f) }
    val t = rememberInfiniteTransition(label = label)
    return t.animateFloat(0f, 1f, infiniteRepeatable(tween((seconds * 1000).toInt(), easing = androidx.compose.animation.core.LinearEasing)), label = label)
}

/** A breathing between [low] and [high] over [seconds] seconds: Ollie's body, the launch mark. Still at 1 when motion is reduced. */
@Composable
fun rememberBreath(low: Float, high: Float, seconds: Float, label: String = "breath"): State<Float> {
    if (LocalReduceMotion.current) return remember { mutableStateOf(1f) }
    val t = rememberInfiniteTransition(label = label)
    return t.animateFloat(low, high, infiniteRepeatable(tween((seconds * 1000).toInt(), easing = FastOutSlowInEasing), RepeatMode.Reverse), label = label)
}

/** A list row that glides to its new place when the list changes (a ticket solved, one arriving live); still with motion reduced. */
@Composable
fun LazyItemScope.odItemPlacement(): Modifier =
    if (LocalReduceMotion.current) Modifier else Modifier.animateItem(fadeInSpec = Feel.Fade.spec(), placementSpec = Feel.Snappy.spec(), fadeOutSpec = Feel.Fade.spec())

/** Which edge a block comes from when it appears. */
enum class Edge { Top, Bottom, None }

/** Shows [content] with a fade and a short slide from [from] (a toast from the top, the tab bar and a bulk bar from the bottom); with no motion it just appears. */
@Composable
fun OdVisible(visible: Boolean, modifier: Modifier = Modifier, from: Edge = Edge.None, content: @Composable () -> Unit) {
    val reduced = LocalReduceMotion.current
    val sign = if (from == Edge.Top) -1 else 1
    val enter = if (reduced) EnterTransition.None else fadeIn(Feel.Fade.spec()) + (if (from == Edge.None) EnterTransition.None else slideInVertically(Feel.Snappy.spec()) { sign * it / 2 })
    val exit = if (reduced) ExitTransition.None else fadeOut(Feel.Fade.spec()) + (if (from == Edge.None) ExitTransition.None else slideOutVertically(Feel.Snappy.spec()) { sign * it / 2 })
    AnimatedVisibility(visible, modifier, enter, exit) { content() }
}

/**
 * A row that changed live washes blue once and fades over 1.1 s (the iPhone's live pulse); [trigger] is anything that changes
 * when the row does (its update time). The first value draws nothing.
 */
fun Modifier.liveFlash(trigger: Any?, color: Color): Modifier = composed {
    val reduced = LocalReduceMotion.current
    val alpha = remember { Animatable(0f) }
    val first = remember { mutableStateOf(true) }
    LaunchedEffect(trigger) {
        if (first.value) { first.value = false; return@LaunchedEffect }
        if (reduced) return@LaunchedEffect
        alpha.snapTo(1f)
        delay(150)
        alpha.animateTo(0f, tween(1100, easing = LinearOutSlowInEasing))
    }
    drawBehind { if (alpha.value > 0f) drawRect(color.copy(alpha = color.alpha * alpha.value)) }
}
