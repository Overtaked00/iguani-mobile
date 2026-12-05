package com.nuvio.app

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.TvLook
import com.nuvio.app.features.profiles.AvatarRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.profiles.parseHexColor
import com.nuvio.app.features.profiles.profileAvatarImageUrl
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * iGuani: the Android TV app's left sidebar (MainActivity.LegacySidebarScaffold + LegacySidebarButton,
 * the layout the iGuani TV build ships) for wide windows: Mac and iPad landscape.
 *
 * Collapsed it is the TV's icon rail (72 TV dp); it opens to the TV drawer (196 TV dp) with the profile
 * at the top and labels next to the icons. A pointer hovering the rail opens it (the TV opens it when
 * focus moves left); a tap on an empty part of the rail opens it too, and a tap outside closes it.
 * A tap on an icon goes straight to that page, open or closed.
 *
 * Geometry: TV dp x [TvLook.Scale], which reproduces the 1280x720 emulator screenshots in points.
 */
internal class TvSidebarEntry(
    val key: String,
    val label: String,
    val selected: Boolean,
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val drawable: DrawableResource? = null,
)

/** Collapsed rail width: TV legacyCollapsedWidth 72 dp. */
internal val TvSidebarRailWidth: Dp = TvLook.dp(72f)

/** Open drawer width: TV legacyExpandedWidth 196 dp. */
private val TvSidebarPanelWidth: Dp = TvLook.dp(196f)

/** Rows start at the drawer's card.outer padding + the md offset the TV gives every button. */
private val ItemLeft: Dp = 33.dp
/** TV itemWidth 148 dp (open) and avatars.md 48 dp (closed). */
private val ItemWidthOpen: Dp = TvLook.dp(148f)
private val ItemWidthClosed: Dp = TvLook.dp(48f)
/** TV itemHeight 52 dp; rows shrink on short windows before they would overflow. */
private val ItemMaxHeight: Dp = TvLook.dp(52f)
private val ItemMinHeight: Dp = 44.dp
/** TV spacedBy(6.dp) between rows. */
private val ItemGap: Dp = TvLook.dp(6f)
/** TV: icon at offset x 13 dp inside the row, label from 54 dp. */
private val IconInset: Dp = TvLook.dp(13f)
private val IconSize: Dp = TvLook.dp(22f)
private val LabelStart: Dp = TvLook.dp(54f)
/** TV: the page group is centred, then pushed 44 dp down to clear the profile row. */
private val GroupOffsetY: Dp = TvLook.dp(44f)
/** TV: Spacer(30.dp) above the profile row; avatar 34 dp at an 18 dp inset, name from 60 dp. */
private val ProfileTop: Dp = TvLook.dp(42f)
private val ProfileAvatar: Dp = TvLook.dp(34f)
private val ProfileInset: Dp = TvLook.dp(18f)
private val ProfileLabelStart: Dp = TvLook.dp(60f)
/** Focused rows grow by 10% on the TV. */
private const val HighlightScale = 1.1f

private val LabelStyle = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
private val ProfileStyle = TextStyle(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)

@Composable
internal fun TvSidebar(
    entries: List<TvSidebarEntry>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onProfileClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress by animateFloatAsState(
        targetValue = if (expanded || DebugIguaniPage.sidebarExpanded) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "tv_sidebar_progress",
    )
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val latestExpanded by rememberUpdatedState(expanded)
    val latestOnExpandedChange by rememberUpdatedState(onExpandedChange)
    // A short delay so a pointer only passing over the rail does not open it.
    LaunchedEffect(hovered) {
        if (hovered) {
            delay(180)
            if (!latestExpanded) latestOnExpandedChange(true)
        } else if (latestExpanded) {
            delay(120)
            latestOnExpandedChange(false)
        }
    }
    var hoveredIndex by remember { mutableIntStateOf(-1) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(lerp(TvSidebarRailWidth, TvSidebarPanelWidth, progress))
            .background(TvLook.Background)
            .hoverable(hoverSource)
            .pointerInput(Unit) {
                detectTapGestures { if (!latestExpanded) latestOnExpandedChange(true) }
            },
    ) {
        val height = maxHeight
        val profileBottom = ProfileTop + ItemMaxHeight + 12.dp
        val count = entries.size.coerceAtLeast(1)
        val available = height - profileBottom - 16.dp
        val rowHeight = ((available - ItemGap * (count - 1)) / count).coerceIn(ItemMinHeight, ItemMaxHeight)
        val groupHeight = rowHeight * count + ItemGap * (count - 1)
        val maxTop = height - 16.dp - groupHeight
        val groupTop = ((height - groupHeight) / 2 + GroupOffsetY)
            .coerceAtMost(maxTop)
            .coerceAtLeast(minOf(profileBottom, maxTop))
        val highlightIndex = if (hoveredIndex >= 0) hoveredIndex else entries.indexOfFirst { it.selected }

        if (progress > 0.01f) {
            TvSidebarProfile(
                progress = progress,
                onClick = {
                    onExpandedChange(false)
                    onProfileClick()
                },
                modifier = Modifier.offset(x = ItemLeft - 1.dp, y = ProfileTop),
            )
        }

        entries.forEachIndexed { index, entry ->
            TvSidebarRow(
                entry = entry,
                progress = progress,
                highlighted = index == highlightIndex,
                rowHeight = rowHeight,
                onHoverChanged = { isHovered ->
                    if (isHovered) {
                        hoveredIndex = index
                    } else if (hoveredIndex == index) {
                        hoveredIndex = -1
                    }
                },
                onClick = {
                    hoveredIndex = -1
                    onExpandedChange(false)
                    entry.onClick()
                },
                modifier = Modifier.offset(x = ItemLeft, y = groupTop + (rowHeight + ItemGap) * index),
            )
        }
    }
}

