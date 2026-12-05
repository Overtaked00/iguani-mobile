package com.nuvio.app.features.iguani.livetv

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Colours and sizes are the TV app's (ui/screens/livetv/LiveTvScreen.kt), in dp / sp.
private val Green = Color(0xFF3E9B2E)
private val GreenText = Color(0xFF2C7A21)
private val LiveRed = Color(0xFFE6282F)
private val PageBg = Color(0xFF09090C)
private val ArtPanel = Color(0xFF20222C)
private val ChipBg = Color(0xFF22242C)
private val ChipHover = Color(0xFF3A3D48)
private val TileBg = Color(0xFF1C1E26)
private val TileBgFocusedCol = Color(0xFF24262F)
private val TileHover = Color(0xFF30333E)
private val MenuBg = Color(0xFF1B1D25)
private val MenuRowBg = Color(0xFF2A2D37)
private val Dark = Color(0xFF0C0C10)
private val SubText = Color(0xFFB4B7C3)
private val TuneGreen = Color(0xFF3DDC84)

/** Width from which the TV's column guide is drawn; below it, the phone list. */
private val WIDE_MIN = 840.dp

private val TUNE_STEPS = listOf(
    "Tuning in…",
    "Checking the best link…",
    "Starting the picture…",
    "Trying a backup link…",
    "Almost there…",
)

/**
 * iGuani Live TV, as on the TV app: "What's on Today" + category chips, then the channels. On a wide window
 * (≥ 840 dp: iPad, Mac) channels are COLUMNS (logo + number on top, a big white "on now" card, the next shows stacked
 * as dark tiles below; the column under the pointer, or the first one in view, is the "focused" one — wider, not
 * dimmed — like the TV's D-pad focus). On a phone, one channel per row with its next shows in a strip.
 *
 * Tap the now card: the channel plays (the best link is found and checked by itself, see [LiveTvTuner]).
 * Long-press the now card: favourite. Tap a later show: reminders, favourite, or choose a link by hand.
 */
