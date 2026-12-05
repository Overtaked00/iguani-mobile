package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalNuvioThemeTokens
import com.nuvio.app.core.ui.TvLook
import com.nuvio.app.core.ui.nuvio

/** iGuani: TV settings panel geometry (the 1280x720 screenshot in points). */
internal object TvSettingsLook {
    /** Outer rounded panel: #1A1A1A, ~37 pt corners, a hairline border. */
    val PanelColor = TvLook.BackgroundElevated
    val PanelBorder = Color(0xFF2C2C2C)
    val PanelShape = RoundedCornerShape(37.dp)
    /** The content cards inside the right pane (#222222 on the TV). */
    val CardColor = TvLook.BackgroundCard
    val CategoryColumnWidth = 320.dp
}

/**
 * TV settings category pill (left column of the TV's two-pane settings): page-coloured full-round
 * pill, icon, label, chevron; the selected one is lighter with the white 2 TV dp focus ring.
 */
@Composable
internal fun TvSettingsCategoryPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)
    val highlighted = selected || hovered
    val container = if (highlighted) Color(0xFF1E1E1F) else TvLook.Background
    val content = if (highlighted) TvLook.TextPrimary else Color(0xFFC0C0C0)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(TvLook.dp(56f))
            .clip(shape)
            .background(container, shape)
            .then(if (selected) Modifier.border(TvLook.dp(2f), TvLook.FocusRing, shape) else Modifier)
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 26.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            style = TextStyle(
                fontSize = 22.sp,
                lineHeight = 28.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * Inside the TV panel (#1A1A1A) the settings cards must read as the TV's #222222 cards; the app's
 * surface token is #1A1A1A too, so the right pane gets the TV card colour as its surface.
 */
@Composable
internal fun TvSettingsPaneTokens(enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    val base = MaterialTheme.nuvio
    val tokens = remember(base) {
        base.copy(
            colors = base.colors.copy(
                surface = TvSettingsLook.CardColor,
                surfaceElevated = TvSettingsLook.CardColor,
                borderSubtle = Color(0xFF2E2E2E),
            ),
        )
    }
    CompositionLocalProvider(LocalNuvioThemeTokens provides tokens) {
        content()
    }
}
