package com.nuvio.app.features.collection

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.TvLook
import com.nuvio.app.core.ui.TvSeason
import com.nuvio.app.core.ui.TvSeasonalEffects
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.core.ui.tvFocusOutline
import com.nuvio.app.core.ui.tvSeasonFor
import com.nuvio.app.features.catalog.CatalogTarget
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.SharedContinueWatching
import com.nuvio.app.features.home.canOpenCatalog
import com.nuvio.app.features.home.components.HomeContinueWatchingSection
import com.nuvio.app.features.home.components.TvHomeCatalogRow
import com.nuvio.app.features.home.components.TvHomeSectionPadding
import com.nuvio.app.features.home.components.TvPosterCard
import com.nuvio.app.features.home.components.rememberContinueWatchingLayout
import com.nuvio.app.features.home.forServiceRow
import com.nuvio.app.features.home.isServiceContinueWatchingRow
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.time.Clock
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.iguani_winter_bg
import org.jetbrains.compose.resources.painterResource

/*
 * iGuani: the Android TV app's streaming-service page (nuvio-arc FolderDetailScreen, ROWS mode) for
 * wide windows. Top to bottom: the service's clean logo, one pill bar (Browse + up to 5 categories),
 * then either the Browse rows (Continue Watching cards like Home, big-number Top 10 rows, poster rows)
 * or the selected category as a poster grid. Page colour per service; in Winter / New Year's the
 * TV's seasonal background and snow. TV dp are drawn x[TvLook.Scale], like the rest of the TV look.
 */

/** At most this many category pills per service (the first category rows of the folder), as on the TV. */
private const val MaxServicePills = 5

private val ServiceSidePadding: Dp = TvHomeSectionPadding

/**
 * iGuani phone (portrait, < 840 dp): the same page drawn at phone sizes. The wide page's TV dp are scaled
 * up for a big window; on a phone the header, pills, Top 10 posters and rows use phone sizes and Home's
 * phone poster rows instead.
 */
private val LocalServiceCompact = androidx.compose.runtime.compositionLocalOf { false }

/** Phone side padding (Home's phone rows use 16). */
private val CompactSidePadding: Dp = 16.dp

@Composable
private fun sidePadding(): Dp = if (LocalServiceCompact.current) CompactSidePadding else ServiceSidePadding

@Composable
internal fun TvServicePage(
    uiState: FolderDetailUiState,
    watchedKeys: Set<String>,
    onBack: () -> Unit,
    onCatalogClick: (HomeCatalogSection) -> Unit,
    onPosterClick: (MetaPreview) -> Unit,
    onContinueWatchingClick: ((ContinueWatchingItem) -> Unit)?,
    onContinueWatchingLongPress: ((ContinueWatchingItem) -> Unit)?,
) {
    val folder = uiState.folder ?: return
    val serviceId = remember(folder.id, folder.title) { serviceIdFor(folder.id, folder.title) }
    val brand = serviceBrandColor(serviceId)
    val season = remember { tvSeasonFor(Clock.System.now().toEpochMilliseconds()) }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    // The pills: categories that are not Continue Watching / Top 10 and are not empty after loading.
    val pills = remember(uiState.tabs) {
        uiState.tabs.withIndex().filter { (_, tab) ->
            !tab.isAllTab && !isServiceCwTab(tab) && !tab.isTopTen() &&
                !(!tab.isLoading && tab.error == null && tab.items.isEmpty())
        }.take(MaxServicePills)
    }
    var browsing by rememberSaveable(folder.id) { mutableStateOf(true) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(serviceBackground(serviceId) ?: TvLook.Background),
    ) {
      val compact = maxWidth < TvLook.MinWidth
      androidx.compose.runtime.CompositionLocalProvider(LocalServiceCompact provides compact) {
        if (serviceId != null) ServiceSeasonBackground(season)
        Column(modifier = Modifier.fillMaxSize().padding(top = statusBarTop + if (compact) 4.dp else TvLook.dp(12f))) {
            ServiceHeader(
                title = folder.title,
                logoUrl = folder.titleLogoUrl?.takeIf { it.isNotBlank() },
                coverUrl = folder.coverImageUrl?.takeIf { it.isNotBlank() && folder.titleLogoUrl.isNullOrBlank() },
                onBack = onBack,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = sidePadding(), vertical = if (compact) 6.dp else TvLook.dp(4f)),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else TvLook.dp(10f)),
            ) {
                ServicePill("Browse", selected = browsing, brand = brand) { browsing = true }
                pills.forEach { (index, tab) ->
                    ServicePill(
                        label = serviceTabLabel(tab.label),
                        selected = !browsing && index == uiState.selectedTabIndex,
                        brand = brand,
                    ) {
                        FolderDetailRepository.selectTab(index)
                        browsing = false
                    }
                }
            }
            if (browsing) {
                ServiceBrowseRows(
                    uiState = uiState,
                    serviceId = serviceId,
                    watchedKeys = watchedKeys,
                    onCatalogClick = onCatalogClick,
                    onPosterClick = onPosterClick,
                    onContinueWatchingClick = onContinueWatchingClick,
                    onContinueWatchingLongPress = onContinueWatchingLongPress,
                )
            } else {
                ServiceCategoryGrid(
                    uiState = uiState,
                    watchedKeys = watchedKeys,
                    onPosterClick = onPosterClick,
                )
            }
        }
        // Seasonal snow over the service pages too, like the TV (never over the player or details).
        if (serviceId != null) {
            TvSeasonalEffects(ready = !uiState.isLoading, active = true, modifier = Modifier.fillMaxSize(), startDelayMs = 1_200L)
        }
      }
    }
}