@Composable
fun IguaniLiveTvScreen(modifier: Modifier = Modifier) {
    var guide by remember { mutableStateOf(LiveTvRepository.cached) }
    var failed by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(liveNowMs()) }
    var reloadTick by remember { mutableIntStateOf(0) }
    val storeVersion by LiveTvStore.version.collectAsState()

    LaunchedEffect(reloadTick) {
        failed = false
        // Stale-while-revalidate: the guide saved last time paints at once, the fresh one replaces it.
        if (guide == null) LiveTvRepository.diskCopy()?.let { guide = it }
        val slow = launch {
            delay(8_000)
            if (guide == null) failed = true
        }
        while (true) {
            val g = LiveTvRepository.load()
            slow.cancel()
            if (g != null) {
                guide = g
                failed = false
            } else {
                failed = guide == null
            }
            repeat(10) {
                now = liveNowMs()
                guide?.let { checkReminders(it, now) }
                delay(30_000)
            } // tick every 30 s, refresh every 5 min
        }
    }

    val g = guide
    var category by remember { mutableStateOf("All") }
    var menuFor by remember { mutableStateOf<Pair<LiveChannel, LiveProgram>?>(null) }
    var linksFor by remember { mutableStateOf<Pair<LiveChannel, List<LiveChannel>>?>(null) }
    var tuning by remember { mutableStateOf<LiveChannel?>(null) }
    var tuneJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val channels = remember(g, category, storeVersion) { if (g == null) emptyList() else liveChannelsFor(category, g.channels) }

    fun play(ch: LiveChannel, list: List<LiveChannel>) {
        tuneJob?.cancel()
        tuning = ch
        tuneJob = scope.launch {
            try {
                val ordered = LiveTvTuner.findLinks(ch)
                val pick = LiveTvTuner.autoPick(ch.id, ordered)
                if (pick == null) {
                    NuvioToastController.show("No working link for ${ch.name} right now. Try again in a minute.", 4_000L)
                } else {
                    LiveTvTuner.play(ch, list, pick, autoSelected = true)
                }
            } finally {
                if (tuning?.id == ch.id) tuning = null
            }
        }
    }

    fun toggleFavorite(ch: LiveChannel) {
        val on = LiveTvStore.toggleFavorite(ch.id)
        NuvioToastController.show(if (on) "★ ${ch.name} added to favorites" else "${ch.name} removed from favorites")
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().background(PageBg)) {
        val wide = maxWidth >= WIDE_MIN
        val listState = rememberLazyListState()
        var hovered by remember { mutableStateOf<Int?>(null) }
        val focusedIndex by remember(channels) {
            derivedStateOf { (hovered ?: listState.firstVisibleItemIndex).coerceIn(0, (channels.size - 1).coerceAtLeast(0)) }
        }
        LaunchedEffect(category) {
            hovered = null
            runCatching { listState.scrollToItem(0) }
        }

        if (wide) {
            // ambient background: the focused show's picture, blurred and darkened (never a blown-up logo)
            val focused = channels.getOrNull(focusedIndex)
            val ambient = focused?.nowProgram(now)?.ownImage(focused)
            if (ambient != null) {
                AsyncImage(
                    model = ambient,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().blur(60.dp).alpha(0.45f),
                )
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color(0x99090A0E), 0.6f to Color(0xDD090A0E), 1f to Color(0xFF090A0E))
                )
            )
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(
                start = if (wide) 48.dp else 0.dp,
                top = if (wide) 28.dp else 12.dp,
            )
        ) {
            if (wide) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Header(big = true)
                    Spacer(Modifier.width(36.dp))
                    Chips(category, PaddingValues(start = 8.dp, end = 48.dp, top = 6.dp, bottom = 6.dp)) { category = it }
                }
                Spacer(Modifier.height(18.dp))
            } else {
                Box(Modifier.padding(horizontal = 16.dp)) { Header(big = false) }
                Spacer(Modifier.height(10.dp))
                Chips(category, PaddingValues(horizontal = 16.dp, vertical = 4.dp)) { category = it }
                Spacer(Modifier.height(12.dp))
            }
            when {
                g == null && failed -> LoadFailed { reloadTick++ }
                g == null -> if (wide) GuideSkeleton() else PhoneSkeleton()
                channels.isEmpty() -> Message(
                    when (category) {
                        "Recent" -> "Channels you watch will show up here."
                        "★ Favorites" -> "Long-press a channel's card to add it to your favorites."
                        else -> "No channels in $category right now."
                    }
                )
                wide -> LazyRow(
                    state = listState,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(end = 120.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(channels, key = { _, c -> c.id }) { index, ch ->
                        ChannelColumn(
                            channel = ch,
                            now = now,
                            isFocusedColumn = index == focusedIndex,
                            onHover = { on -> if (on) hovered = index else if (hovered == index) hovered = null },
                            onPlay = { play(ch, channels) },
                            onFavorite = { toggleFavorite(ch) },
                            onLaterShow = { p -> menuFor = ch to p },
                            storeVersion = storeVersion,
                        )
                    }
                }
                else -> LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(bottom = 32.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(channels, key = { it.id }) { ch ->
                        PhoneChannelRow(
                            channel = ch,
                            now = now,
                            onPlay = { play(ch, channels) },
                            onFavorite = { toggleFavorite(ch) },
                            onLaterShow = { p -> menuFor = ch to p },
                            storeVersion = storeVersion,
                        )
                    }
                }
            }
        }

        tuning?.let { ch ->
            TuningOverlay(ch, now, wide) {
                tuneJob?.cancel()
                tuning = null
            }
        }
    }

    menuFor?.let { (ch, p) ->
        ReminderMenu(
            channel = ch,
            program = p,
            onDismiss = { menuFor = null },
            onChoice = { choice ->
                when (choice) {
                    0 -> if (LiveTvStore.hasReminder(ch.id, p.title, p.startMs)) {
                        // Removes this airing's reminder and an "every new episode" rule that covers it.
                        LiveTvStore.reminders()
                            .filter { it.channelId == ch.id && (it.startMs == p.startMs || (it.everyNew && it.title == p.title)) }
                            .forEach { LiveTvStore.removeReminder(it.key) }
                        NuvioToastController.show("Reminder removed", 3_500L)
                    } else {
                        LiveTvStore.addReminder(
                            LiveTvStore.Reminder(ch.id, ch.name, ch.num, p.title, p.startMs, everyNew = false, setAtMs = liveNowMs())
                        )
                        NuvioToastController.show(
                            "Reminder set · ${p.title} · ${liveTimeText(p.startMs)}\nI'll pop up 5 min before it starts (while Live TV is open)",
                            4_500L,
                        )
                    }
                    1 -> {
                        val on = LiveTvStore.toggleFollowShow(ch.id, ch.name, ch.num, p.title, p.startMs)
                        NuvioToastController.show(
                            if (on) "You'll get a reminder for new episodes of ${p.title}" else "Reminder removed",
                            4_000L,
                        )
                    }
                    2 -> toggleFavorite(ch)
                    3 -> linksFor = ch to channels
                }
                menuFor = null
            },
        )
    }

    linksFor?.let { (ch, list) ->
        LinkChooser(
            channel = ch,
            onDismiss = { linksFor = null },
            onPick = { stream ->
                linksFor = null
                LiveTvTuner.play(ch, list, stream, autoSelected = false)
            },
        )
    }
}

