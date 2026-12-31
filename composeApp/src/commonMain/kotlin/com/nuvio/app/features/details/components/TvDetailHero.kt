package com.nuvio.app.features.details.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.TvLook
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.tmdb.rememberTheaterOnly
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.detail_logo_content_description
import nuvio.composeapp.generated.resources.details_director
import nuvio.composeapp.generated.resources.details_writer
import nuvio.composeapp.generated.resources.hero_mark_unwatched
import nuvio.composeapp.generated.resources.hero_mark_watched
import nuvio.composeapp.generated.resources.in_theaters
import nuvio.composeapp.generated.resources.playback_unavailable
import org.jetbrains.compose.resources.stringResource

/*
 * iGuani: the Android TV details hero (ui/screens/detail/HeroSection.kt + MetaDetailsScreen backdrop)
 * for wide windows. The hero fills the window; from the bottom up: runtime / country line, genre /
 * date / IMDb line, description (60% wide, 8 lines), the director line, the action row (Play pill,
 * then 48 TV dp circles: library, watched, trailer, shuffle) and the title logo (100 TV dp slot,
 * 40% wide). The backdrop is full-bleed with the TV's left fade (78% of the width) and bottom fade
 * (from 38% of the height). Sizes are TV dp x TvLook.Scale.
 */

private val TvDetailStartInset: Dp = TvLook.dp(48f)
private val TvLabelLarge = TextStyle(fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.1.sp)
private val TvLabelMedium = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp)
private val TvBodyMedium = TextStyle(fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.25.sp)
private val TvDisplayMedium = TextStyle(fontSize = 48.sp, lineHeight = 58.sp, fontWeight = FontWeight.Bold)

@Composable
internal fun TvDetailBackdrop(
    meta: MetaDetails,
    scrollOffsetPx: () -> Float,
    heroHeightPx: () -> Int,
    heroTrailerSourceUrl: String?,
    heroTrailerSourceAudioUrl: String?,
    heroTrailerReady: Boolean,
    heroTrailerPlayWhenReady: () -> Boolean,
    heroTrailerMuted: Boolean,
    onBackdropLoaded: (Painter, ImageBitmap?) -> Unit,
    onHeroTrailerReady: () -> Unit,
    onHeroTrailerFinished: () -> Unit,
) {
    val background = TvLook.Background
    val trailerAlpha by animateFloatAsState(
        targetValue = if (heroTrailerReady) 1f else 0f,
        animationSpec = tween(durationMillis = 600),
        label = "tv_detail_trailer_alpha",
    )
    // TV: the scrims dim while a trailer plays so the picture shows.
    val scrimAlpha by animateFloatAsState(
        targetValue = if (heroTrailerReady) 0.45f else 1f,
        animationSpec = tween(durationMillis = 600),
        label = "tv_detail_scrim_alpha",
    )
    val scrollProgress = {
        val heroHeight = heroHeightPx()
        if (heroHeight <= 0) 0f else (scrollOffsetPx() / (heroHeight * 0.75f)).coerceIn(0f, 1f)
    }

    Box(modifier = Modifier.fillMaxSize().background(background)) {
        val imageUrl = meta.background ?: meta.poster
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = meta.name,
                modifier = Modifier.fillMaxSize(),
                alignment = BiasAlignment(0f, -0.4f),
                contentScale = ContentScale.Crop,
                onSuccess = { state ->
                    onBackdropLoaded(state.painter, loadedBackdropImageBitmap(state.result))
                },
            )
        }
        if (heroTrailerSourceUrl != null) {
            HeroTrailerPlayerSurface(
                sourceUrl = heroTrailerSourceUrl,
                sourceAudioUrl = heroTrailerSourceAudioUrl,
                playWhenReady = heroTrailerPlayWhenReady(),
                muted = heroTrailerMuted,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = trailerAlpha },
                onReady = onHeroTrailerReady,
                onEnded = onHeroTrailerFinished,
                onError = onHeroTrailerFinished,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrimAlpha }
                .drawWithCache {
                    val stops = floatArrayOf(0f, 0.10f, 0.22f, 0.36f, 0.52f, 0.66f, 0.78f, 0.90f, 1f)
                    val leftAlphas = floatArrayOf(1f, 0.95f, 0.84f, 0.70f, 0.52f, 0.34f, 0.18f, 0.07f, 0f)
                    val bottomAlphas = floatArrayOf(0f, 0.05f, 0.18f, 0.38f, 0.60f, 0.78f, 0.91f, 0.97f, 1f)
                    val fadeWidth = size.width * 0.78f
                    val left = Brush.horizontalGradient(
                        *Array(stops.size) { i -> stops[i] to background.copy(alpha = leftAlphas[i]) },
                        startX = 0f,
                        endX = fadeWidth,
                    )
                    val bottomStart = size.height * 0.38f
                    val bottom = Brush.verticalGradient(
                        *Array(stops.size) { i -> stops[i] to background.copy(alpha = bottomAlphas[i]) },
                        startY = bottomStart,
                        endY = size.height,
                    )
                    onDrawBehind {
                        drawRect(left, size = Size(fadeWidth, size.height))
                        drawRect(bottom, topLeft = Offset(0f, bottomStart), size = Size(size.width, size.height - bottomStart))
                    }
                },
        )
        // Scrolling into the sections fades the picture to the page colour.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = scrollProgress() * 0.9f }
                .background(background),
        )
    }
}

