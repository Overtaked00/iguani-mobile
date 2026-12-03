package com.nuvio.app.core.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource

/** Width of the rail itself, not counting the leading safe-area inset it sits in. */
internal val NuvioNavigationRailWidth: Dp = 72.dp

/**
 * iGuani: leading vertical navigation rail for short, wide windows (phone landscape).
 * A bottom bar there covers a big share of a ~390pt-tall screen and sits over the
 * rows; a rail uses the otherwise empty notch side instead (Material 3 guidance:
 * navigation rail for medium/expanded or compact-height windows).
 *
 * The rail pads itself by the leading safe-area inset (notch / Dynamic Island), so the
 * content placed after it in a Row never sits under the bar.
 */
@Composable
internal fun NuvioNavigationRail(
    items: List<FloatingNavigationItem>,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = modifier
            .fillMaxHeight()
            .background(tokens.colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)),
    ) {
        Column(
            modifier = Modifier
                .width(NuvioNavigationRailWidth)
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items.forEach { item -> NuvioNavigationRailItem(item) }
        }
        VerticalDivider(
            thickness = NuvioTokens.Space.hairline,
            color = tokens.colors.borderDefault,
        )
    }
}

@Composable
private fun NuvioNavigationRailItem(item: FloatingNavigationItem) {
    val tokens = MaterialTheme.nuvio
    val palette = MaterialTheme.themePalette
    val iconColor by animateColorAsState(
        targetValue = if (item.selected) tokens.colors.accent else tokens.colors.textMuted,
        label = "rail_nav_icon_color",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NuvioTokens.Space.s4)
            .clip(tokens.components.navItemShape)
            .selectable(
                selected = item.selected,
                enabled = true,
                role = Role.Tab,
                onClick = item.onClick,
            )
            .padding(vertical = NuvioTokens.Space.s8),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val iconModifier = Modifier
            .size(tokens.components.navIconSize)
            .then(if (item.selected) Modifier.gradientMask(palette.accentBrush()) else Modifier)
        val iconTint = if (item.selected) Color.White else iconColor
        when {
            item.content != null -> Box(contentAlignment = Alignment.Center) { item.content.invoke(item.onClick) }
            item.icon != null -> Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = iconTint,
                modifier = iconModifier,
            )
            item.drawable != null -> Icon(
                painter = painterResource(item.drawable),
                contentDescription = null,
                tint = iconTint,
                modifier = iconModifier,
            )
        }
        Spacer(modifier = Modifier.height(NuvioTokens.Space.s4))
        Text(
            text = item.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = NuvioTokens.Type.labelXs,
                lineHeight = NuvioTokens.LineHeight.labelXs,
                fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = iconColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
