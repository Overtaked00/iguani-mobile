package com.nuvio.app.features.home.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.TvLook
import com.nuvio.app.core.ui.tvFocusOutline
import com.nuvio.app.features.details.components.ImdbRatingSourceLabel
import com.nuvio.app.features.details.components.formatOneDecimal
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.HomeHeroMeta
import com.nuvio.app.features.home.withHeroMeta
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.home.cleanDisplayTitle
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watching.application.WatchingState
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.media_movie
import nuvio.composeapp.generated.resources.media_series
import org.jetbrains.compose.resources.stringResource

/*
 * iGuani: Home in the Android TV app's look (ModernHomeHero + ModernHomeRows) for wide windows.
 * Sizes are TV dp x TvLook.Scale, i.e. the 1280x720 emulator screenshot in points:
 * backdrop 55% of the screen tall with the TV's left + bottom scrims, logo box 133 x <=293,
 * meta line 16 sp, 4-line description 18 sp, rows of 153 x 228 posters 16 apart with a white
 * focus outline. On the TV the hero shows the focused poster; here the hovered one, else the
 * hero items rotating every 8 s like the phone hero.
 */

/** Backdrop height as a share of the window (TV: backdrop ends ~395 of 720 px). */
internal const val TvHeroBackdropFraction = 0.5375f
/** The first row's title sits on the bottom of the backdrop (TV: title 358, posters 390 of 720). */
internal val TvHeroBackdropOverlap: Dp = 52.dp
/** TV rows start 48 dp (64 px) right of the rail; the screenshot shows 45 px. */
internal val TvHomeSectionPadding: Dp = 45.dp

private const val TV_HERO_ROTATE_MS = 8_000L

private val TvMetaStyle = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp)
private val TvDescriptionStyle = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.25.sp)
private val TvTitleStyle = TextStyle(fontSize = 37.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold)
private val TvRowTitleStyle = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)

/**
 * The TV hero. [height] is the hero slot in the list; the backdrop is drawn [TvHeroBackdropOverlap]
 * taller so the first row's title sits on its fade, like the TV.
 */
@Composable
internal fun TvHomeHero(
    items: List<MetaPreview>,
    focusedItem: MetaPreview?,
    height: Dp,
    horizontalPadding: Dp,
    showImdbRating: Boolean,
    onItemClick: ((MetaPreview) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var rotateIndex by remember(items.size) { mutableIntStateOf(0) }
    ScreenActivityEffect(items.size, focusedItem == null, rotateIndex) { active ->
        if (!active || focusedItem != null || items.size <= 1) return@ScreenActivityEffect
        delay(TV_HERO_ROTATE_MS)
        rotateIndex = (rotateIndex + 1) % items.size
    }
    val baseItem = focusedItem ?: items.getOrNull(rotateIndex % items.size.coerceAtLeast(1)) ?: return
    // TV hero meta comes from the full metadata (runtime, IMDb rating, logo) of the focused title.
    val heroDetails by produceState<MetaDetails?>(null, baseItem.stableKey()) {
        value = try {
            MetaDetailsRepository.fetch(type = baseItem.type, id = baseItem.id)
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            null
        }
    }
    val item = remember(baseItem, heroDetails) {
        heroDetails?.let { baseItem.withHeroMeta(HomeHeroMeta(details = it)) } ?: baseItem
    }
    val latestOnClick by rememberUpdatedState(onItemClick)
    val background = TvLook.Background

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = onItemClick != null,
            ) { latestOnClick?.invoke(item) },
    ) {
        // Backdrop, drawn past the bottom of the slot (the next list item paints over the overflow).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .layout { measurable, constraints ->
                    val full = height.roundToPx() + TvHeroBackdropOverlap.roundToPx()
                    val placeable = measurable.measure(
                        Constraints.fixed(constraints.maxWidth, full),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
                },
        ) {
            Crossfade(
                targetState = item.banner ?: item.poster,
                modifier = Modifier.fillMaxSize(),
                animationSpec = tween(350),
                label = "tv_hero_backdrop",
            ) { url ->
                if (url != null) {
                    AsyncImage(
                        model = url,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(0f, -0.35f),
                    )
                }
            }
            // TV ModernHeroGradientLayer (not full-screen): left fade over 58% of the width and a
            // bottom strip from 82% of the height down to the page colour.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val fadeEnd = size.width * 0.58f
                        val horizontal = Brush.horizontalGradient(
                            0f to background.copy(alpha = 0.88f),
                            0.30f to background.copy(alpha = 0.62f),
                            0.62f to background.copy(alpha = 0.25f),
                            1f to Color.Transparent,
                            startX = 0f,
                            endX = fadeEnd,
                        )
                        val stripTop = size.height * 0.82f
                        val vertical = Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.40f to background.copy(alpha = 0.25f),
                            0.75f to background.copy(alpha = 0.65f),
                            1f to background,
                            startY = stripTop,
                            endY = size.height,
                        )
                        // A soft top shade keeps the status bar readable on bright pictures.
                        val top = Brush.verticalGradient(
                            0f to background.copy(alpha = 0.35f),
                            1f to Color.Transparent,
                            startY = 0f,
                            endY = size.height * 0.18f,
                        )
                        onDrawBehind {
                            drawRect(horizontal, size = Size(fadeEnd, size.height))
                            drawRect(vertical, topLeft = Offset(0f, stripTop), size = Size(size.width, size.height - stripTop))
                            drawRect(top, size = Size(size.width, size.height * 0.18f))
                        }
                    },
            )
        }

        TvHeroContent(
            item = item,
            showImdbRating = showImdbRating,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = horizontalPadding, end = horizontalPadding, bottom = 18.dp),
        )
    }
}