/** Pops a reminder 5 min before a reminded show (and for "every new episode" rules, before each NEW airing). */
private fun checkReminders(guide: LiveGuide, now: Long) {
    LiveTvStore.pruneOld(now)
    val soon = -60_000L..5 * 60_000L
    LiveTvStore.reminders().forEach { r ->
        val (airingKey, title, start, ch) = if (!r.everyNew) {
            if (r.startMs - now !in soon) return@forEach
            Quad(r.key, r.title, r.startMs, guide.channels.firstOrNull { it.id == r.channelId })
        } else {
            val ch = guide.channels.firstOrNull { it.id == r.channelId } ?: return@forEach
            val p = ch.programs.firstOrNull { it.title.equals(r.title, true) && it.isNew && it.startMs - now in soon }
                ?: return@forEach
            Quad("${r.channelId}|${p.startMs}", p.title, p.startMs, ch)
        }
        if (LiveTvStore.announced(airingKey)) return@forEach
        LiveTvStore.markAnnounced(airingKey)
        val where = "Ch ${ch?.num ?: r.channelNum} ${ch?.name ?: r.channelName}"
        val whenText = if (start <= now) "is on now" else "starts at ${liveTimeText(start)}"
        NuvioToastController.show("🔔 $title $whenText · $where", 6_000L)
    }
}

private data class Quad(val key: String, val title: String, val start: Long, val channel: LiveChannel?)

// ---------------------------------------------------------------- header + chips

@Composable
private fun Header(big: Boolean) {
    Column {
        Text("What's on", color = Color(0xFFC8CBD6), fontSize = if (big) 14.sp else 13.sp)
        Text("Today", color = Color.White, fontSize = if (big) 28.sp else 24.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Chips(category: String, padding: PaddingValues, onSelect: (String) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = padding) {
        items(LIVE_TV_CATEGORIES) { c ->
            LiveChip(label = c, selected = c == category) { onSelect(c) }
        }
    }
}

@Composable
private fun LiveChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .graphicsLayer {
                val s = if (hover) 1.05f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(if (selected) Color.White else if (hover) ChipHover else ChipBg)
            .then(if (hover) Modifier.border(2.dp, Color.White, shape) else Modifier)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) Dark else if (label == "Recent") Color(0xFFAEEABA) else Color(0xFFD7DAE4),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
        )
    }
}

// ---------------------------------------------------------------- loading / empty