/** The TV's IguaniServiceBackground: the Winter picture under a dark fade, or New Year's night sky. */
@Composable
private fun ServiceSeasonBackground(season: TvSeason) {
    when (season) {
        TvSeason.Winter -> Box(Modifier.fillMaxSize()) {
            Image(
                painter = painterResource(Res.drawable.iguani_winter_bg),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color(0x5906141A),
                        0.5f to Color(0x9906141A),
                        1f to Color(0xE0040C10),
                    ),
                ),
            )
        }
        TvSeason.NewYear -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        listOf(Color(0xFF1B1536), Color(0xFF06060B)),
                        center = Offset(widthPx / 2f, 0f),
                        radius = widthPx * 0.73f,
                    ),
                ),
            )
        }
        TvSeason.None -> Unit
    }
}

@Composable
private fun ServiceHeader(
    title: String,
    logoUrl: String?,
    coverUrl: String?,
    onBack: () -> Unit,
) {
    val compact = LocalServiceCompact.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = sidePadding() - if (compact) 4.dp else TvLook.dp(4f), end = sidePadding())
            .padding(vertical = if (compact) 6.dp else TvLook.dp(8f))
            .height(if (compact) 48.dp else TvLook.dp(56f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The TV goes back with the remote; here a round back button sits before the logo.
        val backInteraction = remember { MutableInteractionSource() }
        val backHovered by backInteraction.collectIsHoveredAsState()
        Box(
            modifier = Modifier
                .size(if (compact) 40.dp else TvLook.dp(40f))
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (backHovered) 0.28f else 0.12f))
                .hoverable(backInteraction)
                .clickable(interactionSource = backInteraction, indication = null, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = Color.White,
                modifier = Modifier.size(if (compact) 22.dp else TvLook.dp(22f)),
            )
        }
        Spacer(Modifier.width(if (compact) 14.dp else TvLook.dp(16f)))
        if (logoUrl != null) {
            // A streaming service shows only its clean logo (the red NETFLIX wordmark), left-aligned.
            AsyncImage(
                model = logoUrl,
                contentDescription = title,
                modifier = if (compact) {
                    Modifier.height(44.dp).widthIn(max = 220.dp)
                } else {
                    Modifier.height(TvLook.dp(56f)).widthIn(max = TvLook.dp(360f))
                },
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart,
            )
        } else {
            if (coverUrl != null) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .size(width = TvLook.dp(64f), height = TvLook.dp(36f))
                        .clip(RoundedCornerShape(TvLook.dp(8f))),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(TvLook.dp(16f)))
            }
            Text(
                text = title,
                style = TextStyle(fontSize = if (compact) 24.sp else 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
                color = TvLook.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The TV's PillTabLabel: fixed-size pill, selected = filled with the service colour, hover = white ring. */
@Composable
private fun ServicePill(label: String, selected: Boolean, brand: Color?, onClick: () -> Unit) {
    val accent = brand ?: TvLook.FocusRing
    val shape = RoundedCornerShape(50)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .graphicsLayer {
                val scale = if (hovered) 1.04f else 1f
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (LocalServiceCompact.current) {
                    // Phone: hug the label (Netflix / Max category chips), at least a comfortable tap size.
                    Modifier.height(38.dp).widthIn(min = 92.dp)
                } else {
                    Modifier.size(width = TvLook.dp(190f), height = TvLook.dp(46f))
                },
            )
            .clip(shape)
            .background(if (selected) accent else Color.Transparent)
            .border(
                width = if (LocalServiceCompact.current) 1.5.dp else TvLook.dp(2f),
                color = when {
                    hovered -> Color.White
                    selected -> accent
                    else -> Color.White.copy(alpha = 0.22f)
                },
                shape = shape,
            )
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontSize = if (LocalServiceCompact.current) 14.sp else 16.sp,
                lineHeight = 20.sp,
                fontWeight = if (LocalServiceCompact.current) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (selected && accent.luminance() > 0.5f) Color.Black else Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = if (LocalServiceCompact.current) 18.dp else TvLook.dp(14f)),
        )
    }
}

