package com.nuvio.app.features.iguani.sports

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.iguani.IguaniTime
import com.nuvio.app.features.iguani.rememberIguaniOpenMeta
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Colours and sizes ported 1:1 from the TV's SportsScreen.kt.
internal val SportsLiveRed = Color(0xFFE5262D)
private val Bg = Color(0xFF0B0C10)
private val CardDark = Color(0xFF15161C)
private val HeroDark = Color(0xFF101116)
private val Muted = Color(0xFF8A8E99)
private val Soft = Color(0xFFD7DAE4)
private val Ink = Color(0xFF0C0C10)

/** Width (dp) of the TV's Sports page content at its 960 dp canvas; wide windows scale to it. */
private val TV_CONTENT_WIDTH = 885.dp
private val WIDE_BREAKPOINT = 840.dp

/**
 * iGuani Sports, as on the TV: a pill row (Live now N, ★ My teams, leagues, Later today), a featured game on top and
 * a 4-column grid of scoreboard cards ("Live now — scores update every minute", Starting soon / Later today / Final).
 * Scores refresh every minute while the page is shown.
 *
 * Wide windows (≥ 840 dp: Mac, iPad landscape) draw the TV layout at the TV's dp sizes, scaled up to the window like
 * the TV's 960 dp canvas; phones get a stacked version (featured game on top of a 2-column grid, all scrolling).
 *
 * Tapping a game opens its page the same way the Sports Live catalog does (type "tv", id "sports:<game>"), see
 * [com.nuvio.app.features.iguani.LocalIguaniOpenMeta]. On wide windows hovering a card features it; a long press
 * (or ★ Follow team) opens the follow menu. Followed teams are per profile and shared with the TV app.
 */
@Composable
fun IguaniSportsScreen(modifier: Modifier = Modifier) {
    val openMeta = rememberIguaniOpenMeta()
    val board by SportsRepository.board.collectAsState()
    val storeVersion by SportsStore.version.collectAsState()
    var failed by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(IguaniTime.now()) }
    var reloadTick by remember { mutableIntStateOf(0) }

    // refresh every 60 s while the page is on show; "Try again" after 8 s without scores
    LaunchedEffect(reloadTick) {
        failed = false
        val slow = launch { delay(8_000); if (SportsRepository.cached == null) failed = true }
        while (true) {
            val b = SportsRepository.load()
            slow.cancel()
            failed = b == null && SportsRepository.cached == null
            now = IguaniTime.now()
            delay(60_000)
        }
    }
    LaunchedEffect(Unit) { IguaniDataSync.syncNow() }

    var pill by rememberSaveable { mutableStateOf("live") }
    var heroId by remember { mutableStateOf<String?>(null) }
    var followFor by remember { mutableStateOf<SportsGame?>(null) }

    val games = board?.games.orEmpty()
    val followed = remember(storeVersion) { SportsStore.teams() }
    val onBoard = remember(board, pill, followed, now) { sportsSectionsFor(pill, games, followed, now) }
    // a page with nothing on or coming shows the next games instead of an empty screen
    val wantsNext = board != null && wantsNextGames(pill, onBoard)
    var next by remember { mutableStateOf<Pair<String, List<SportsGame>>?>(null) }
    LaunchedEffect(pill, wantsNext, now) {
        if (wantsNext) next = pill to nextGamesPills(pill, games).flatMap { UpcomingGames.load(it) }
    }
    val sections = remember(onBoard, wantsNext, next) {
        if (!wantsNext) onBoard
        else withNextGames(pill, onBoard, games, next?.takeIf { it.first == pill }?.second.orEmpty(), now)
    }
    val findingNext = wantsNext && sections.isEmpty() && next?.first != pill
    val rows = remember(sections) { sportsGridRows(sections) }
    val visible = remember(sections) { sections.flatMap { it.games } }
    val hero = visible.firstOrNull { it.id == heroId } ?: visible.firstOrNull { it.isLive } ?: visible.firstOrNull()
    val liveCount = games.count { it.isLive }

    fun open(g: SportsGame) {
        val reason = sportsCannotOpenReason(g)
        if (reason != null) {
            NuvioToastController.show(reason)
            return
        }
        openMeta(SPORTS_META_TYPE, g.streamId!!, g.title.ifBlank { g.leagueName })
    }

    val selectPill: (String) -> Unit = { id ->
        if (pill != id) {
            pill = id
            heroId = null
        }
    }
    val state = SportsUiState(
        loaded = board != null && !findingNext,
        failed = failed,
        pill = pill,
        liveCount = liveCount,
        hero = hero,
        rows = rows,
        followed = followed,
    )

    BoxWithConstraints(modifier.fillMaxSize().background(Bg)) {
        if (maxWidth >= WIDE_BREAKPOINT) {
            val density = LocalDensity.current
            val scale = (maxWidth / (TV_CONTENT_WIDTH * 0.85f)).coerceIn(1f, 1.6f)
            CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale)) {
                WideSports(
                    state = state,
                    onPill = selectPill,
                    onRetry = { reloadTick++ },
                    onOpen = ::open,
                    onHover = { heroId = it.id },
                    onFollow = { followFor = it },
                )
            }
        } else {
            PhoneSports(
                state = state,
                onPill = selectPill,
                onRetry = { reloadTick++ },
                onOpen = ::open,
                onFollow = { followFor = it },
            )
        }
    }

    followFor?.let { g ->
        FollowMenu(
            game = g,
            onDismiss = { followFor = null },
            onToggle = { key, name ->
                val on = SportsStore.toggle(key)
                NuvioToastController.show(if (on) "★ Following $name" else "Stopped following $name")
                followFor = null
            },
        )
    }
}

