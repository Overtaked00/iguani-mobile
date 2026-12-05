package com.nuvio.app.features.iguani.calendar

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.iguani.IguaniPlatform
import com.nuvio.app.features.iguani.IguaniTime
import com.nuvio.app.features.iguani.sports.IguaniDataSync
import com.nuvio.app.features.iguani.sports.SportsStore
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * iGuani Calendar data: the episodes of the shows the viewer follows (saved in the library, or watched in the last
 * 60 days), from each show's metadata (the same source the details page and the episode-release notifications use),
 * plus the followed teams' next 7 days of games ([FollowedTeamSchedule]).
 */
internal data class CalendarItem(
    val key: String,
    val showType: String,
    val showId: String,
    val name: String,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val still: String?,
    val overview: String?,
    /** Local epoch day it airs / aired. */
    val day: Long,
    /** Exact time when the source gives one (not a date-only release). */
    val timeMs: Long?,
    val network: String?,
    val runtime: String?,
    val rating: String?,
    val genre: String?,
    val watched: Boolean,
    /** Past the day-by-day window: only the next date of each show ("Later"). */
    val later: Boolean = false,
) {
    val showKey: String get() = "$showType:$showId"
    val code: String? get() = if (season != null && episode != null) "S$season E$episode" else null

    /** "S2 E5 · The Title". */
    val line: String
        get() = listOfNotNull(code, episodeTitle?.takeIf { it.isNotBlank() }).joinToString(" · ")
}

internal enum class CalendarPhase { LOADING, NOTHING_FOLLOWED, BUILDING, ALL_QUIET, READY }

internal data class CalendarState(
    val phase: CalendarPhase = CalendarPhase.LOADING,
    val items: List<CalendarItem> = emptyList(),
    val remaining: Int = 0,
    val today: Long = IguaniTime.today(),
)

internal object CalendarRepository {
    /** Days shown one by one after today (later dates go under "Later"), and how far back "Just aired" goes. */
    const val DAYS_SHOWN = 14
    const val JUST_AIRED_DAYS = 7
    private const val LATER_LIMIT_DAYS = 365
    private const val WATCHED_RECENT_MS = 60 * IguaniTime.DAY_MS
    private const val META_CONCURRENCY = 4
    private const val MAX_SHOWS = 80

    private val log = Logger.withTag("IguaniCalendar")
    private val _state = MutableStateFlow(CalendarState())
    val state: StateFlow<CalendarState> = _state.asStateFlow()

    private var builtFor: Int? = null
    private var builtAt = 0L

    /** Builds the calendar (again when it is older than 30 min, the profile changed or [force]). */
    suspend fun refresh(force: Boolean = false) {
        val profile = ProfileRepository.activeProfileId
        val now = IguaniTime.now()
        val fresh = builtFor == profile && now - builtAt < 30 * IguaniTime.MINUTE_MS &&
            _state.value.phase != CalendarPhase.LOADING
        IguaniDataSync.syncNow()
        FollowedTeamSchedule.refresh()
        if (fresh && !force) {
            _state.value = _state.value.copy(today = IguaniTime.today()).withPhase()
            return
        }

        LibraryRepository.ensureLoaded()
        WatchProgressRepository.ensureLoaded()
        withTimeoutOrNull(6_000) { LibraryRepository.uiState.first { it.isLoaded } }
        val shows = followedShows()
        if (shows.isEmpty()) {
            _state.value = CalendarState(phase = CalendarPhase.NOTHING_FOLLOWED).withPhase()
            builtFor = profile
            builtAt = now
            return
        }
        if (_state.value.items.isEmpty() || builtFor != profile) {
            _state.value = CalendarState(phase = CalendarPhase.BUILDING, remaining = shows.size)
        }
        AddonRepository.initialize()
        withTimeoutOrNull(10_000) { AddonRepository.awaitManifestsLoaded() }

        val watchedIds = WatchProgressRepository.uiState.value.entries.filter { it.isCompleted }.map { it.videoId }.toSet()
        val today = IguaniTime.today()
        val semaphore = Semaphore(META_CONCURRENCY)
        var left = shows.size
        val items = coroutineScope {
            shows.map { show ->
                async {
                    semaphore.withPermit {
                        val meta = runCatching { MetaDetailsRepository.fetch(show.first, show.second) }
                            .onFailure { log.w { "meta ${show.first}:${show.second} failed: ${it.message}" } }
                            .getOrNull()
                        left--
                        if (_state.value.phase == CalendarPhase.BUILDING) _state.value = _state.value.copy(remaining = left)
                        meta?.let { itemsFor(it, show.first, show.second, today, watchedIds) }.orEmpty()
                    }
                }
            }.awaitAll().flatten()
        }
        builtFor = profile
        builtAt = IguaniTime.now()
        _state.value = CalendarState(phase = CalendarPhase.READY, items = items.sortedWith(itemOrder), today = today).withPhase()
    }

    private val itemOrder = compareBy<CalendarItem>({ it.day }, { it.timeMs ?: Long.MAX_VALUE }, { it.name.lowercase() },
        { it.season ?: 0 }, { it.episode ?: 0 })