@Composable
internal fun TvDetailHero(
    meta: MetaDetails,
    heroHeight: Dp,
    showOverview: Boolean,
    showImdbRating: Boolean,
    showActions: Boolean,
    playLabel: String,
    playEnabled: Boolean,
    isSaved: Boolean,
    isWatched: Boolean,
    shuffleEnabled: Boolean,
    onPlayClick: () -> Unit,
    onPlayLongClick: (() -> Unit)?,
    onSaveClick: () -> Unit,
    onSaveLongClick: (() -> Unit)?,
    onWatchedClick: () -> Unit,
    onTrailerClick: (() -> Unit)?,
    onShuffleClick: (() -> Unit)?,
    heroTrailerSourceUrl: String?,
    heroTrailerReady: Boolean,
    heroTrailerMuted: Boolean,
    onHeroTrailerMuteToggle: () -> Unit,
    onHeightChanged: (Int) -> Unit,
) {
    var logoFailed by remember(meta.id, meta.logo) { mutableStateOf(false) }
    val logoUrl = meta.logo?.takeIf { it.isNotBlank() && !logoFailed }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = heroHeight)
            .onSizeChanged { onHeightChanged(it.height) },
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = TvDetailStartInset, end = TvLook.dp(48f), bottom = TvLook.dp(16f)),
        ) {
            Box(
                modifier = Modifier
                    .height(TvLook.dp(100f))
                    .fillMaxWidth(0.4f)
                    .padding(bottom = TvLook.dp(16f)),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (logoUrl != null) {
                    AsyncImage(
                        model = logoUrl,
                        contentDescription = stringResource(Res.string.detail_logo_content_description, meta.name),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart,
                        onError = { logoFailed = true },
                    )
                } else {
                    Text(
                        text = meta.name,
                        style = TvDisplayMedium,
                        color = TvLook.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (showActions) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(TvLook.dp(12f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvPlayButton(
                        label = if (playEnabled) playLabel else stringResource(Res.string.playback_unavailable),
                        enabled = playEnabled,
                        onClick = onPlayClick,
                        onLongClick = onPlayLongClick,
                    )
                    TvCircleAction(
                        icon = if (isSaved) Icons.Filled.Check else Icons.Filled.Add,
                        contentDescription = null,
                        onClick = onSaveClick,
                        onLongClick = onSaveLongClick,
                    )
                    TvCircleAction(
                        icon = if (isWatched) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        contentDescription = stringResource(
                            if (isWatched) Res.string.hero_mark_unwatched else Res.string.hero_mark_watched,
                        ),
                        selected = isWatched,
                        onClick = onWatchedClick,
                    )
                    if (onTrailerClick != null) {
                        TvCircleAction(
                            icon = Icons.Filled.SmartDisplay,
                            contentDescription = null,
                            onClick = onTrailerClick,
                        )
                    }
                    if (onShuffleClick != null) {
                        TvCircleAction(
                            icon = if (shuffleEnabled) Icons.Filled.Stop else Icons.Filled.Shuffle,
                            contentDescription = null,
                            onClick = onShuffleClick,
                        )
                    }
                }
                Spacer(Modifier.height(TvLook.dp(16f)))
            }

            if (showOverview) {
                val credit = when {
                    meta.director.isNotEmpty() -> stringResource(Res.string.details_director) to meta.director
                    meta.writer.isNotEmpty() -> stringResource(Res.string.details_writer) to meta.writer
                    else -> null
                }
                credit?.let { (label, names) ->
                    Text(
                        text = "$label: ${names.joinToString(", ")}",
                        style = TvLabelLarge,
                        color = TvLook.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(0.6f),
                    )
                    Spacer(Modifier.height(TvLook.dp(12f)))
                }
                meta.description?.takeIf { it.isNotBlank() }?.let { description ->
                    Text(
                        text = description,
                        style = TvBodyMedium,
                        color = TvLook.TextPrimary,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth(0.6f)
                            .padding(bottom = TvLook.dp(12f)),
                    )
                }
            }

            TvDetailMetaInfo(meta = meta, showImdbRating = showImdbRating)
        }

        if (heroTrailerSourceUrl != null && heroTrailerReady) {
            TvCircleAction(
                icon = if (heroTrailerMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                contentDescription = null,
                onClick = onHeroTrailerMuteToggle,
                size = 44.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(
                        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 16.dp,
                        end = TvLook.dp(48f),
                    ),
            )
        }
    }
}

/** TV MetaInfoRow: genres • date • IMDb, then runtime • country • language (with age / status badges). */
@Composable
private fun TvDetailMetaInfo(meta: MetaDetails, showImdbRating: Boolean) {
    val genres = meta.genres.take(3).joinToString(" • ")
    val date = meta.releaseInfo?.takeIf { it.isNotBlank() }?.let(::formatReleaseDateForDisplay)
    val imdb = meta.imdbRating?.trim()
        ?.takeIf { showImdbRating }
        ?.toDoubleOrNull()
        ?.takeIf { it > 0.0 }
        ?.let(::formatOneDecimal)
    val primary = listOfNotNull(genres.takeIf { it.isNotBlank() }, date)
    val secondary = listOfNotNull(
        formatRuntimeForDisplay(meta.runtime)?.takeIf { it.isNotBlank() },
        meta.country?.trim()?.takeIf { it.isNotBlank() },
        meta.language?.trim()?.takeIf { it.isNotBlank() }?.uppercase(),
    )
    val ageRating = meta.ageRating?.trim()?.takeIf { it.isNotBlank() }
    val inTheaters = stringResource(Res.string.in_theaters).takeIf { rememberTheaterOnly(meta) == true }
    val status = (inTheaters ?: meta.status?.trim()?.takeIf { it.isNotBlank() })?.uppercase()

    Column(verticalArrangement = Arrangement.spacedBy(TvLook.dp(8f))) {
        if (primary.isNotEmpty() || imdb != null) {
            Row(
                modifier = if (imdb != null) Modifier.height(TvLook.dp(30f)) else Modifier,
                horizontalArrangement = Arrangement.spacedBy(TvLook.dp(12f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                primary.forEachIndexed { index, value ->
                    if (index > 0) TvMetaDivider()
                    Text(
                        text = value,
                        style = TvLabelLarge,
                        color = TvLook.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (imdb != null) {
                    if (primary.isNotEmpty()) TvMetaDivider()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TvLook.dp(4f)),
                    ) {
                        ImdbRatingSourceLabel(storeTextStyle = TvLabelLarge)
                        Text(text = imdb, style = TvLabelLarge, color = TvLook.TextSecondary, maxLines = 1)
                    }
                }
            }
        }
        if (secondary.isNotEmpty() || ageRating != null || status != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(TvLook.dp(12f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOfNotNull(ageRating, status).forEach { badge ->
                    Text(
                        text = badge,
                        style = TvLabelMedium,
                        color = TvLook.TextPrimary,
                        maxLines = 1,
                        modifier = Modifier
                            .border(1.dp, TvLook.TextPrimary.copy(alpha = 0.55f), RoundedCornerShape(TvLook.dp(6f)))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                if ((ageRating != null || status != null) && secondary.isNotEmpty()) TvMetaDivider()
                secondary.forEachIndexed { index, value ->
                    if (index > 0) TvMetaDivider()
                    Text(text = value, style = TvLabelMedium, color = TvLook.TextPrimary, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun TvMetaDivider() {
    Text(text = "•", style = TvLabelLarge, color = TvLook.TextTertiary)
}

/**
 * TV PlayButton (non-V2): a full-round pill in the accent colour with dark text; hover adds the
 * TV focus ring. Disabled it is the dim glass pill of the "Playback unavailable" screenshot.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvPlayButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)
    val container = if (enabled) TvLook.Secondary else Color.White.copy(alpha = 0.06f)
    val content = if (enabled) TvLook.OnSecondary else TvLook.TextPrimary.copy(alpha = 0.45f)
    Row(
        modifier = Modifier
            .height(TvLook.dp(46f))
            .graphicsLayer {
                val s = if (hovered && enabled) 1.05f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(container, shape)
            .then(
                when {
                    hovered && enabled -> Modifier.border(TvLook.dp(2f), TvLook.FocusRing, shape)
                    !enabled -> Modifier.border(1.dp, Color.White.copy(alpha = 0.16f), shape)
                    else -> Modifier
                },
            )
            .hoverable(interaction, enabled = enabled)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(PaddingValues(horizontal = TvLook.dp(24f))),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TvLook.dp(8f)),
    ) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(TvLook.dp(20f)),
        )
        Text(
            text = label,
            style = TvLabelLarge,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** TV ActionIconButton: a 48 TV dp circle in BackgroundCard; hover = accent fill + focus ring. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvCircleAction(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    size: Dp = TvLook.dp(48f),
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val container = when {
        hovered -> TvLook.Secondary
        selected -> TvLook.Secondary
        else -> TvLook.BackgroundCard
    }
    val content = if (hovered || selected) TvLook.OnSecondary else TvLook.TextPrimary
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val s = if (hovered) 1.08f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(container, CircleShape)
            .then(if (hovered) Modifier.border(TvLook.dp(2f), TvLook.FocusRing, CircleShape) else Modifier)
            .hoverable(interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = content,
            modifier = Modifier.size(size * 0.5f),
        )
    }
}