private class SportsUiState(
    val loaded: Boolean,
    val failed: Boolean,
    val pill: String,
    val liveCount: Int,
    val hero: SportsGame?,
    val rows: List<SportsGridRow>,
    val followed: Set<String>,
)

// ---------------------------------------------------------------------------------------------------- wide (TV look)

@Composable
private fun WideSports(
    state: SportsUiState,
    onPill: (String) -> Unit,
    onRetry: () -> Unit,
    onOpen: (SportsGame) -> Unit,
    onHover: (SportsGame) -> Unit,
    onFollow: (SportsGame) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(start = 40.dp, end = 28.dp, top = 22.dp)) {
        Text("Sports", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        PillRow(state, onPill, PaddingValues(top = 8.dp, bottom = 10.dp, end = 40.dp))
        val hero = state.hero
        when {
            !state.loaded && state.failed -> LoadFailed(onRetry)
            !state.loaded -> BoardSkeleton(columns = 4, heroHeight = 150.dp)
            hero == null -> Message(sportsEmptyMessage(state.pill))
            else -> {
                WideHero(
                    game = hero,
                    followed = state.followed,
                    onWatch = { onOpen(hero) },
                    onFollow = { onFollow(hero) },
                )
                Spacer(Modifier.height(4.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 40.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        state.rows,
                        key = { it.key },
                        span = { if (it is SportsGridRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                    ) { row ->
                        when (row) {
                            is SportsGridRow.Header -> SectionHeader(row.title, row.sub, row.logo)
                            is SportsGridRow.Game -> GameCard(
                                game = row.game,
                                mine = SportsStore.isMyGame(row.game, state.followed),
                                highlighted = false,
                                onHover = { onHover(row.game) },
                                onClick = { onOpen(row.game) },
                                onLongClick = { onHover(row.game); if (row.game.kind == "team") onFollow(row.game) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WideHero(game: SportsGame, followed: Set<String>, onWatch: () -> Unit, onFollow: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp))
            .background(gameBrush(game, HeroDark, 1f)),
    ) {
        val (label, color) = statusBadge(game)
        Box(Modifier.padding(start = 14.dp, top = 12.dp)) { Badge("$label · ${game.league}", color, fontSize = 10) }
        // Like the TV: away team, score, home team on the left (full names, big logos); the buttons share
        // the row on the right, so a narrow window shrinks the gap, never the teams.
        Row(
            Modifier.fillMaxSize().padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val roomWidth = maxWidth
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (game.kind == "team" && game.away != null && game.home != null) {
                        // Teams are measured first (the score is the weighted child); the score shrinks to fit.
                        val teamWidth = 100.dp
                        // "88 – 88" in Black is about 3.4 em wide plus 40 dp of padding (kept with a margin).
                        val scoreRoom = (roomWidth - teamWidth * 2 - 52.dp).value
                        val scoreChars = (game.away?.score.orEmpty().length + game.home?.score.orEmpty().length).coerceAtLeast(2)
                        // 3-digit scores (NBA "100 – 86") need more room per digit than "0 – 0".
                        val scoreSize = (scoreRoom / (1.6f + scoreChars * 0.62f)).toInt().coerceIn(18, 46)
                        HeroTeam(game.away, teamWidth, 72.dp, 15)
                        HeroScore(
                            game, scoreSize = scoreSize, timeSize = (scoreSize * 0.78f).toInt(),
                            statusWidth = 170.dp, modifier = Modifier.weight(1f, fill = false),
                        )
                        HeroTeam(game.home, teamWidth, 72.dp, 15)
                    } else {
                        EventHeroBody(game, Modifier.weight(1f), posterWidth = 150.dp)
                    }
                }
            }
            Row(
                Modifier.align(Alignment.Bottom).padding(start = 12.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HeroButtons(game, followed, onWatch, onFollow)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------- phone

@Composable
private fun PhoneSports(
    state: SportsUiState,
    onPill: (String) -> Unit,
    onRetry: () -> Unit,
    onOpen: (SportsGame) -> Unit,
    onFollow: (SportsGame) -> Unit,
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 12.dp)) {
        Text(
            "Sports", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        PillRow(state, onPill, PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp))
        val hero = state.hero
        when {
            !state.loaded && state.failed -> LoadFailed(onRetry)
            !state.loaded -> Box(Modifier.padding(horizontal = 16.dp)) { BoardSkeleton(columns = 2, heroHeight = 210.dp) }
            hero == null -> Message(sportsEmptyMessage(state.pill))
            else -> {
              val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
              com.nuvio.app.DebugScrollEffect(gridState) { gridState.layoutInfo.totalItemsCount > 4 }
              LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                // Clear of the floating tab bar (~72 dp) plus the home indicator.
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 120.dp),
                modifier = Modifier.fillMaxSize(),
              ) {
                item(key = "hero", span = { GridItemSpan(maxLineSpan) }) {
                    PhoneHero(hero, state.followed, onWatch = { onOpen(hero) }, onFollow = { onFollow(hero) })
                }
                items(
                    state.rows,
                    key = { it.key },
                    span = { if (it is SportsGridRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                ) { row ->
                    when (row) {
                        is SportsGridRow.Header -> SectionHeader(row.title, row.sub, row.logo, titleSize = 17, subSize = 11)
                        is SportsGridRow.Game -> GameCard(
                            game = row.game,
                            mine = SportsStore.isMyGame(row.game, state.followed),
                            highlighted = false,
                            onHover = {},
                            onClick = { onOpen(row.game) },
                            onLongClick = { if (row.game.kind == "team") onFollow(row.game) },
                            height = 96.dp,
                        )
                    }
                }
              }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhoneHero(game: SportsGame, followed: Set<String>, onWatch: () -> Unit, onFollow: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(gameBrush(game, HeroDark, 1f))
            .padding(14.dp),
    ) {
        val (label, color) = statusBadge(game)
        Badge("$label · ${game.league}", color, fontSize = 10)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (game.kind == "team" && game.away != null && game.home != null) {
                HeroTeam(game.away, 84.dp, 56.dp, 14)
                BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    // Same fit rule as the wide hero: 3-digit scores ("100 – 108") shrink, never clip.
                    val scoreChars = (game.away?.score.orEmpty().length + game.home?.score.orEmpty().length).coerceAtLeast(2)
                    val scoreSize = ((maxWidth.value - 8f) / (1.6f + scoreChars * 0.62f)).toInt().coerceIn(18, 38)
                    HeroScore(
                        game, scoreSize = scoreSize, timeSize = (scoreSize * 0.74f).toInt(),
                        statusWidth = maxWidth,
                    )
                }
                HeroTeam(game.home, 84.dp, 56.dp, 14)
            } else {
                EventHeroBody(game, Modifier.weight(1f), posterWidth = 120.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HeroButtons(game, followed, onWatch, onFollow)
        }
    }
}

// ---------------------------------------------------------------------------------------------------- shared parts

@Composable
private fun PillRow(state: SportsUiState, onPill: (String) -> Unit, padding: PaddingValues) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = padding) {
        items(SPORTS_PILLS, key = { it.id }) { p ->
            PillChip(
                label = p.label,
                count = if (p.id == "live" && state.liveCount > 0) state.liveCount else null,
                selected = p.id == state.pill,
                onClick = { onPill(p.id) },
            )
        }
    }
}

@Composable
private fun PillChip(label: String, count: Int?, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .clip(shape)
            .background(
                when {
                    selected -> Color.White
                    hovered -> Color(0xFF3A3D48)
                    else -> Color(0xFF1E2028)
                },
            )
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, color = if (selected) Ink else Soft, fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1,
        )
        if (count != null) Text(" $count", color = SportsLiveRed, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
    }
}

/** Placeholder hero and game cards while the scores load: one shared alpha pulse. */
@Composable
private fun BoardSkeleton(columns: Int, heroHeight: Dp) {
    val pulse = rememberInfiniteTransition(label = "skeleton")
    val alpha by pulse.animateFloat(0.35f, 0.7f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "skeletonAlpha")
    Column(Modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(heroHeight).clip(RoundedCornerShape(16.dp)).background(Color(0xFF22242C)))
        repeat(2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(columns) {
                    Box(Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1E26)))
                }
            }
        }
    }
}

@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 90.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Couldn't load games", color = Soft, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(14.dp))
        Text(
            "Try again", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).clickable(onClick = onRetry)
                .padding(horizontal = 24.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxWidth().padding(top = 100.dp, start = 24.dp, end = 24.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = Color(0xFFB4B7C3), fontSize = 18.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SectionHeader(title: String, sub: String?, logo: String? = null, titleSize: Int = 15, subSize: Int = 10) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (logo != null) {
            Logo(logo, 20.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(title, color = Color.White, fontSize = titleSize.sp, fontWeight = FontWeight.Bold)
        if (sub != null) {
            Text("   $sub", color = Muted, fontSize = subSize.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun Logo(url: String?, box: Dp) {
    if (url == null) {
        Spacer(Modifier.size(box))
        return
    }
    AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(box))
}

@Composable
private fun Badge(text: String, bg: Color, fg: Color = Color.White, fontSize: Int = 9) {
    Box(Modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, color = fg, fontSize = fontSize.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

private fun statusBadge(g: SportsGame): Pair<String, Color> = when {
    g.isLive -> "● LIVE" to SportsLiveRed
    g.isPregame && g.hasLinks -> "PRE-GAME" to Color(0xFFB7791F)
    g.isFinal -> "FINAL" to Color(0xFF2A2C35)
    else -> (g.startMs?.let { ms -> otherDay(ms)?.uppercase() ?: IguaniTime.time(ms) } ?: "LATER") to Color(0xFF2A2C35)
}

/** A team colour that white text stays readable on. */
private fun teamTint(argb: Long?, fallback: Color): Color {
    val c = argb?.let { Color(it) } ?: return fallback
    return if (c.luminance() > 0.35f) lerp(c, Color.Black, 0.5f) else c
}

/** Away colour → dark middle → home colour, as on the TV cards. */
private fun gameBrush(g: SportsGame, dark: Color, alpha: Float): Brush {
    val neutral = Color(0xFF2A2D38)
    val a = teamTint(g.away?.color, neutral).copy(alpha = alpha)
    val b = teamTint(g.home?.color, neutral).copy(alpha = alpha)
    return Brush.horizontalGradient(0f to a, 0.48f to dark, 0.52f to dark, 1f to b)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GameCard(
    game: SportsGame,
    mine: Boolean,
    highlighted: Boolean,
    onHover: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    height: Dp = 88.dp,
) {
    val shape = RoundedCornerShape(12.dp)
    val dim = if (game.hasLinks || game.isFinal) 1f else 0.55f
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) { if (hovered) onHover() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { val s = if (hovered) 1.03f else 1f; scaleX = s; scaleY = s }
            .clip(shape)
            .background(CardDark)
            .background(gameBrush(game, CardDark, 0.8f))
            .then(if (hovered || highlighted) Modifier.border(BorderStroke(2.dp, Color.White), shape) else Modifier)
            .hoverable(interaction)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onLongClick),
    ) {
        Column(Modifier.fillMaxSize().alpha(dim).padding(horizontal = 9.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (label, color) = statusBadge(game)
                Badge(label, color)
                if (mine) Text("  ★", color = Color(0xFFFFD54A), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(
                    (if (game.cat == "soccer" && game.kind == "team") game.leagueName else game.league).uppercase(),
                    color = Color(0xFFC8CBD6), fontSize = 8.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp),
                )
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (game.kind == "team" && game.away != null && game.home != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        CardTeam(game.away)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            if (game.isUpcoming) {
                                Text(
                                    game.startMs?.let { IguaniTime.time(it) } ?: "TBA", color = Color.White,
                                    fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                                )
                            } else {
                                val score = "${game.away.score ?: "0"} – ${game.home.score ?: "0"}"
                                Text(
                                    score, color = Color.White, fontSize = when { score.length >= 9 -> 12.sp; score.length >= 8 -> 14.sp; else -> 19.sp },
                                    fontWeight = FontWeight.Black, maxLines = 1, softWrap = false,
                                )
                            }
                        }
                        CardTeam(game.home)
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            game.title, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                        )
                        if (game.fighters.size == 2) {
                            Text(
                                "${game.fighters[0]} vs ${game.fighters[1]}", color = Soft, fontSize = 9.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Text(
                sportsBottomLine(game), color = Soft, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CardTeam(t: SportsTeam) {
    Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(t.logo, 28.dp)
        Text(
            t.abbr.ifBlank { t.short }, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeroTeam(t: SportsTeam, width: Dp, logo: Dp, nameSize: Int) {
    Column(Modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(t.logo, logo)
        Text(
            t.short.ifBlank { t.name }, color = Color.White, fontSize = nameSize.sp, fontWeight = FontWeight.ExtraBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun HeroScore(game: SportsGame, scoreSize: Int, timeSize: Int, statusWidth: Dp, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (game.isUpcoming) {
            Text(
                game.startMs?.let { IguaniTime.time(it) } ?: "Later", color = Color.White, fontSize = timeSize.sp,
                fontWeight = FontWeight.Black, maxLines = 1,
            )
        } else {
            BoxWithConstraints(contentAlignment = Alignment.Center) {
                val away = game.away?.score ?: "0"
                val home = game.home?.score ?: "0"
                // Shrink to the room we really have: a Black digit is ~0.66 em, the dash + gaps ~0.5 em + 20 dp.
                val chars = away.length + home.length
                val fit = ((maxWidth.value - 24f) / (chars * 0.66f + 0.5f)).toInt()
                val size = minOf(scoreSize, fit).coerceAtLeast(14)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(away, color = Color.White, fontSize = size.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
                    Text(
                        "–", color = Color(0xFF9A9EAA), fontSize = (size - 6).coerceAtLeast(10).sp, fontWeight = FontWeight.Light,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    Text(home, color = Color.White, fontSize = size.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
                }
            }
        }
        val status = listOfNotNull(
            game.detail.takeIf { it.isNotBlank() && !game.isUpcoming },
            game.network.takeIf { it.isNotBlank() }?.let { "on $it" },
        ).joinToString(" · ")
        if (status.isNotBlank()) {
            Text(
                status, color = Color(0xFFE8E9EE), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = statusWidth), textAlign = TextAlign.Center,
            )
        }
    }
}

/** UFC cards, races and games ESPN doesn't list: the worker's poster and the two sides, one per line. */
@Composable
private fun EventHeroBody(game: SportsGame, modifier: Modifier, posterWidth: Dp) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (game.poster != null) {
            AsyncImage(
                model = game.poster, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(posterWidth).height(posterWidth * 0.56f).clip(RoundedCornerShape(10.dp)),
            )
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            val parts = game.title.split(Regex("\\s+(?:vs\\.?|v|at|@)\\s+", RegexOption.IGNORE_CASE))
            if (parts.size == 2) {
                Text(parts[0], color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black, maxLines = 1,
                    softWrap = false, overflow = TextOverflow.Ellipsis)
                Text("vs  " + parts[1], color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black, maxLines = 1,
                    softWrap = false, overflow = TextOverflow.Ellipsis)
            } else {
                Text(game.title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Black, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
            }
            val sub = listOfNotNull(
                game.fighters.takeIf { it.size == 2 }?.let { "${it[0]} vs ${it[1]}" },
                game.league.takeIf { game.kind == "extra" },
                game.detail.takeIf { it.isNotBlank() && game.kind != "extra" },
            ).joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(sub, color = Color(0xFFE8E9EE), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Watch live (white when it plays), ★ Follow team / ★ Following X, Links · N. */
@Composable
private fun HeroButtons(game: SportsGame, followed: Set<String>, onWatch: () -> Unit, onFollow: () -> Unit) {
    HeroButton(sportsWatchLabel(game), primary = game.playable, onClick = onWatch)
    if (game.kind == "team" && game.away != null && game.home != null) {
        val names = listOf(game.away, game.home).filter { game.teamKey(it) in followed }.map { it.short.ifBlank { it.name } }
        HeroButton(if (names.isEmpty()) "★  Follow team" else "★  Following ${names.joinToString(" & ")}", primary = false, onClick = onFollow)
    }
    if (game.hasLinks && !game.isFinal) {
        HeroButton(if (game.links > 0) "Links · ${game.links}" else "Links", primary = false, onClick = onWatch)
    }
}

@Composable
private fun HeroButton(label: String, primary: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)
    val filled = primary || hovered
    Text(
        label,
        color = if (filled) Ink else Color.White,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .graphicsLayer { val s = if (hovered) 1.08f else 1f; scaleX = s; scaleY = s }
            .clip(shape)
            .background(if (filled) Color.White else Color(0x73000000))
            .then(if (hovered) Modifier.border(BorderStroke(3.dp, Color(0xFF3FD07A)), shape) else Modifier)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun FollowMenu(game: SportsGame, onDismiss: () -> Unit, onToggle: (key: String, name: String) -> Unit) {
    val teams = listOfNotNull(game.away, game.home)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF1B1D25)).padding(24.dp),
        ) {
            Text("Follow a team", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                "Their games show first everywhere, and under ★ My teams.", color = Color(0xFFB4B7C3), fontSize = 14.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            teams.forEach { t ->
                val key = game.teamKey(t)
                val on = SportsStore.isFollowed(key)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF2A2D37))
                        .clickable { onToggle(key, t.name) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Logo(t.logo, 30.dp)
                    Text(
                        if (on) "★  Unfollow ${t.name}" else "☆  Follow ${t.name}", color = Color.White,
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
