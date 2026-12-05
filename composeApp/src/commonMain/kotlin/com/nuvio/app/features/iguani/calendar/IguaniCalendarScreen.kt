package com.nuvio.app.features.iguani.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.iguani.IguaniTime
import com.nuvio.app.features.iguani.rememberIguaniOpenMeta
import com.nuvio.app.features.iguani.sports.SPORTS_META_TYPE
import com.nuvio.app.features.iguani.sports.SportsGame
import com.nuvio.app.features.iguani.sports.SportsRepository
import com.nuvio.app.features.iguani.sports.SportsStore
import com.nuvio.app.features.notifications.EpisodeReleaseNotificationsRepository
import kotlinx.coroutines.launch

private enum class CalView(val label: String) { WEEK("Week"), LIST("List"), MONTH("Month") }

private enum class CalFilter(val label: String) { ALL("All"), SHOWS("Shows"), GAMES("Games") }

private val TV_CONTENT_WIDTH = 885.dp
private val WIDE_BREAKPOINT = 840.dp
private const val WEEK_CARDS_ACROSS = 4

/** Everything the three views need, built once per change. */
private class CalModel(
    val today: Long,
    val items: List<CalendarItem>,
    val games: List<SportsGame>,
    val gamesByDay: Map<Long, List<SportsGame>>,
    val bells: Set<String>,
    val reminders: Set<String>,
)

/**
 * iGuani Calendar, as on the TV: "Calendar — Times in Detroit (EST)" with a Week / List / Month toggle; followed
 * shows' episodes (library + recently watched series) and the followed teams' games of the next 7 days, game
 * reminders on top, bells per show, "Nothing followed yet" when there is nothing to follow.
 *
 * Wide windows (≥ 840 dp) draw the TV layout at the TV's dp sizes scaled to the window (week hero + 4-across day
 * shelves, list + side panel, month grid + day panel); phones get stacked versions. Tap opens the show (or a live
 * game) like the rest of the app; a long press shows the calendar options (open, remind, hide).
 */
@Composable
fun IguaniCalendarScreen(modifier: Modifier = Modifier) {
    val openMeta = rememberIguaniOpenMeta()
    val state by CalendarRepository.state.collectAsState()
    val schedule by FollowedTeamSchedule.games.collectAsState()
    val storeVersion by SportsStore.version.collectAsState()
    val prefsVersion by CalendarPrefs.version.collectAsState()
    var view by rememberSaveable { mutableStateOf(CalView.WEEK) }
    var options by remember { mutableStateOf<CalendarItem?>(null) }

    LaunchedEffect(Unit) {
        if (SportsRepository.cached == null) SportsRepository.load()
        CalendarRepository.refresh()
    }
    LaunchedEffect(storeVersion) { FollowedTeamSchedule.refresh() }

    val model = remember(state, schedule, storeVersion, prefsVersion) {
        val hidden = CalendarPrefs.hidden()
        val items = state.items.filter { it.showKey !in hidden }
        CalModel(
            today = IguaniTime.today(),
            items = items,
            games = schedule,
            gamesByDay = schedule.filter { it.startMs != null }.groupBy { IguaniTime.epochDay(it.startMs!!) },
            bells = CalendarPrefs.bells(),
            reminders = SportsStore.reminders(),
        )
    }

    val openItem: (CalendarItem) -> Unit = { openMeta(it.showType, it.showId, it.name) }
    val openGame: (SportsGame) -> Unit = { g ->
        FollowedTeamSchedule.press(g) { board -> board.streamId?.let { openMeta(SPORTS_META_TYPE, it, board.title) } }
    }
    val toggleBell: (CalendarItem) -> Unit = { item ->
        val on = CalendarPrefs.toggleBell(item.showKey)
        val alertsOff = !EpisodeReleaseNotificationsRepository.uiState.value.isEnabled
        NuvioToastController.show(
            when {
                !on -> "Reminders off for ${item.name}"
                alertsOff -> "🔔 ${item.name} · turn on new-episode notifications in Settings to get alerts"
                else -> "🔔 We'll remind you about new episodes of ${item.name}"
            },
        )
    }

    BoxWithConstraints(modifier.fillMaxSize().background(CalColors.Background)) {
        val wide = maxWidth >= WIDE_BREAKPOINT
        val density = LocalDensity.current
        val scale = if (wide) (maxWidth / (TV_CONTENT_WIDTH * 0.75f)).coerceIn(1f, 1.6f) else 1f
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, density.fontScale)) {
            Column(
                Modifier.fillMaxSize()
                    .then(if (wide) Modifier.padding(start = 48.dp, end = 48.dp, top = 24.dp) else Modifier.statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp)),
            ) {
                CalendarHeader(view = view, wide = wide, onView = { view = it })
                Spacer(Modifier.height(if (wide) 16.dp else 12.dp))
                RemindersStrip(model, onGame = openGame)
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when (state.phase) {
                        CalendarPhase.READY -> when (view) {
                            CalView.WEEK -> WeekView(model, wide, onOpen = openItem, onOptions = { options = it }, onGame = openGame)
                            CalView.LIST -> ListView(model, wide, onOpen = openItem, onBell = toggleBell, onOptions = { options = it })
                            CalView.MONTH -> MonthView(model, wide, onOpen = openItem, onBell = toggleBell, onOptions = { options = it }, onGame = openGame)
                        }
                        else -> StateMessage(state)
                    }
                }
            }
        }
    }

    options?.let { item ->
        CalendarOptionsDialog(
            item = item,
            bell = item.showKey in model.bells,
            onDismiss = { options = null },
            onOpen = { options = null; openItem(item) },
            onBell = { options = null; toggleBell(item) },
            onHide = {
                options = null
                CalendarPrefs.hide(item.showKey)
                NuvioToastController.show("${item.name} hidden from the Calendar")
            },
        )
    }
}