@Composable
private fun ServiceBrowseRows(
    uiState: FolderDetailUiState,
    serviceId: String?,
    watchedKeys: Set<String>,
    onCatalogClick: (HomeCatalogSection) -> Unit,
    onPosterClick: (MetaPreview) -> Unit,
    onContinueWatchingClick: ((ContinueWatchingItem) -> Unit)?,
    onContinueWatchingLongPress: ((ContinueWatchingItem) -> Unit)?,
) {
    val allSections = remember(uiState) { FolderDetailRepository.getCatalogSectionsForRows() }
    val tabsByKey = remember(uiState.tabs, uiState.folder?.id) {
        val folderId = uiState.folder?.id
        uiState.tabs.associateBy { "folder_${folderId}_${it.label}" }
    }
    val homeContinueWatching by SharedContinueWatching.items.collectAsState()
    val cwPreferences by ContinueWatchingPreferencesRepository.uiState.collectAsState()
    val watchProgressSource = WatchProgressRepository.uiState.collectAsState().value.source
    val posterCardStyle = rememberPosterCardStyleUiState()
    val brand = serviceBrandColor(serviceId) ?: TvLook.FocusRing
    val numberStroke = if (brand.luminance() > 0.7f) Color(0xFF8E8E93) else brand
    // A Continue Watching row with nothing of this service in progress is left out.
    val sections = remember(allSections, homeContinueWatching) {
        allSections.filter { section ->
            val catalogId = (section.target as? CatalogTarget.Addon)?.catalogId
            !isServiceContinueWatchingRow(catalogId, section.title) ||
                homeContinueWatching.forServiceRow(section.items).isNotEmpty()
        }
    }

    if (uiState.isLoading && sections.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            NuvioLoadingIndicator(modifier = Modifier.size(32.dp))
        }
        return
    }

    val compact = LocalServiceCompact.current
    val side = sidePadding()
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val cwLayout = rememberContinueWatchingLayout(maxWidth.value, posterCardStyle)
        // Rows load at different times (Continue Watching and Top 10 often after the categories). A lazy
        // list keeps its place by key, so rows arriving above the first one would sit off screen; until the
        // viewer scrolls, stay on the top row like the TV's initial focus.
        val listState = rememberLazyListState()
        var userScrolled by remember { mutableStateOf(false) }
        LaunchedEffect(listState) {
            listState.interactionSource.interactions
                .filter { it is androidx.compose.foundation.interaction.DragInteraction.Start }
                .first()
            userScrolled = true
        }
        LaunchedEffect(sections.firstOrNull()?.key) {
            if (!userScrolled && sections.isNotEmpty()) listState.scrollToItem(0)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // Phone: the last row scrolls clear of the floating tab bar / home indicator.
            contentPadding = if (compact) {
                PaddingValues(top = 12.dp, bottom = 120.dp)
            } else {
                PaddingValues(top = TvLook.dp(16f), bottom = TvLook.dp(48f))
            },
            verticalArrangement = Arrangement.spacedBy(if (compact) 22.dp else TvLook.dp(26f)),
        ) {
            items(sections, key = { it.key }) { section ->
                val tab = tabsByKey[section.key]
                val catalogId = (section.target as? CatalogTarget.Addon)?.catalogId
                when {
                    isServiceContinueWatchingRow(catalogId, section.title) -> {
                        // Home's own wide cards; the addon row only says which titles belong here.
                        val mine = remember(homeContinueWatching, section.items) {
                            homeContinueWatching.forServiceRow(section.items)
                        }
                        HomeContinueWatchingSection(
                            items = mine,
                            style = cwPreferences.style,
                            dataSourceKey = watchProgressSource,
                            useEpisodeThumbnails = cwPreferences.useEpisodeThumbnails,
                            blurNextUp = cwPreferences.blurNextUp,
                            title = "Continue Watching",
                            sectionPadding = side,
                            layout = cwLayout,
                            onItemClick = onContinueWatchingClick,
                            onItemLongPress = onContinueWatchingLongPress,
                        )
                    }
                    tab?.isTopTen() == true || isTopTenTitle(section.title) -> {
                        ServiceTopTenRow(
                            title = topTenTitle(section.title, catalogId),
                            items = section.items,
                            numberColor = numberStroke,
                            onPosterClick = onPosterClick,
                        )
                    }
                    else -> {
                        // Genre rows are titled by their genre ("Action"), not the list's name.
                        val shown = if (section.title.contains(" · ") &&
                            !section.title.startsWith("Current Season") &&
                            !section.title.startsWith("Upcoming Season")
                        ) section.copy(title = serviceTabLabel(section.title)) else section
                        if (compact) {
                            com.nuvio.app.features.home.components.HomeCatalogRowSection(
                                section = shown,
                                entries = section.items.take(18),
                                watchedKeys = watchedKeys,
                                sectionPadding = side,
                                onViewAllClick = if (section.canOpenCatalog(18)) {
                                    { onCatalogClick(section) }
                                } else {
                                    null
                                },
                                onPosterClick = onPosterClick,
                            )
                        } else TvHomeCatalogRow(
                            section = shown,
                            entries = section.items.take(18),
                            sectionPadding = ServiceSidePadding,
                            watchedKeys = watchedKeys,
                            fullyWatchedSeriesKeys = emptySet(),
                            onViewAllClick = if (section.canOpenCatalog(18)) {
                                { onCatalogClick(section) }
                            } else {
                                null
                            },
                            onPosterClick = onPosterClick,
                            onPosterLongClick = null,
                            onPosterHovered = {},
                        )
                    }
                }
            }
        }
    }
}

