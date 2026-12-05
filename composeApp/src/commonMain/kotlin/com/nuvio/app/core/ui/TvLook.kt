package com.nuvio.app.core.ui

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * iGuani: the Android TV app's look (nuvio-arc, branch iguani-arc), for wide windows on
 * Mac (PlayCover) and iPad landscape. Phone layouts never read these.
 *
 * Values come from the TV code (ui/theme, MainActivity LegacySidebarScaffold, ModernHomeHero,
 * detail HeroSection) and from emulator screenshots at 1280x720. The TV lays out at 960x540 dp,
 * so one TV dp is 1.333 screenshot px; a ~1280x800 pt Mac window shows the same proportions
 * when the TV dp values are multiplied by [TvLook.Scale] (= the screenshot px used as pt).
 */
internal object TvLook {
    /** TV dp -> wide-window dp. */
    const val Scale: Float = 1.333f

    // TV "Glass" palette (the TV's default theme; sampled #080A0C on every screen).
    val Background = Color(0xFF080A0C)
    val BackgroundElevated = Color(0xFF1A1A1A)
    val BackgroundCard = Color(0xFF222222)
    val Surface = Color(0xFF14181C)
    val Secondary = Color(0xFFD5DDE3)
    val SecondaryVariant = Color(0xFFB6C0C8)
    val OnSecondary = Color(0xFF111111)
    val FocusRing = Color(0xFFF3F6F8)
    /** 0x183B4248 over [Background]: the pill behind the focused sidebar row. */
    val FocusBackground = Color(0x183B4248)
    val TextPrimary = Color.White
    /** Sampled #C2C2C2 (sidebar labels, hero meta, credits). */
    val TextSecondary = Color(0xFFC2C2C2)
    /** Sampled #878787 (collapsed rail icons). */
    val TextTertiary = Color(0xFF878787)
    val Border = Color(0xFF333333)
    val ProfileBlue = Color(0xFF1E88E5)

    /** Windows at least this wide get the TV look (Mac window, iPad landscape). */
    val MinWidth: Dp = ExpandedWidthBreakpoint

    fun dp(tvDp: Float): Dp = (tvDp * Scale).dp
}

/** Same palette shape as the TV's ThemeColors.Glass, for [NuvioTheme]'s palette override. */
internal val TvGlassPalette = ThemeColorPalette(
    secondary = TvLook.Secondary,
    secondaryVariant = TvLook.SecondaryVariant,
    accentGradient = listOf(TvLook.Secondary),
    nativeAccentHex = "#D5DDE3",
    onSecondary = TvLook.OnSecondary,
    onSecondaryVariant = TvLook.OnSecondary,
    focusRing = TvLook.FocusRing,
    focusBackground = Color(0xFF0D0F12),
    background = TvLook.Background,
    backgroundElevated = TvLook.BackgroundElevated,
    backgroundCard = TvLook.BackgroundCard,
)

internal fun isTvLookWidth(width: Dp): Boolean = width >= TvLook.MinWidth

/**
 * True inside the main tabs while the TV sidebar is shown (window >= [TvLook.MinWidth]). Tab
 * screens read this rather than their own width, which is the window minus the 96 pt rail.
 */
internal val LocalTvSidebarActive = compositionLocalOf { false }

/** True when this window should use the TV look. */
@Composable
internal fun rememberTvLook(): Boolean = isTvLookWidth(currentWindowWidth())

/**
 * The TV focus treatment for pointer hover: a white outline drawn on the card's edge and
 * a small lift, like androidx.tv Card's focused border + focusedScale.
 */
internal fun Modifier.tvFocusOutline(
    focused: Boolean,
    shape: Shape,
    width: Dp = 3.dp,
    scale: Float = 1.04f,
): Modifier = this
    .graphicsLayer {
        val s = if (focused) scale else 1f
        scaleX = s
        scaleY = s
    }
    .then(if (focused) Modifier.border(width, TvLook.FocusRing, shape) else Modifier)

/**
 * The TV draws everything at a fixed share of the screen: a 1280x720 screenshot is 720 units tall
 * and the first poster row is ~31% of that. A 13" iPad in landscape is 1376 x 1032 pt, so with the
 * TV sizes in points the posters read ~22% of the height. On wide windows the whole UI is
 * scaled up until the window is 720 units tall (or 960 units wide, whichever comes first), so
 * hero, rows, sidebar and text keep the TV's proportions. Never scales down; capped at 1.6x.
 */
internal fun tvLookDensityScale(widthDp: Float, heightDp: Float): Float {
    if (widthDp <= 0f || heightDp <= 0f) return 1f
    return minOf(heightDp / 720f, widthDp / 960f).coerceIn(1f, 1.6f)
}

/**
 * The platform's own density (1 dp = 1 pt on iOS), before [ProvideTvLookDensity] scaled it.
 * Native views (UIKit interop: the MPV player surface) are laid out in real points, so any
 * px <-> pt conversion for them must use this, never the scaled [LocalDensity].
 */
internal val LocalUnscaledDensity = compositionLocalOf<Density?> { null }

/** Lays [content] out at the platform's real density (no TV-look scaling): the video player. */
@Composable
internal fun WithoutTvLookDensity(content: @Composable () -> Unit) {
    val base = LocalUnscaledDensity.current
    if (base == null || base == LocalDensity.current) {
        content()
        return
    }
    CompositionLocalProvider(LocalDensity provides base) { content() }
}

@Composable
internal fun ProvideTvLookDensity(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val size = LocalWindowInfo.current.containerSize
    val widthDp = size.width / density.density
    val heightDp = size.height / density.density
    val scale = if (isTvLookWidth(widthDp.dp)) tvLookDensityScale(widthDp, heightDp) else 1f
    if (scale == 1f) {
        CompositionLocalProvider(LocalUnscaledDensity provides density) { content() }
        return
    }
    val scaled = remember(density.density, density.fontScale, scale) {
        Density(density.density * scale, density.fontScale)
    }
    CompositionLocalProvider(
        LocalUnscaledDensity provides density,
        LocalDensity provides scaled,
    ) { content() }
}