/** Placeholder channel columns while the guide loads: grey rounded blocks under one shared alpha pulse. */
@Composable
private fun GuideSkeleton() {
    val alpha = skeletonAlpha()
    Row(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(6) { i ->
            Column(Modifier.width(if (i == 0) 240.dp else 180.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF22242C)))
                Box(Modifier.fillMaxWidth().height(if (i == 0) 250.dp else 230.dp).clip(RoundedCornerShape(22.dp)).background(Color(0xFF22242C)))
                repeat(3) { Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp)).background(TileBg)) }
            }
        }
    }
}

@Composable
private fun PhoneSkeleton() {
    val alpha = skeletonAlpha()
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp).graphicsLayer { this.alpha = alpha },
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        repeat(4) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.width(160.dp).height(24.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF22242C)))
                Box(Modifier.fillMaxWidth().height(118.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF22242C)))
                Box(Modifier.width(220.dp).height(56.dp).clip(RoundedCornerShape(16.dp)).background(TileBg))
            }
        }
    }
}

@Composable
private fun skeletonAlpha(): Float {
    val pulse = rememberInfiniteTransition(label = "skeleton")
    val alpha by pulse.animateFloat(0.35f, 0.7f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "skeletonAlpha")
    return alpha
}

/** The guide did not come in 8 s (or failed): a clear message and Try again. */
@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 110.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Couldn't load channels", color = Color(0xFFD7DAE4), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(16.dp))
        HoverPill("Try again", onRetry)
    }
}

@Composable
private fun HoverPill(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (hover) Color.White else MenuRowBg)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Text(
            label,
            color = if (hover) Dark else Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 26.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxWidth().padding(top = 120.dp, start = 24.dp, end = 24.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, color = SubText, fontSize = 20.sp, textAlign = TextAlign.Center)
    }
}

// ---------------------------------------------------------------- art

/**
 * A programme's picture. When it has none of its own (no img, or img is just the channel logo), the channel logo is
 * drawn centered on a dark panel at [logoFraction] of the panel height instead of cropped to fill; no logo either:
 * the channel name.
 */