/** The TV's TopTenRow: outlined rank number tucked behind each poster, the title's name under it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServiceTopTenRow(
    title: String,
    items: List<MetaPreview>,
    numberColor: Color,
    onPosterClick: (MetaPreview) -> Unit,
) {
    val compact = LocalServiceCompact.current
    val side = sidePadding()
    // Phone: ~2.4 number+poster pairs on screen, like Netflix's iPhone Top 10 row.
    val posterWidth = if (compact) 104.dp else TvLook.dp(120f)
    val posterHeight = if (compact) 156.dp else TvLook.dp(180f)
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            // TV: headlineSmall (regular weight) for Top 10 titles, headlineMedium for the other rows.
            style = if (compact) {
                TextStyle(fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
            } else {
                TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Normal)
            },
            color = TvLook.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = side, end = side, bottom = if (compact) 10.dp else TvLook.dp(12f)),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = side, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else TvLook.dp(4f)),
        ) {
            itemsIndexed(items.take(10), key = { index, item -> "${item.stableKey()}_$index" }) { index, item ->
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Column {
                    Row(verticalAlignment = Alignment.Bottom) {
                        RankNumber(
                            text = "${index + 1}",
                            color = numberColor,
                            fontScale = if (compact) posterHeight / TvLook.dp(180f) else 1f,
                            modifier = Modifier.offset(x = if (compact) 12.dp else TvLook.dp(16f)),
                        )
                        val shape = RoundedCornerShape(if (compact) 8.dp else TvLook.dp(10f))
                        Box(
                            modifier = Modifier
                                .size(posterWidth, posterHeight)
                                .tvFocusOutline(focused = hovered, shape = shape, width = TvLook.dp(2f), scale = 1.02f)
                                .clip(shape)
                                .background(TvLook.BackgroundCard)
                                .hoverable(interaction)
                                .combinedClickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    onClick = { onPosterClick(item) },
                                ),
                        ) {
                            AsyncImage(
                                model = item.poster,
                                contentDescription = item.name,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                    Text(
                        text = item.name,
                        style = TextStyle(
                            fontSize = if (compact) 13.sp else 15.sp,
                            lineHeight = if (compact) 17.sp else 20.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = if (hovered) TvLook.TextPrimary else TvLook.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.End)
                            .width(posterWidth)
                            .padding(top = TvLook.dp(6f)),
                    )
                }
            }
        }
    }
}

/**
 * The TV's BigRankNumber: a 150 sp black-weight number drawn as an outline only. The box is cut to
 * the digits' height so the number's foot sits on the poster's bottom edge.
 */