// ------------------------------------------------------------------------------------------------ header / states

@Composable
private fun CalendarHeader(view: CalView, wide: Boolean, onView: (CalView) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                "Calendar", color = CalColors.TextPrimary, fontSize = if (wide) 26.sp else 28.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp,
            )
            Text(
                "Times in ${IguaniTime.zoneLabel()}", color = CalColors.TextSecondary, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 6.dp)) {
            CalView.entries.forEach { mode ->
                CalPill(mode.label, selected = mode == view, fontSize = if (wide) 14.sp else 13.sp) { onView(mode) }
            }
        }
    }
}

@Composable
private fun StateMessage(state: CalendarState) {
    when (state.phase) {
        CalendarPhase.LOADING -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = CalColors.Accent)
        }
        CalendarPhase.BUILDING -> Column(
            Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(color = CalColors.Accent)
            Spacer(Modifier.height(14.dp))
            Text("Finding dates for your shows…", color = CalColors.TextSecondary, fontSize = 14.sp)
            if (state.remaining > 0) {
                Text(
                    if (state.remaining == 1) "1 show left" else "${state.remaining} shows left",
                    color = CalColors.TextTertiary, fontSize = 12.sp,
                )
            }
        }
        CalendarPhase.NOTHING_FOLLOWED -> EmptyState("Nothing followed yet", "Shows you watch or save will appear here")
        CalendarPhase.ALL_QUIET -> EmptyState(
            "All quiet", "Nothing new from your shows in the next ${CalendarRepository.DAYS_SHOWN} days",
        )
        CalendarPhase.READY -> Unit
    }
}

/** The TV's EmptyScreenState: a big grey calendar icon, title and a line under it. */
@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().height(320.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = Color(0xFF7A7A7A), modifier = Modifier.size(80.dp))
        Spacer(Modifier.height(24.dp))
        Text(title, color = CalColors.TextPrimary, fontSize = 22.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, color = CalColors.TextSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
    }
}

/** "My reminders": games the viewer asked to be reminded about, soonest first; nothing when there are none. */
@Composable
private fun RemindersStrip(model: CalModel, onGame: (SportsGame) -> Unit) {
    val board = SportsRepository.cached?.games.orEmpty()
    val list = remember(model) {
        (model.games + board).distinctBy { it.id }
            .filter { it.id in model.reminders && !it.isFinal }
            .sortedBy { it.startMs ?: Long.MAX_VALUE }
    }
    if (list.isEmpty()) return
    Column(Modifier.padding(bottom = 12.dp)) {
        Text("My reminders", color = CalColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
            items(list, key = { it.id }) { g -> GameReminderCard(g, reminded = true) { onGame(g) } }
        }
    }
}