    /** READY with nothing to show becomes ALL_QUIET; followed teams' games count too. */
    private fun CalendarState.withPhase(): CalendarState {
        val games = FollowedTeamSchedule.games.value.isNotEmpty()
        return when {
            phase == CalendarPhase.NOTHING_FOLLOWED && (games || SportsStore.teams().isNotEmpty()) ->
                copy(phase = CalendarPhase.READY)
            phase == CalendarPhase.READY && items.isEmpty() && !games && SportsStore.teams().isEmpty() ->
                copy(phase = CalendarPhase.ALL_QUIET)
            else -> this
        }
    }

    /** (type, id) of the followed shows: library series first, then series watched in the last 60 days. */
    private fun followedShows(): List<Pair<String, String>> {
        val hidden = CalendarPrefs.hidden()
        val out = LinkedHashMap<String, Pair<String, String>>()
        LibraryRepository.uiState.value.items
            .filter { isSeries(it.type) && !it.id.startsWith("sports:") }
            .sortedByDescending { it.savedAtEpochMs }
            .forEach { out.getOrPut("series:${it.id}") { it.type to it.id } }
        val cutoff = IguaniTime.now() - WATCHED_RECENT_MS
        WatchProgressRepository.uiState.value.entries
            .filter { isSeries(it.parentMetaType) && it.lastUpdatedEpochMs >= cutoff && !it.parentMetaId.startsWith("sports:") }
            .sortedByDescending { it.lastUpdatedEpochMs }
            .forEach { out.getOrPut("series:${it.parentMetaId}") { it.parentMetaType to it.parentMetaId } }
        return out.values.filter { (type, id) -> "$type:$id" !in hidden }.take(MAX_SHOWS)
    }

    private fun isSeries(type: String) = type.trim().lowercase() in setOf("series", "tv", "show", "tvshow")

    private fun itemsFor(meta: MetaDetails, type: String, id: String, today: Long, watched: Set<String>): List<CalendarItem> {
        val first = today - JUST_AIRED_DAYS
        val last = today + DAYS_SHOWN
        val dated = meta.videos.mapNotNull { v ->
            if (v.season == null && v.episode == null) return@mapNotNull null
            if (v.season == 0) return@mapNotNull null
            val raw = v.released ?: return@mapNotNull null
            val instant = IguaniTime.parseInstant(raw)
            // midnight UTC means "date only" (Cinemeta / TMDB); keep the calendar date as given
            val dateOnly = instant == null || instant.mod(IguaniTime.DAY_MS) == 0L
            val day = if (dateOnly) IguaniTime.parseIsoDay(raw) else IguaniTime.epochDay(instant!!)
            if (day == null || day < first || day > today + LATER_LIMIT_DAYS) return@mapNotNull null
            Triple(v, day, if (dateOnly) null else instant)
        }
        val inWindow = dated.filter { it.second <= last }
        val later = if (inWindow.none { it.second > today }) dated.filter { it.second > last }.minByOrNull { it.second } else null
        val genre = meta.genres.firstOrNull()
        val network = meta.networks.firstOrNull()?.name?.takeIf { it.isNotBlank() }
        return (inWindow + listOfNotNull(later)).map { (v, day, time) ->
            CalendarItem(
                key = "$type:$id:${v.id}",
                showType = type,
                showId = id,
                name = meta.name.ifBlank { id },
                poster = meta.poster,
                backdrop = meta.background ?: v.thumbnail ?: meta.poster,
                logo = meta.logo,
                season = v.season,
                episode = v.episode,
                episodeTitle = v.title.takeIf { it.isNotBlank() && !it.equals("Episode ${v.episode}", true) },
                still = v.thumbnail,
                overview = v.overview ?: meta.description,
                day = day,
                timeMs = time,
                network = network,
                runtime = v.runtime?.let { "${it}m" } ?: meta.runtime,
                rating = meta.imdbRating,
                genre = genre,
                watched = v.id in watched,
                later = day > last,
            )
        }
    }
}

/** Per-profile calendar choices: shows with the bell on, and shows hidden from the Calendar. */
internal object CalendarPrefs {
    private const val BELL = "iguani_calendar_bell"
    private const val HIDDEN = "iguani_calendar_hidden"

    private fun read(key: String): Set<String> =
        IguaniPlatform.loadString(ProfileScopedKey.of(key))?.split('\n')?.filter { it.isNotBlank() }?.toSet().orEmpty()

    private fun write(key: String, value: Set<String>) =
        IguaniPlatform.saveString(ProfileScopedKey.of(key), value.joinToString("\n"))

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    fun bells(): Set<String> = read(BELL)

    fun toggleBell(showKey: String): Boolean {
        val now = read(BELL).toMutableSet()
        val on = now.add(showKey) || run { now.remove(showKey); false }
        write(BELL, now)
        _version.value++
        return on
    }

    fun hidden(): Set<String> = read(HIDDEN)

    fun hide(showKey: String) {
        write(HIDDEN, read(HIDDEN) + showKey)
        _version.value++
    }
}
