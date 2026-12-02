package de.swovo.opendesk.ui.auth

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.swovo.opendesk.R
import de.swovo.opendesk.ui.components.tapPressed
import de.swovo.opendesk.ui.theme.pressScale
import de.swovo.opendesk.ui.theme.AuthSky
import de.swovo.opendesk.ui.theme.Feel
import de.swovo.opendesk.ui.theme.OdType
import de.swovo.opendesk.ui.theme.OdWhite
import de.swovo.opendesk.ui.theme.OpendeskTheme
import de.swovo.opendesk.ui.theme.TitleShadow
import de.swovo.opendesk.ui.theme.animateOdDp

/**
 * The landing page's paintings, one per step of signing in (`Painting`, `AuthScene.swift`). [sky] is the colour behind the
 * painting while it decodes and under the title for contrast; [focus] is where across the painting the frame looks when it is
 * narrower than the painting (0 the left edge, 1 the right): toward open sky, away from the brightest clouds.
 */
enum class Painting(@DrawableRes val res: Int, val sky: Color, val focus: Float) {
    Roadside(R.drawable.painting_roadside, AuthSky.Roadside, 0.3f),
    Meadow(R.drawable.painting_meadow, AuthSky.Meadow, 0.3f),
    BigCloud(R.drawable.painting_big_cloud, AuthSky.BigCloud, 0.04f),
    SkyFields(R.drawable.painting_sky_fields, AuthSky.SkyFields, 0.35f),
    Plains(R.drawable.painting_plains, AuthSky.Plains, 0.3f),
}

/** A painting filling its frame, calmer in dark mode, with the sky deepened at the top so white type over it reads (the site's hero does the same). */
@Composable
fun PaintingView(painting: Painting, modifier: Modifier = Modifier) {
    val ink = AuthSky.Ink
    val gradient = Brush.verticalGradient(
        0f to ink.copy(alpha = 0.72f), 0.32f to ink.copy(alpha = 0.42f), 0.55f to ink.copy(alpha = 0.1f), 0.72f to Color.Transparent,
    )
    Box(modifier.background(painting.sky).clipToBounds().clearAndSetSemantics {}) {
        Image(
            painterResource(painting.res), contentDescription = null, modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop, alignment = BiasAlignment(painting.focus * 2f - 1f, -1f),
        )
        Box(Modifier.fillMaxSize().background(gradient))
        if (OpendeskTheme.dark) Box(Modifier.fillMaxSize().background(AuthSky.Night))
    }
}

/**
 * Every auth screen's frame (`AuthScene`): a painting across the top, the hero's type over its sky, and the actions on a panel
 * anchored at the bottom, in reach of a thumb. The painting always ends just under the panel, so a taller panel (a form opening)
 * draws it smaller. [decoration] fills the space between the two when there is room.
 */
@Composable
fun AuthScene(
    painting: Painting,
    modifier: Modifier = Modifier,
    decoration: (@Composable () -> Unit)? = null,
    hero: @Composable ColumnScope.() -> Unit,
    panel: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    var panelHeight by remember { mutableStateOf(0.dp) }
    BoxWithConstraints(modifier.fillMaxSize().background(OpendeskTheme.colors.surface)) {
        val wanted = maxOf(240.dp, maxHeight - panelHeight + 40.dp)
        val paintingHeight by animateOdDp(wanted, Feel.Smooth, "painting")
        PaintingView(painting, Modifier.fillMaxWidth().height(paintingHeight).align(Alignment.TopStart))
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            val minHeight = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth().heightIn(min = minHeight)) {
                    Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 24.dp), content = hero)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) { decoration?.invoke() }
                    AuthPanel(Modifier.onSizeChanged { panelHeight = with(density) { it.height.toDp() } }, panel)
                }
            }
        }
    }
}

/** The sheet the actions sit on, its top corners rounded over the painting. */
@Composable
fun AuthPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
    Box(modifier.fillMaxWidth().testTag("auth-panel").shadow(24.dp, shape, clip = false).background(OpendeskTheme.colors.surface, shape), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, top = 26.dp, bottom = 12.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
        )
    }
}

/** White type over a painting's sky (`HeroTitle`): the title tracked tight, a quieter line under it, a soft deep-blue shadow. */
@Composable
fun HeroTitle(title: String, modifier: Modifier = Modifier, subtitle: String? = null, size: Float = 30f, tag: String? = null) {
    val shadow = Shadow(AuthSky.TitleShadow, Offset(0f, with(LocalDensity.current) { 2.dp.toPx() }), with(LocalDensity.current) { 14.dp.toPx() })
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title, style = OdType.text(size, FontWeight.SemiBold, -0.028f).copy(shadow = shadow), color = OdWhite,
            modifier = Modifier.semantics { heading() }.then(if (tag != null) Modifier.testTag(tag) else Modifier),
        )
        if (subtitle != null) Text(subtitle, style = OdType.text(15.5f).copy(shadow = shadow), color = OdWhite.copy(alpha = 0.86f))
    }
}

/** A clear round button over a painting (a close, a back): 38 drawn, 48 to touch. */
@Composable
fun HeroCircleButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.defaultMinSize(48.dp, 48.dp).pressScale(source, 0.92f).tapPressed(source, onClick = onClick).semantics { contentDescription = description }.then(if (tag != null) Modifier.testTag(tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(38.dp).clearGlass(CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = OdWhite, modifier = Modifier.size(18.dp))
        }
    }
}

/** The clear glass of the iPhone's hero controls (`.glassEffect(.clear)`): a faint white pane with a fine edge, over the painting. */
fun Modifier.clearGlass(shape: androidx.compose.ui.graphics.Shape): Modifier =
    this.clip(shape).background(OdWhite.copy(alpha = 0.18f), shape).border(1.dp, OdWhite.copy(alpha = 0.32f), shape)

/** The page frame every pushed auth step shares: its painting and title above, the form below, a back circle over the sky. */
@Composable
fun AuthPage(
    title: String,
    subtitle: String? = null,
    painting: Painting = Painting.SkyFields,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AuthScene(painting, hero = {
        if (onBack != null) HeroCircleButton(Icons.AutoMirrored.Filled.ArrowBack, stringBack(), onBack, Modifier.offset((-6).dp, 0.dp), tag = "back")
        HeroTitle(title, Modifier.padding(top = 6.dp), subtitle, tag = "auth-title")
    }, panel = content)
}

@Composable
private fun stringBack() = androidx.compose.ui.res.stringResource(R.string.auth_back)