// ------------------------------------------------------------------------------------------------ week

@Composable
private fun WeekView(
    model: CalModel,
    wide: Boolean,
    onOpen: (CalendarItem) -> Unit,
    onOptions: (CalendarItem) -> Unit,
    onGame: (SportsGame) -> Unit,
) {
    var weekStart by rememberSaveable { mutableLongStateOf(IguaniTime.weekStart(model.today)) }
    var filter by rememberSaveable { mutableStateOf(CalFilter.ALL) }
    var heroKey by remember { mutableStateOf<String?>(null) }
    val days = (0 until 7).map { weekStart + it }
    val itemsByDay = remember(model, filter, weekStart) {
        if (filter == CalFilter.GAMES) emptyMap() else model.items.filter { it.day in days.first()..days.last() }.groupBy { it.day }
    }
    val gamesByDay = if (filter == CalFilter.SHOWS) emptyMap() else model.gamesByDay
    val shelves = days.filter { !itemsByDay[it].isNullOrEmpty() || !gamesByDay[it].isNullOrEmpty() }
    val weekItems = shelves.flatMap { itemsByDay[it].orEmpty() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val hero = weekItems.firstOrNull { it.key == heroKey }
        ?: weekItems.firstOrNull { it.day >= model.today } ?: weekItems.firstOrNull()

    Box(Modifier.fillMaxSize()) {
        if (wide && hero != null) PageBackdrop(hero.backdrop ?: hero.still)
        Column(Modifier.fillMaxSize()) {
            WeekStrip(
                days = days, today = model.today, wide = wide, filter = filter,
                dots = { day -> (itemsByDay[day]?.size ?: 0) + (gamesByDay[day]?.size ?: 0) },
                onShift = { weekStart += it * 7; heroKey = null },
                onDay = { day ->
                    val index = shelves.indexOfFirst { it >= day }.takeIf { it >= 0 } ?: shelves.lastIndex
                    if (index >= 0) scope.launch { listState.animateScrollToItem(index) }
                },
                onFilter = { filter = it },
            )
            Spacer(Modifier.height(12.dp))
            if (wide && hero != null) {
                WeekHero(hero, model.today)
                Spacer(Modifier.height(12.dp))
            }
            if (shelves.isEmpty()) {
                Text("Nothing this week", color = CalColors.TextSecondary, fontSize = 16.sp, modifier = Modifier.padding(top = 24.dp))
                return@Column
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val gap = 14.dp
                val across = if (wide) WEEK_CARDS_ACROSS.toFloat() else 1.6f
                val cardWidth = (maxWidth - gap * (across - 1f)) / across
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(bottom = 120.dp),
                ) {
                    items(shelves, key = { it }) { day ->
                        DayShelf(
                            day = day, today = model.today, items = itemsByDay[day].orEmpty(),
                            games = gamesByDay[day].orEmpty(), cardWidth = cardWidth, gap = gap,
                            bells = model.bells, reminders = model.reminders,
                            onHover = { heroKey = it.key }, onOpen = onOpen, onOptions = onOptions, onGame = onGame,
                        )
                    }
                }
            }
        }
    }
}

/** The TV's Original look draws the focused title's backdrop at the top right, fading into the page. */
@Composable
private fun PageBackdrop(url: String?) {
    if (url.isNullOrBlank()) return
    val bg = CalColors.Background
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.align(Alignment.TopEnd).fillMaxWidth(0.72f).fillMaxHeight(0.72f)) {
            CalArt(url, null, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg, 0.45f to bg.copy(alpha = 0.55f), 1f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to bg)))
        }
    }
}