@Composable
private fun TvHeroContent(
    item: MetaPreview,
    showImdbRating: Boolean,
    modifier: Modifier = Modifier,
) {
    var logoFailed by remember(item.id, item.logo) { mutableStateOf(false) }
    val logoUrl = item.logo?.takeIf { it.isNotBlank() && !logoFailed }
    Column(
        modifier = modifier.widthIn(max = 480.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // TV: a 100 dp slot, logo at most 220 dp wide, start-aligned; the title text if no logo.
        Box(
            modifier = Modifier
                .height(TvLook.dp(100f))
                .fillMaxWidth(),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (logoUrl != null) {
                AsyncImage(
                    model = logoUrl,
                    contentDescription = item.name,
                    modifier = Modifier
                        .widthIn(max = TvLook.dp(220f))
                        .fillMaxHeight(),
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    onError = { logoFailed = true },
                )
            } else {
                Text(
                    text = remember(item.name) { cleanDisplayTitle(item.name) },
                    style = TvTitleStyle,
                    color = TvLook.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        TvHeroMetaLine(item = item, showImdbRating = showImdbRating)
        item.description?.takeIf { it.isNotBlank() }?.let { description ->
            Text(
                text = description,
                style = TvDescriptionStyle,
                color = TvLook.TextPrimary,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** TV meta line: "Movie • Genre  •  2h 55m  •  October 16, 2026  [IMDb] 7.9". */
@Composable
private fun TvHeroMetaLine(item: MetaPreview, showImdbRating: Boolean) {
    val type = item.type.trim().lowercase()
    val typeLabel = when (type) {
        "movie" -> stringResource(Res.string.media_movie)
        "series", "tv" -> stringResource(Res.string.media_series)
        else -> item.type.replaceFirstChar(Char::uppercase)
    }
    val leading = listOfNotNull(
        typeLabel.takeIf { it.isNotBlank() },
        item.genres.firstOrNull()?.takeIf { it.isNotBlank() },
    ).joinToString(" • ")
    val runtime = formatRuntimeForDisplay(item.runtime)?.takeIf { it.isNotBlank() }
    val release = (item.rawReleaseDate ?: item.releaseInfo)?.takeIf { it.isNotBlank() }
        ?.let(::formatReleaseDateForDisplay)
    val imdb = item.imdbRating?.trim()
        ?.takeIf { showImdbRating }
        ?.toDoubleOrNull()
        ?.takeIf { it > 0.0 }
        ?.let(::formatOneDecimal)
    val trailing = listOfNotNull(runtime, release)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        if (leading.isNotBlank()) {
            Text(
                text = leading,
                style = TvMetaStyle,
                color = TvLook.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // TV: the type + genre part is clipped short ("Movie • Doc...").
                modifier = if (trailing.isNotEmpty() || imdb != null) Modifier.weight(1f, fill = false).widthIn(max = 122.dp) else Modifier,
            )
        }
        trailing.forEachIndexed { index, value ->
            if (index > 0 || leading.isNotBlank()) TvMetaDot()
            Text(text = value, style = TvMetaStyle, color = TvLook.TextSecondary, maxLines = 1)
        }
        if (imdb != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ImdbRatingSourceLabel(storeTextStyle = TvMetaStyle)
                Text(text = imdb, style = TvMetaStyle, color = TvLook.TextSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun TvMetaDot(color: Color = TvLook.TextTertiary) {
    Box(
        modifier = Modifier
            .size(5.dp)
            .clip(CircleShape)
            .background(color),
    )
}

/** A TV catalog row: title, then posters 153 x 228 (TV 115 x 171 dp) 16 apart. */
@Composable
internal fun TvHomeCatalogRow(
    section: HomeCatalogSection,
    entries: List<MetaPreview>,
    sectionPadding: Dp,
    watchedKeys: Set<String>,
    fullyWatchedSeriesKeys: Set<String>,
    onViewAllClick: (() -> Unit)?,
    onPosterClick: ((MetaPreview) -> Unit)?,
    onPosterLongClick: ((MetaPreview) -> Unit)?,
    onPosterHovered: (MetaPreview) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = sectionPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // TV default (catalogTypeSuffixEnabled = false): just the catalog name, "Popular", and no
            // chevron; the title itself opens the full catalog.
            Text(
                text = remember(section.title) { tvRowTitle(section.title) },
                style = TvRowTitleStyle,
                color = TvLook.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(
                        if (onViewAllClick != null) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onViewAllClick,
                            )
                        } else {
                            Modifier
                        },
                    ),
            )
        }
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = rowState,
            contentPadding = PaddingValues(horizontal = sectionPadding, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(entries, key = { it.stableKey() }) { item ->
                TvPosterCard(
                    item = item,
                    isWatched = WatchingState.isPosterWatched(
                        watchedKeys = watchedKeys,
                        item = item,
                        fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                    ),
                    onClick = onPosterClick?.let { { it(item) } },
                    onLongClick = onPosterLongClick?.let { { it(item) } },
                    onHovered = { onPosterHovered(item) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvPosterCard(
    item: MetaPreview,
    isWatched: Boolean,
    onClick: (() -> Unit)?,
    onLongClick: (() -> Unit)?,
    onHovered: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val latestOnHovered by rememberUpdatedState(onHovered)
    LaunchedEffect(hovered) {
        if (hovered) {
            // Like the TV's focus settle: only a pointer that rests on a poster changes the hero.
            delay(140)
            latestOnHovered()
        }
    }
    val (width, height) = when (item.posterShape) {
        PosterShape.Landscape -> 272.dp to 153.dp
        PosterShape.Square -> 171.dp to 171.dp
        PosterShape.Poster -> 153.dp to 228.dp
    }
    // TV posterCard radius: md 12 dp (16 px at 1280x720; the corners read ~12-14 pt).
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .size(width, height)
            .tvFocusOutline(focused = hovered, shape = shape, width = 3.dp, scale = 1.02f)
            .clip(shape)
            .background(TvLook.BackgroundCard)
            .hoverable(interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                enabled = onClick != null || onLongClick != null,
                onLongClick = onLongClick,
                onClick = { onClick?.invoke() },
            ),
    ) {
        val imageUrl = if (item.posterShape == PosterShape.Landscape) item.banner ?: item.poster else item.poster
        if (imageUrl != null) {
            AsyncImage(
                model = imageUrl,
                contentDescription = item.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text(
                text = item.name,
                style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                color = TvLook.TextSecondary,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(12.dp),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isWatched) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(TvLook.Secondary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = TvLook.OnSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** "Popular - Movies" -> "Popular" (the TV hides the type suffix by default). */
internal fun tvRowTitle(title: String): String {
    val cut = title.lastIndexOf(" - ")
    if (cut <= 0) return title
    val suffix = title.substring(cut + 3).trim().lowercase()
    return if (suffix in TV_TYPE_SUFFIXES) title.substring(0, cut).trimEnd() else title
}

private val TV_TYPE_SUFFIXES = setOf(
    "movie", "movies", "series", "show", "shows", "tv", "tv shows", "channel", "channels", "anime", "other", "events",
)