@Composable
private fun RankNumber(text: String, color: Color, modifier: Modifier = Modifier, fontScale: Float = 1f) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val fontSize = 150f * TvLook.Scale * fontScale
    val style = remember(fontSize) {
        TextStyle(fontSize = fontSize.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.06).em)
    }
    val layout = remember(text, style, density) { measurer.measure(text, style) }
    val strokePx = with(density) { (TvLook.dp(2.5f) * fontScale.coerceAtLeast(0.8f)).toPx() }
    // The TV crops the number to its outline; system digits are tabular, so the text box of "1" is as
    // wide as "8". Find the drawn ink once (draw into a small bitmap, scan its columns) and crop to it.
    val ink = remember(layout) { inkColumns(layout) }
    // Lining digits are ~0.72 em tall in the system font; the box keeps just that band.
    val digitsHeightPx = with(density) { (fontSize * 0.72f).sp.toPx() } + strokePx * 2
    val baseline = layout.firstBaseline
    Canvas(
        modifier = modifier.size(
            width = with(density) { (ink.second - ink.first + strokePx * 2).toDp() },
            height = with(density) { digitsHeightPx.toDp() },
        ),
    ) {
        drawText(
            textLayoutResult = layout,
            color = color,
            topLeft = Offset(strokePx - ink.first, digitsHeightPx - strokePx - baseline),
            drawStyle = Stroke(width = strokePx, join = androidx.compose.ui.graphics.StrokeJoin.Round),
        )
    }
}

/** Left and right x (px) of the pixels [layout] actually paints; the full text box if nothing is found. */
private fun inkColumns(layout: TextLayoutResult): Pair<Float, Float> {
    val width = layout.size.width
    val height = layout.size.height
    if (width <= 0 || height <= 0) return 0f to width.toFloat()
    val bitmap = ImageBitmap(width, height)
    CanvasDrawScope().draw(
        density = Density(1f),
        layoutDirection = LayoutDirection.Ltr,
        canvas = androidx.compose.ui.graphics.Canvas(bitmap),
        size = Size(width.toFloat(), height.toFloat()),
    ) {
        drawText(textLayoutResult = layout, color = Color.White)
    }
    val pixels = IntArray(width * height)
    bitmap.readPixels(pixels)
    var left = -1
    var right = -1
    for (x in 0 until width) {
        var painted = false
        for (y in 0 until height) {
            if ((pixels[y * width + x] ushr 24) > 24) { painted = true; break }
        }
        if (painted) {
            if (left < 0) left = x
            right = x + 1
        }
    }
    return if (left < 0) 0f to width.toFloat() else left.toFloat() to right.toFloat()
}

@Composable
private fun ServiceCategoryGrid(
    uiState: FolderDetailUiState,
    watchedKeys: Set<String>,
    onPosterClick: (MetaPreview) -> Unit,
) {
    val tab = uiState.selectedTab ?: return
    val gridState = rememberLazyGridState()
    LaunchedEffect(gridState, uiState.selectedTabIndex, uiState.selectedTabCanLoadMore, uiState.selectedTabIsLoadingMore) {
        snapshotFlow { gridState.layoutInfo }
            .map { info -> (info.visibleItemsInfo.lastOrNull()?.index ?: -1) >= info.totalItemsCount - 8 }
            .distinctUntilChanged()
            .filter { it && uiState.selectedTabCanLoadMore && !uiState.selectedTabIsLoadingMore }
            .collect { FolderDetailRepository.loadMoreSelectedTab() }
    }
    when {
        tab.isLoading && tab.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            NuvioLoadingIndicator(modifier = Modifier.size(32.dp))
        }
        tab.error != null && tab.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(text = tab.error, color = TvLook.TextSecondary, textAlign = TextAlign.Center)
        }
        LocalServiceCompact.current -> LazyVerticalGrid(
            // Phone: three posters across, like Search's Discover grid.
            columns = GridCells.Fixed(3),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = CompactSidePadding, end = CompactSidePadding, top = 12.dp, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(tab.items, key = { it.stableKey() }) { item ->
                com.nuvio.app.features.home.components.HomePosterCard(
                    item = item,
                    isWatched = WatchingState.isPosterWatched(watchedKeys = watchedKeys, item = item),
                    onClick = { onPosterClick(item) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(153.dp),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = ServiceSidePadding,
                end = ServiceSidePadding,
                top = TvLook.dp(16f),
                bottom = TvLook.dp(48f),
            ),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(tab.items, key = { it.stableKey() }) { item ->
                TvPosterCard(
                    item = item,
                    isWatched = WatchingState.isPosterWatched(watchedKeys = watchedKeys, item = item),
                    onClick = { onPosterClick(item) },
                    onLongClick = null,
                    onHovered = {},
                )
            }
        }
    }
}