@Composable
private fun WeekStrip(
    days: List<Long>,
    today: Long,
    wide: Boolean,
    filter: CalFilter,
    dots: (Long) -> Int,
    onShift: (Int) -> Unit,
    onDay: (Long) -> Unit,
    onFilter: (CalFilter) -> Unit,
) {
    val chips: @Composable () -> Unit = {
        RoundButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft) { onShift(-1) }
        days.forEach { day ->
            val isToday = day == today
            val shape = RoundedCornerShape(10.dp)
            CalSurface(modifier = Modifier.width(if (wide) 54.dp else 38.dp), shape = shape, onClick = { onDay(day) }) { hovered ->
                Column(
                    Modifier.fillMaxWidth()
                        .background(
                            when {
                                hovered -> CalColors.Focus
                                isToday -> CalColors.Accent.copy(alpha = 0.16f)
                                else -> CalColors.Card.copy(alpha = 0.8f)
                            },
                        )
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (isToday) "Today" else IguaniTime.weekdayShort(day),
                        color = if (isToday) CalColors.Accent else CalColors.TextSecondary,
                        fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(IguaniTime.ymd(day).day.toString(), color = CalColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.height(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        repeat(dots(day).coerceAtMost(3)) {
                            Box(Modifier.size(4.dp).clip(CircleShape).background(CalColors.TextPrimary.copy(alpha = 0.8f)))
                        }
                    }
                }
            }
        }
        RoundButton(Icons.AutoMirrored.Filled.KeyboardArrowRight) { onShift(1) }
    }
    val filters: @Composable () -> Unit = {
        CalFilter.entries.forEach { option -> CalPill(option.label, selected = option == filter, fontSize = 14.sp) { onFilter(option) } }
    }
    if (wide) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            chips()
            Spacer(Modifier.width(16.dp))
            filters()
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) { chips() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { filters() }
        }
    }
}

@Composable
private fun RoundButton(icon: ImageVector, size: Dp = 32.dp, tint: Color = CalColors.TextPrimary, onClick: () -> Unit) {
    CalSurface(modifier = Modifier.size(size), shape = CircleShape, hoverScale = 1.1f, onClick = onClick) { hovered ->
        Box(Modifier.fillMaxSize().background(if (hovered) CalColors.Focus else CalColors.Card), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.6f))
        }
    }
}

