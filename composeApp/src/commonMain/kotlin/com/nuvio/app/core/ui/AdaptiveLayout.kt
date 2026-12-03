package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * iGuani: one place for width breakpoints so phone, iPad (incl. Split View /
 * Slide Over / Stage Manager windows) and Android tablets pick layouts the same way.
 *
 * Breakpoints follow Material 3 window size classes (compact < 600dp,
 * medium 600-839dp, expanded >= 840dp). Everything below [MediumWidthBreakpoint]
 * must behave exactly like the phone UI.
 */
internal val MediumWidthBreakpoint: Dp = 600.dp
internal val ExpandedWidthBreakpoint: Dp = 840.dp

internal enum class NuvioWidthClass { Compact, Medium, Expanded }

internal fun widthClassFor(width: Dp): NuvioWidthClass =
    when {
        width >= ExpandedWidthBreakpoint -> NuvioWidthClass.Expanded
        width >= MediumWidthBreakpoint -> NuvioWidthClass.Medium
        else -> NuvioWidthClass.Compact
    }

/**
 * Width of the window (or the Compose host view on iOS) this composition lives in.
 * Returns 0.dp before the first layout pass, which maps to [NuvioWidthClass.Compact].
 */
@Composable
internal fun currentWindowWidth(): Dp {
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    return with(LocalDensity.current) { containerWidthPx.toDp() }
}

/**
 * Column count for poster grids (Library, Search, Catalog, Folder).
 * Compact keeps the phone's 3 columns; medium widths (iPad portrait, 2/3 Split View)
 * get 4 instead of 3 oversized posters; wider windows unchanged from upstream.
 */
internal fun adaptivePosterGridColumns(width: Dp): Int =
    when {
        width >= 1400.dp -> 7
        width >= 1200.dp -> 6
        width >= 1000.dp -> 5
        width >= ExpandedWidthBreakpoint -> 4
        width >= MediumWidthBreakpoint -> 4
        else -> 3
    }

/**
 * Scale for shelf posters / landscape cards. The user-chosen poster width (default
 * 126dp) is tuned for phones; on a 13" iPad it reads as thumbnails. Compact = 1.0
 * so phones are pixel-identical.
 */
internal fun adaptivePosterScale(width: Dp): Float =
    when (widthClassFor(width)) {
        NuvioWidthClass.Compact -> 1f
        NuvioWidthClass.Medium -> 1.12f
        NuvioWidthClass.Expanded -> if (width >= 1200.dp) 1.3f else 1.22f
    }