@Composable
private fun TvSidebarRow(
    entry: TvSidebarEntry,
    progress: Float,
    highlighted: Boolean,
    rowHeight: Dp,
    onHoverChanged: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onHoverChanged(hovered) }
    val shape = RoundedCornerShape(50)
    val open = progress > 0.5f
    // Closed: selected icon white, others TextTertiary. Open: the focused row is white on its pill,
    // the others TextSecondary (TV LegacySidebarButton colours).
    val contentColor = when {
        open && highlighted -> TvLook.TextPrimary
        open -> TvLook.TextSecondary
        entry.selected -> TvLook.TextPrimary
        hovered -> TvLook.TextSecondary
        else -> TvLook.TextTertiary
    }
    val pillAlpha = if (highlighted) progress else 0f
    Box(
        modifier = modifier
            .width(lerp(ItemWidthClosed, ItemWidthOpen, progress))
            .height(rowHeight)
            .graphicsLayer {
                val s = if (highlighted) 1f + (HighlightScale - 1f) * progress else 1f
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(TvLook.FocusBackground.copy(alpha = TvLook.FocusBackground.alpha * pillAlpha), shape)
            .background(Color.White.copy(alpha = 0.035f * pillAlpha), shape)
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClickLabel = entry.label,
                onClick = onClick,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val iconModifier = Modifier
            .padding(start = IconInset)
            .size(IconSize)
        when {
            entry.icon != null -> Icon(
                imageVector = entry.icon,
                contentDescription = entry.label,
                tint = contentColor,
                modifier = iconModifier,
            )
            entry.drawable != null -> Icon(
                painter = painterResource(entry.drawable),
                contentDescription = entry.label,
                tint = contentColor,
                modifier = iconModifier,
            )
        }
        if (progress > 0.01f) {
            Text(
                text = entry.label,
                modifier = Modifier
                    .padding(start = LabelStart, end = 12.dp)
                    .graphicsLayer { alpha = progress },
                style = LabelStyle.copy(
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

@Composable
private fun TvSidebarProfile(
    progress: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profileState by ProfileRepository.state.collectAsStateWithLifecycle()
    val avatars by AvatarRepository.avatars.collectAsStateWithLifecycle()
    val profile = profileState.activeProfile ?: return
    val name = profile.name.takeIf { it.isNotBlank() } ?: return
    val avatarColor = remember(profile.avatarColorHex) { parseHexColor(profile.avatarColorHex) }
    val avatarItem = remember(profile.avatarId, avatars) {
        profile.avatarId?.let { id -> avatars.find { it.id == id } }
    }
    val avatarUrl = remember(profile.avatarUrl, avatarItem) { profileAvatarImageUrl(profile, avatarItem) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)

    Row(
        modifier = modifier
            .width(ItemWidthOpen)
            .height(ItemMaxHeight)
            .graphicsLayer { alpha = progress }
            .clip(shape)
            .background(if (hovered) TvLook.FocusBackground else Color.Transparent, shape)
            .hoverable(interaction)
            .clickable(
                enabled = progress > 0.5f,
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(ProfileInset))
        Box(
            modifier = Modifier
                .size(ProfileAvatar)
                .clip(CircleShape)
                .background(avatarColor),
            contentAlignment = Alignment.Center,
        ) {
            if (avatarUrl != null) {
                AsyncImage(
                    model = avatarUrl,
                    contentDescription = name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Text(
                    text = name.first().uppercase(),
                    style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                )
            }
        }
        Spacer(Modifier.width(ProfileLabelStart - ProfileInset - ProfileAvatar))
        Text(
            text = name,
            style = ProfileStyle,
            color = if (hovered) TvLook.TextPrimary else Color(0xFFC8C8C8),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