@Composable
private fun ProgramArt(channel: LiveChannel, p: LiveProgram?, modifier: Modifier, logoFraction: Float, logoPadding: Dp) {
    val own = p?.ownImage(channel)
    if (own != null) {
        AsyncImage(model = own, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
        return
    }
    Box(modifier.background(ArtPanel).padding(logoPadding), contentAlignment = Alignment.Center) {
        val logo = channel.logo
        if (logo != null) {
            AsyncImage(
                model = logo,
                contentDescription = channel.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxHeight(logoFraction).fillMaxWidth(0.8f),
            )
        } else {
            Text(
                channel.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LiveBadge(modifier: Modifier = Modifier, small: Boolean = false) {
    Box(
        modifier.clip(RoundedCornerShape(8.dp)).background(LiveRed)
            .padding(horizontal = if (small) 7.dp else 10.dp, vertical = if (small) 2.dp else 4.dp)
    ) { Text("● LIVE", color = Color.White, fontSize = if (small) 10.sp else 12.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun ProgressLine(p: LiveProgram, now: Long, fontSize: Int = 13) {
    val frac = ((now - p.startMs).toFloat() / (p.endMs - p.startMs).coerceAtLeast(1)).coerceIn(0f, 1f)
    val left = ((p.endMs - now) / 60_000L).coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFFDDE0E6))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(Green))
        }
        Text("  $left min left", color = Color(0xFF3C3E46), fontSize = fontSize.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// ---------------------------------------------------------------- wide: channel columns

@Composable
private fun ChannelColumn(
    channel: LiveChannel,
    now: Long,
    isFocusedColumn: Boolean,
    onHover: (Boolean) -> Unit,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
    onLaterShow: (LiveProgram) -> Unit,
    storeVersion: Int,
) {
    val width by animateDpAsState(if (isFocusedColumn) 240.dp else 180.dp, label = "colWidth")
    val dim by animateFloatAsState(if (isFocusedColumn) 1f else 0.62f, label = "colDim")
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    LaunchedEffect(hover) { onHover(hover) }
    val cur = channel.nowProgram(now)
    val next = remember(channel, now) { channel.upNext(now, 40) } // the whole schedule we have (~14 h); the column scrolls
    val fav = remember(storeVersion, channel.id) { LiveTvStore.isFavorite(channel.id) }
    LazyColumn(
        modifier = Modifier.width(width).fillMaxHeight().hoverable(interaction),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            // channel logo + number · name
            Box(Modifier.fillMaxWidth().height(38.dp), contentAlignment = Alignment.Center) {
                if (channel.logo != null) {
                    AsyncImage(
                        model = channel.logo,
                        contentDescription = channel.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.height(32.dp).width(120.dp).alpha(if (isFocusedColumn) 1f else 0.7f),
                    )
                } else {
                    Text(channel.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
            Text(
                text = "${channel.num}  ·  ${if (fav) "★ " else ""}${channel.name}",
                color = if (isFocusedColumn) Color(0xFFE6E8F0) else Color(0xFF969AA6),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp),
            )
        }
        item {
            NowCard(channel, cur, now, isFocusedColumn, dim, onPlay, onFavorite)
            Spacer(Modifier.height(6.dp))
        }
        items(next, key = { it.startMs }) { p ->
            UpNextTile(p, isFocusedColumn, dim, channel, storeVersion, Modifier.fillMaxWidth()) { onLaterShow(p) }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NowCard(
    channel: LiveChannel,
    p: LiveProgram?,
    now: Long,
    isFocusedColumn: Boolean,
    dim: Float,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .height(if (isFocusedColumn) 250.dp else 230.dp)
            .graphicsLayer {
                val s = if (hover) 1.02f else 1f
                scaleX = s
                scaleY = s
                alpha = dim
            }
            .then(if (hover) Modifier.border(4.dp, Color.White, shape) else Modifier)
            .clip(shape)
            .background(Color.White)
            .hoverable(interaction)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onPlay, onLongClick = onFavorite)
    ) {
        Box(Modifier.fillMaxWidth().height(if (isFocusedColumn) 120.dp else 108.dp)) {
            ProgramArt(channel, p, Modifier.fillMaxSize(), logoFraction = 0.45f, logoPadding = 16.dp)
            LiveBadge(Modifier.padding(12.dp))
            if (hover || isFocusedColumn) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(12.dp).clip(RoundedCornerShape(18.dp)).background(Green)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) { Text("▶  Watch", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 12.dp)) {
            if (p != null) {
                val started = p.startMs <= now
                Text(
                    if (started) "${liveTimeShort(p.startMs)} – ${liveTimeText(p.endMs)}" else "Starts ${liveTimeText(p.startMs)}",
                    color = GreenText, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
                Text(
                    p.title, color = Dark, fontSize = if (isFocusedColumn) 16.sp else 14.sp,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val line = p.sub ?: p.desc
                if (line != null) {
                    Text(
                        line, color = Color(0xFF555863), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (started) ProgressLine(p, now)
            } else {
                Text(channel.name, color = Dark, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Text("Live channel", color = Color(0xFF555863), fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun UpNextTile(
    p: LiveProgram,
    isFocusedColumn: Boolean,
    dim: Float,
    channel: LiveChannel,
    storeVersion: Int,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val reminded = remember(storeVersion, p.startMs) { LiveTvStore.hasReminder(channel.id, p.title, p.startMs) }
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Row(
        modifier
            .height(56.dp)
            .graphicsLayer {
                val s = if (hover) 1.02f else 1f
                scaleX = s
                scaleY = s
                alpha = dim
            }
            .then(if (hover) Modifier.border(3.dp, Color.White, shape) else Modifier)
            .clip(shape)
            .background(if (hover) TileHover else if (isFocusedColumn) TileBgFocusedCol else TileBg)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (p.img != null || channel.logo != null) {
            ProgramArt(
                channel, p, Modifier.width(70.dp).fillMaxHeight().clip(RoundedCornerShape(10.dp)),
                logoFraction = 0.6f, logoPadding = 4.dp,
            )
            Spacer(Modifier.width(12.dp))
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f)) {
            Text((if (reminded) "🔔 " else "") + liveTimeText(p.startMs), color = SubText, fontSize = 13.sp, maxLines = 1)
            Text(p.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (p.isNew) {
            Box(Modifier.clip(RoundedCornerShape(7.dp)).background(Green).padding(horizontal = 8.dp, vertical = 3.dp)) {
                Text("NEW", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ---------------------------------------------------------------- phone: one channel per row

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneChannelRow(
    channel: LiveChannel,
    now: Long,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
    onLaterShow: (LiveProgram) -> Unit,
    storeVersion: Int,
) {
    val p = channel.nowProgram(now)
    val next = remember(channel, now) { channel.upNext(now, 12) }
    val fav = remember(storeVersion, channel.id) { LiveTvStore.isFavorite(channel.id) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp).height(30.dp), verticalAlignment = Alignment.CenterVertically) {
            if (channel.logo != null) {
                AsyncImage(
                    model = channel.logo, contentDescription = channel.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.height(26.dp).width(64.dp),
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(
                "${channel.num}  ·  ${if (fav) "★ " else ""}${channel.name}",
                color = Color(0xFFE6E8F0), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        // the white "on now" card, laid on its side
        val shape = RoundedCornerShape(18.dp)
        Row(
            Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .height(118.dp)
                .clip(shape)
                .background(Color.White)
                .combinedClickable(onClick = onPlay, onLongClick = onFavorite)
        ) {
            Box(Modifier.width(132.dp).fillMaxHeight()) {
                ProgramArt(channel, p, Modifier.fillMaxSize(), logoFraction = 0.4f, logoPadding = 10.dp)
                LiveBadge(Modifier.padding(8.dp), small = true)
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (p != null) {
                    val started = p.startMs <= now
                    Text(
                        if (started) "${liveTimeShort(p.startMs)} – ${liveTimeText(p.endMs)}" else "Starts ${liveTimeText(p.startMs)}",
                        color = GreenText, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    )
                    Text(
                        p.title, color = Dark, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
                    )
                    val line = p.sub ?: p.desc
                    if (line != null) {
                        Text(
                            line, color = Color(0xFF555863), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (started) ProgressLine(p, now, fontSize = 12)
                } else {
                    Text(channel.name, color = Dark, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                    Text("Live channel", color = Color(0xFF555863), fontSize = 12.sp)
                    Spacer(Modifier.weight(1f))
                }
            }
            Box(Modifier.fillMaxHeight().padding(end = 12.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(50)).background(Green),
                    contentAlignment = Alignment.Center,
                ) { Text("▶", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            }
        }
        if (next.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(next, key = { it.startMs }) { np ->
                    UpNextTile(np, isFocusedColumn = true, dim = 1f, channel = channel, storeVersion = storeVersion,
                        modifier = Modifier.width(230.dp)) { onLaterShow(np) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- tuning in

/** Full-screen "tuning in" view while a channel's best link is found and checked (the TV's LiveTvTuningScreen). */
@Composable
private fun TuningOverlay(channel: LiveChannel, now: Long, wide: Boolean, onCancel: () -> Unit) {
    val program = remember(channel.id) { channel.nowProgram(now) }
    var step by remember(channel.id) { mutableIntStateOf(0) }
    LaunchedEffect(channel.id) {
        while (step < TUNE_STEPS.size - 1) {
            delay(2_500)
            step++
        }
    }
    val sweep = rememberInfiniteTransition(label = "tune")
    val x by sweep.animateFloat(0f, 1f, infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart), label = "x")
    Box(
        Modifier.fillMaxSize().background(PageBg)
            // swallow taps on the guide underneath
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        program?.ownImage(channel)?.let {
            AsyncImage(
                model = it, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(50.dp).alpha(0.35f),
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(Color(0x66090A0E), Color(0xF2090A0E)))))
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            if (channel.logo != null) {
                AsyncImage(
                    model = channel.logo, contentDescription = channel.name, contentScale = ContentScale.Fit,
                    modifier = Modifier.height(72.dp).width(220.dp),
                )
                Spacer(Modifier.height(18.dp))
            }
            Text("${channel.num}  ·  ${channel.name}", color = SubText, fontSize = 16.sp)
            if (program != null) {
                Text(
                    program.title, color = Color.White, fontSize = if (wide) 28.sp else 22.sp, fontWeight = FontWeight.Bold,
                    maxLines = if (wide) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp).widthIn(max = 640.dp),
                )
            }
            Spacer(Modifier.height(28.dp))
            Box(Modifier.width(280.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                Box(
                    Modifier.fillMaxHeight().width(90.dp)
                        .offset(x = (280 + 90).dp * x - 90.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(TuneGreen)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(TUNE_STEPS[step], color = Color(0xFFC8CBD6), fontSize = 14.sp)
            Spacer(Modifier.height(36.dp))
            HoverPill("Cancel", onCancel)
        }
    }
}

// ---------------------------------------------------------------- menus

@Composable
private fun ReminderMenu(channel: LiveChannel, program: LiveProgram, onDismiss: () -> Unit, onChoice: (Int) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MenuBg).padding(24.dp)
        ) {
            Text(program.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2)
            Text(
                "${liveTimeText(program.startMs)}  ·  Ch ${channel.num} ${channel.name}", color = SubText, fontSize = 15.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
            )
            val reminded = remember { LiveTvStore.hasReminder(channel.id, program.title, program.startMs) }
            val options = listOf(
                if (reminded) "🔕  Remove reminder" else "🔔  Remind me",
                if (LiveTvStore.followsShow(channel.id, program.title)) "🔕  Stop new-episode reminders" else "🔁  Remind me of new episodes",
                if (LiveTvStore.isFavorite(channel.id)) "★  Remove channel from favorites" else "★  Favorite channel",
                "🔗  Choose a link for ${channel.name}",
            )
            options.forEachIndexed { i, label ->
                MenuRow(label) { onChoice(i) }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, detail: String? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (hover) Color.White else MenuRowBg)
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(label, color = if (hover) Dark else Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
        if (!detail.isNullOrBlank()) {
            Text(detail, color = if (hover) Color(0xFF3C3E46) else SubText, fontSize = 13.sp, maxLines = 2,
                modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/**
 * "Choose a link": the channel's links condensed like the TV's link panel (one best link per quality tier first, the
 * rest behind "More links (N)"); picking one plays it.
 */
@Composable
private fun LinkChooser(channel: LiveChannel, onDismiss: () -> Unit, onPick: (StreamItem) -> Unit) {
    var rows by remember(channel.id) { mutableStateOf<List<LiveLinkRow>?>(null) }
    var expanded by remember(channel.id) { mutableStateOf(false) }
    LaunchedEffect(channel.id) {
        rows = liveLinkRows(channel.id, LiveTvTuner.findLinks(channel))
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = 620.dp)
                .clip(RoundedCornerShape(22.dp)).background(MenuBg).padding(24.dp)
        ) {
            val list = rows
            Text(
                if (list.isNullOrEmpty()) "Links" else "Links · ${list.size}",
                color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            )
            Text("Ch ${channel.num} ${channel.name}", color = SubText, fontSize = 15.sp, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
            when {
                list == null -> Text("Finding links…", color = Color(0xFFC8CBD6), fontSize = 15.sp, modifier = Modifier.padding(vertical = 12.dp))
                list.isEmpty() -> Text("No link for this channel right now", color = Color(0xFFC8CBD6), fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 12.dp))
                else -> {
                    val primary = list.filter { it.primary }
                    val more = list.size - primary.size
                    val visible = if (expanded || more == 0) list else primary
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(visible.size) { i ->
                            val row = visible[i]
                            MenuRow(row.name, row.detail) { onPick(row.stream) }
                        }
                        if (!expanded && more > 0) {
                            item { MenuRow("More links ($more)", "Other links for this channel") { expanded = true } }
                        }
                    }
                }
            }
        }
    }
}