// ---- TV service tables (nuvio-arc FolderDetailScreen) ----

/** Folder ids of the Streaming Services collection ("svc-netflix"); falls back to the folder's name. */
internal fun serviceIdFor(folderId: String, title: String): String? {
    if (folderId.startsWith("svc-")) return folderId
    val name = title.lowercase().replace(" ", "").replace("+", "")
    return when {
        "netflix" in name -> "svc-netflix"
        "hulu" in name -> "svc-hulu"
        "disney" in name -> "svc-disney"
        name == "max" || "hbo" in name -> "svc-max"
        "prime" in name || "amazon" in name -> "svc-prime"
        "appletv" in name -> "svc-apple"
        "paramount" in name -> "svc-paramount"
        "crunchyroll" in name -> "svc-crunchyroll"
        "peacock" in name -> "svc-peacock"
        else -> null
    }
}

internal fun serviceBackground(serviceId: String?): Color? = when (serviceId) {
    "svc-netflix" -> Color(0xFF141414)
    "svc-crunchyroll", "svc-max", "svc-apple", "svc-peacock" -> Color(0xFF000000)
    "svc-disney" -> Color(0xFF1A1D29)
    "svc-prime" -> Color(0xFF0F171E)
    "svc-hulu" -> Color(0xFF0B0C0F)
    "svc-paramount" -> Color(0xFF0C1A3A)
    else -> null
}

private fun serviceBrandColor(serviceId: String?): Color? = when (serviceId) {
    "svc-netflix" -> Color(0xFFE50914)
    "svc-hulu" -> Color(0xFF1CE783)
    "svc-disney" -> Color(0xFF2F8BFF)
    "svc-max" -> Color(0xFF6E5BFF)
    "svc-prime" -> Color(0xFF1FA2FF)
    "svc-apple" -> Color(0xFFF5F5F7)
    "svc-paramount" -> Color(0xFF3D7BFF)
    "svc-crunchyroll" -> Color(0xFFF47521)
    "svc-peacock" -> Color(0xFFFFFFFF)
    else -> null
}

private fun isServiceCwTab(tab: FolderTab): Boolean =
    tab.label.startsWith("Continue Watching", ignoreCase = true) || tab.catalogId.startsWith("cw-")

private fun isTopTenTitle(label: String) = label.startsWith("Top 10", ignoreCase = true)

private fun FolderTab.isTopTen(): Boolean = isTopTenTitle(label) || catalogId.contains("top10", ignoreCase = true)

private fun topTenTitle(label: String, catalogId: String?): String = when {
    isTopTenTitle(label) -> label
    catalogId == "anime-top10" -> "Top 10 Trending Anime"
    catalogId == "anime-top10-movies" -> "Top 10 Trending Anime Movies"
    catalogId?.contains("movie", ignoreCase = true) == true -> "Top 10 Movies"
    else -> "Top 10 Shows"
}

/** Short tab names, as the TV ("Popular Anime · Action" -> "Action", "Trending - Movies" -> "Trending"). */
private fun serviceTabLabel(label: String): String = when {
    label.startsWith("Continue Watching", ignoreCase = true) -> "Continue Watching"
    label.startsWith("Current Season", ignoreCase = true) -> "This Season"
    label.startsWith("Upcoming Season", ignoreCase = true) -> "Next Season"
    label.contains(" · ") -> label.substringAfterLast(" · ").trim()
    else -> label.substringBefore(" - ").trim().ifEmpty { label }
}