/** The hovered title's logo, episode, when / where / rating, and summary, the way the TV's Week hero shows it. */
@Composable
private fun WeekHero(item: CalendarItem, today: Long) {
    Column(Modifier.width(560.dp)) {
        CalLogo(item.logo, item.name, 48.dp, 300.dp, 26.sp)
        Spacer(Modifier.height(8.dp))
        Text(item.line.ifEmpty { item.name }, color = CalColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        CalMetaLine(item, today, 13.sp)
        Spacer(Modifier.height(6.dp))
        Text(item.overview.orEmpty(), color = CalColors.TextSecondary, fontSize = 13.sp, lineHeight = 19.sp,
            minLines = 3, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DayShelf(
    day: Long,
    today: Long,
    items: List<CalendarItem>,
    games: List<SportsGame>,
    cardWidth: Dp,
    gap: Dp,
    bells: Set<String>,
    reminders: Set<String>,
    onHover: (CalendarItem) -> Unit,
    onOpen: (CalendarItem) -> Unit,
    onOptions: (CalendarItem) -> Unit,
    onGame: (SportsGame) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        DayHeading(day, today)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(gap), contentPadding = PaddingValues(vertical = 6.dp)) {
            items(items, key = { it.key }) { item ->
                Column(Modifier.width(cardWidth)) {
                    CalSurface(
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                        shape = RoundedCornerShape(12.dp),
                        onHover = { onHover(item) },
                        onLongClick = { onOptions(item) },
                        onClick = { onOpen(item) },
                    ) { _ ->
                        CalArtTile(item, bell = item.showKey in bells, modifier = Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        item.line.ifEmpty { item.name }, color = if (item.watched) CalColors.TextSecondary else CalColors.TextPrimary,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    val sub = listOfNotNull(if (item.timeMs == null) "Time not announced" else null, item.network).joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Text(sub, color = CalColors.TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            items(games, key = { "game|${it.id}" }) { g ->
                GameReminderCard(g, reminded = g.id in reminders) { onGame(g) }
            }
        }
    }
}

@Composable
private fun DayHeading(day: Long, today: Long, topPad: Dp = 0.dp) {
    val (main, hint) = when (day) {
        today -> "Today" to IguaniTime.shortDate(day)
        today + 1 -> "Tomorrow" to IguaniTime.shortDate(day)
        else -> IguaniTime.longDate(day) to null
    }
    Row(Modifier.padding(top = topPad, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        Text(main, color = CalColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        hint?.let { Text(it, color = CalColors.TextSecondary, fontSize = 13.sp, maxLines = 1) }
    }
}

// ------------------------------------------------------------------------------------------------ list

private sealed class ListEntry(val key: String) {
    class Header(val title: String, val hint: String?) : ListEntry("h:$title")
    class Item(val item: CalendarItem) : ListEntry(item.key)
}

private fun listEntries(model: CalModel): List<ListEntry> = buildList {
    val today = model.today
    val inDays = model.items.filter { !it.later }
    fun section(title: String, hint: String?, items: List<CalendarItem>) {
        if (items.isEmpty()) return
        add(ListEntry.Header(title, hint))
        items.forEach { add(ListEntry.Item(it)) }
    }
    section("Just aired", "Past ${CalendarRepository.JUST_AIRED_DAYS} days", inDays.filter { it.day < today }.sortedByDescending { it.day })
    section("Today", IguaniTime.shortDate(today), inDays.filter { it.day == today })
    section("Tomorrow", IguaniTime.shortDate(today + 1), inDays.filter { it.day == today + 1 })
    inDays.filter { it.day > today + 1 }.groupBy { it.day }.entries.sortedBy { it.key }.forEach { (day, items) ->
        section(IguaniTime.longDate(day), null, items)
    }
    section("Later", "Next known date for each show", model.items.filter { it.later })
}

@Composable
private fun ListView(
    model: CalModel,
    wide: Boolean,
    onOpen: (CalendarItem) -> Unit,
    onBell: (CalendarItem) -> Unit,
    onOptions: (CalendarItem) -> Unit,
) {
    val entries = remember(model) { listEntries(model) }
    var focusKey by remember { mutableStateOf<String?>(null) }
    if (entries.isEmpty()) {
        Text("Nothing coming up", color = CalColors.TextSecondary, fontSize = 16.sp, modifier = Modifier.padding(top = 24.dp))
        return
    }
    val rows = entries.filterIsInstance<ListEntry.Item>().map { it.item }
    val focus = rows.firstOrNull { it.key == focusKey } ?: rows.firstOrNull { it.day >= model.today } ?: rows.first()
    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(if (wide) 0.62f else 1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            contentPadding = PaddingValues(bottom = 120.dp),
        ) {
            items(entries, key = { it.key }) { entry ->
                when (entry) {
                    is ListEntry.Header -> Row(
                        Modifier.fillMaxWidth().padding(start = 6.dp, top = 12.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom,
                    ) {
                        Text(entry.title, color = CalColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        entry.hint?.let { Text(it, color = CalColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    is ListEntry.Item -> ListRow(
                        item = entry.item, today = model.today, wide = wide, bell = entry.item.showKey in model.bells,
                        onHover = { focusKey = entry.item.key }, onOpen = onOpen, onBell = onBell, onOptions = onOptions,
                    )
                }
            }
        }
        if (wide) {
            Spacer(Modifier.width(24.dp))
            SidePanel(
                item = focus, today = model.today, bell = focus.showKey in model.bells,
                next = rows.filter { it.showKey == focus.showKey && it.day > focus.day }.take(3),
                onOpen = onOpen, onBell = onBell,
                modifier = Modifier.weight(0.38f).fillMaxHeight().padding(bottom = 32.dp),
            )
        }
    }
}

@Composable
private fun ListRow(
    item: CalendarItem,
    today: Long,
    wide: Boolean,
    bell: Boolean,
    onHover: () -> Unit,
    onOpen: (CalendarItem) -> Unit,
    onBell: (CalendarItem) -> Unit,
    onOptions: (CalendarItem) -> Unit,
) {
    val alpha = if (item.watched) 0.6f else 1f
    val time = when {
        item.later -> IguaniTime.yearDate(item.day)
        item.day < today -> item.timeMs?.let { IguaniTime.time(it) } ?: IguaniTime.shortDate(item.day)
        else -> item.timeMs?.let { IguaniTime.time(it) } ?: "Time not announced"
    }
    val quiet = item.timeMs == null && !item.later
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CalSurface(
            modifier = Modifier.weight(1f).heightIn(min = 58.dp),
            shape = RoundedCornerShape(8.dp),
            hoverScale = 1.02f,
            onHover = onHover,
            onLongClick = { onOptions(item) },
            onClick = { onOpen(item) },
        ) { hovered ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 58.dp).background(if (hovered) CalColors.Focus else Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CalArt(item.backdrop, item.poster, Modifier.size(if (wide) 80.dp else 72.dp, if (wide) 45.dp else 40.dp).alpha(alpha).clip(RoundedCornerShape(6.dp)))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).alpha(alpha)) {
                    Text(item.name, color = CalColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (item.line.isNotEmpty()) {
                        Text(item.line, color = CalColors.TextSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Column(Modifier.width(if (wide) 112.dp else 92.dp).padding(start = 8.dp), horizontalAlignment = Alignment.End) {
                    Text(
                        time, color = if (quiet) CalColors.TextTertiary else CalColors.TextPrimary,
                        fontSize = if (quiet) 12.sp else 14.sp, fontWeight = if (quiet) FontWeight.Normal else FontWeight.SemiBold,
                        textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Box(Modifier.width(44.dp), contentAlignment = Alignment.CenterEnd) {
            when {
                item.watched -> Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Check, contentDescription = "Watched", tint = CalColors.Accent, modifier = Modifier.size(18.dp))
                }
                item.day >= today -> RoundButton(
                    if (bell) Icons.Default.Notifications else Icons.Default.NotificationsNone, size = 36.dp,
                    tint = if (bell) CalColors.Accent else CalColors.TextTertiary,
                ) { onBell(item) }
            }
        }
    }
}

@Composable
private fun SidePanel(
    item: CalendarItem,
    today: Long,
    bell: Boolean,
    next: List<CalendarItem>,
    onOpen: (CalendarItem) -> Unit,
    onBell: (CalendarItem) -> Unit,
    modifier: Modifier,
) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(CalColors.Card).verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().height(140.dp)) {
            CalArt(item.still ?: item.backdrop, item.poster, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(calendarArtScrim()))
            CalLogo(item.logo, item.name, 36.dp, 220.dp, 22.sp, Modifier.align(Alignment.BottomStart).padding(12.dp))
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(calendarWhenLine(item, today), color = CalColors.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.line.ifEmpty { item.name }, color = CalColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(item.network, item.runtime, item.rating?.let { "★ $it" }, item.genre)
            if (meta.isNotEmpty()) {
                Text(meta.joinToString(" · "), color = CalColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            item.overview?.let {
                Text(it, color = CalColors.TextSecondary, fontSize = 14.sp, maxLines = if (next.isEmpty()) 5 else 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CalPill("Open show", selected = false) { onOpen(item) }
                if (item.day >= today) {
                    RoundButton(
                        if (bell) Icons.Default.Notifications else Icons.Default.NotificationsNone, size = 36.dp,
                        tint = if (bell) CalColors.Accent else CalColors.TextPrimary,
                    ) { onBell(item) }
                }
            }
            if (next.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("Next from ${item.name}", color = CalColors.TextSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                next.forEach { n ->
                    CalSurface(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), shape = RoundedCornerShape(8.dp), hoverScale = 1.02f, onClick = { onOpen(n) }) { hovered ->
                        Row(
                            Modifier.fillMaxWidth().background(if (hovered) CalColors.Focus else Color.Transparent).padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CalArt(n.still ?: n.backdrop, n.poster, Modifier.size(72.dp, 40.dp).clip(RoundedCornerShape(6.dp)))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(n.line, color = CalColors.TextPrimary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(calendarWhenLine(n, today), color = CalColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ month

@Composable
private fun MonthView(
    model: CalModel,
    wide: Boolean,
    onOpen: (CalendarItem) -> Unit,
    onBell: (CalendarItem) -> Unit,
    onOptions: (CalendarItem) -> Unit,
    onGame: (SportsGame) -> Unit,
) {
    val todayYmd = IguaniTime.ymd(model.today)
    var monthIndex by rememberSaveable { mutableStateOf(todayYmd.year * 12 + todayYmd.month - 1) }
    var selected by rememberSaveable { mutableLongStateOf(model.today) }
    val year = monthIndex / 12
    val month = monthIndex % 12 + 1
    val first = IguaniTime.epochDayOf(year, month, 1)
    val nextFirst = if (month == 12) IguaniTime.epochDayOf(year + 1, 1, 1) else IguaniTime.epochDayOf(year, month + 1, 1)
    val gridStart = IguaniTime.weekStart(first)
    val weeks = ((nextFirst - gridStart + 6) / 7).toInt()
    val byDay = remember(model) { model.items.groupBy { it.day } }

    val grid: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft) { monthIndex-- }
                Text(
                    "${IguaniTime.monthLong(month)} $year", color = CalColors.TextPrimary, fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
                RoundButton(Icons.AutoMirrored.Filled.KeyboardArrowRight) { monthIndex++ }
            }
            Row(Modifier.fillMaxWidth()) {
                (0 until 7).forEach { i ->
                    Text(
                        IguaniTime.weekdayShort(gridStart + i), color = CalColors.TextSecondary, fontSize = 11.sp,
                        textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            (0 until weeks).forEach { w ->
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (0 until 7).forEach { i ->
                        val day = gridStart + w * 7 + i
                        MonthCell(
                            day = day, inMonth = day in first until nextFirst, today = model.today, selected = day == selected,
                            items = byDay[day].orEmpty(), games = model.gamesByDay[day].orEmpty(), wide = wide,
                            modifier = Modifier.weight(1f),
                        ) { selected = day }
                    }
                }
            }
        }
    }
    val dayPanel: @Composable (Modifier) -> Unit = { mod ->
        val items = byDay[selected].orEmpty()
        val games = model.gamesByDay[selected].orEmpty()
        Column(mod) {
            DayHeading(selected, model.today)
            if (items.isEmpty() && games.isEmpty()) {
                Text("Nothing on this day", color = CalColors.TextSecondary, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
            items.forEach { item ->
                ListRow(
                    item = item, today = model.today, wide = wide, bell = item.showKey in model.bells, onHover = {},
                    onOpen = onOpen, onBell = onBell, onOptions = onOptions,
                )
            }
            games.forEach { g ->
                Spacer(Modifier.height(8.dp))
                GameReminderCard(g, reminded = g.id in model.reminders) { onGame(g) }
            }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxSize()) {
            grid(Modifier.weight(0.62f).fillMaxHeight().verticalScroll(rememberScrollState()))
            Spacer(Modifier.width(24.dp))
            dayPanel(Modifier.weight(0.38f).fillMaxHeight().verticalScroll(rememberScrollState()))
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 120.dp)) {
            grid(Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            dayPanel(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun MonthCell(
    day: Long,
    inMonth: Boolean,
    today: Long,
    selected: Boolean,
    items: List<CalendarItem>,
    games: List<SportsGame>,
    wide: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val isToday = day == today
    CalSurface(modifier = modifier.height(if (wide) 84.dp else 58.dp), shape = RoundedCornerShape(8.dp), hoverScale = 1.04f, onClick = onClick) { hovered ->
        Column(
            Modifier.fillMaxSize()
                .background(
                    when {
                        selected -> CalColors.Accent.copy(alpha = 0.22f)
                        hovered -> CalColors.Focus
                        isToday -> CalColors.Accent.copy(alpha = 0.12f)
                        else -> CalColors.Card.copy(alpha = if (inMonth) 0.9f else 0.35f)
                    },
                )
                .padding(5.dp),
        ) {
            Text(
                IguaniTime.ymd(day).day.toString(),
                color = when {
                    isToday -> CalColors.Accent
                    inMonth -> CalColors.TextPrimary
                    else -> CalColors.TextTertiary
                },
                fontSize = 12.sp, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
            )
            val names = items.map { it.name }.distinct() + games.map { FollowedTeamSchedule.titleOf(it) }
            if (wide) {
                names.take(2).forEach {
                    Text(it, color = CalColors.TextSecondary, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (names.size > 2) Text("+${names.size - 2}", color = CalColors.TextTertiary, fontSize = 9.sp)
            } else if (names.isNotEmpty()) {
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(names.size.coerceAtMost(3)) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(CalColors.Accent))
                    }
                }
            }
        }
    }
}
