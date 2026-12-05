package com.nuvio.app.features.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.foundation.lazy.LazyListScope
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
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

/**
 * The TV's settings menu (nuvio-arc SettingsCatalog / settingsSectionSpec), in its order, with its
 * labels, icons and right-pane title + subtitle, mapped onto the phone's settings pages. [page] is
 * null for entries drawn by the TV look itself (Search, Profiles). Notifications is phone-only and
 * sits in the system group.
 */
internal enum class TvSettingsCategory(
    val group: Int,
    val label: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val page: SettingsPage?,
) {
    Search(0, "Search", Icons.Default.Search, "Search settings", "Find any setting by its name or what it does.", null),
    Account(1, "Account", Icons.Default.Person, "Account", "Account and sync status", SettingsPage.Account),
    Profiles(1, "Profiles", Icons.Default.People, "Profiles", "Manage user profiles for this account", null),
    Appearance(2, "Appearance", Icons.Default.Palette, "Appearance", "Choose your color theme, font and language", SettingsPage.Appearance),
    Layout(2, "Layout", Icons.Default.GridView, "Layout settings", "Adjust home layout, content visibility, and poster behavior", SettingsPage.Layout),
    ContentDiscovery(3, "Content & discovery", Icons.Default.Explore, "Content & discovery", "Add-ons, plugins, catalogs, and discovery sources", SettingsPage.ContentDiscovery),
    Playback(3, "Playback", Icons.Rounded.PlayArrow, "Playback settings", "Configure video playback and subtitle options", SettingsPage.Playback),
    Integrations(4, "Integrations", Icons.Default.Link, "Integrations", "Manage available integrations", SettingsPage.Integrations),
    Tracking(4, "Tracking", Icons.Default.Sync, "Tracking", "Connect tracking providers and choose which one powers your Library and Continue watching.", SettingsPage.TraktAuthentication),
    Advanced(5, "Advanced", Icons.Default.Build, "Advanced", "Network, startup and diagnostics", SettingsPage.Advanced),
    Notifications(5, "Notifications", Icons.Default.Notifications, "Notifications", "New episode alerts", SettingsPage.Notifications),
    About(5, "About", Icons.Default.Info, "About", "App information, updates, and legal links", SettingsPage.About);

    companion object {
        /** The menu entry a page belongs to (walks up to the page the entry opens). */
        fun forPage(page: SettingsPage): TvSettingsCategory? {
            var current: SettingsPage? = page
            while (current != null) {
                entries.firstOrNull { it.page == current }?.let { return it }
                current = current.parentPage
            }
            return null
        }
    }
}

/** Thin divider the TV draws between menu groups (inset, #2E2E2E). */
@Composable
internal fun TvSettingsMenuDivider() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height(1.dp)
            .background(Color(0xFF3A3A3A)),
    )
}

/**
 * TV right-pane header: title (headlineMedium SemiBold) over a grey subtitle; on deeper pages a
 * back chevron and the page title only.
 */
@Composable
internal fun TvSettingsPaneHeader(
    title: String,
    subtitle: String?,
    showBack: Boolean,
    onBack: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        if (showBack) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF2A2A2A))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = null,
                    tint = TvLook.TextPrimary,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = title,
                style = TextStyle(fontSize = 33.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold),
                color = TvLook.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyle(fontSize = 19.sp, lineHeight = 25.sp),
                    color = TvLook.TextSecondary,
                )
            }
        }
    }
}

/** TV "Profiles" pane: the phone's profile switcher and watch party rows in one card. */
internal fun LazyListScope.tvProfilesContent(
    onSwitchProfileClick: (() -> Unit)?,
    onWatchPartyClick: (() -> Unit)?,
) {
    item(key = "tv_profiles") {
        SettingsGroup(isTablet = true) {
            if (onSwitchProfileClick != null) {
                SettingsNavigationRow(
                    title = stringResource(Res.string.compose_settings_root_switch_profile_title),
                    description = stringResource(Res.string.compose_settings_root_switch_profile_description),
                    icon = Icons.Default.People,
                    isTablet = true,
                    onClick = onSwitchProfileClick,
                )
            }
            if (onWatchPartyClick != null) {
                if (onSwitchProfileClick != null) SettingsGroupDivider(isTablet = true)
                SettingsNavigationRow(
                    title = stringResource(Res.string.party_title),
                    description = stringResource(Res.string.party_settings_description),
                    icon = Icons.Rounded.Groups,
                    isTablet = true,
                    onClick = onWatchPartyClick,
                )
            }
        }
    }
}
