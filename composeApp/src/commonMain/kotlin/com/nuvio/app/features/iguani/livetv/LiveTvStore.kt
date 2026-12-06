package com.nuvio.app.features.iguani.livetv

import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watchprogress.ContinueWatchingEnrichmentStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Favourites, recent channels, watch counts and reminders, one copy per profile, like the TV's LiveTvStore.
 *
 * Kept as a JSON payload in the app's key-value store (the one ContinueWatchingEnrichmentStorage wraps:
 * SharedPreferences on Android, NSUserDefaults on iOS / Mac). Favourites, reminders and recent channels are shared with
 * the TV app like its IGuaniLocalSync does: every edit is recorded with a timestamp (removals as tombstones) in the
 * sync fields, and sports/IguaniDataSync merges them with the account's TV blob ([mergeRemote], rules in [LiveTvSync]).
 * Watch counts and announced airings stay on this device, as on the TV.
 */
internal object LiveTvStore {
    @Serializable
    data class Reminder(
        val channelId: String,
        val channelName: String,
        val channelNum: Int,
        val title: String,
        val startMs: Long,
        /** "Every new episode": matches any NEW airing of [title] on this channel. */
        val everyNew: Boolean,
        val setAtMs: Long = 0L,
    ) {
        val key: String get() = if (everyNew) "rule|$channelId|$title" else "once|$channelId|$startMs"
    }

    @Serializable
    private data class State(
        val favorites: List<String> = emptyList(),
        val recent: List<String> = emptyList(),
        val counts: Map<String, Int> = emptyMap(),
        val reminders: List<Reminder> = emptyList(),
        val announced: List<String> = emptyList(),
        // ---- sync state (the TV's IGuaniLocalSync state for live.fav / live.rem / live.recent) ----
        val syncStarted: Boolean = false,
        val syncFav: Map<String, LiveTvSync.Mark> = emptyMap(),
        val syncRem: Map<String, LiveTvSync.Mark> = emptyMap(),
        val syncRecent: String? = null,
        val syncRecentT: Long = 0L,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var loadedProfile: Int = Int.MIN_VALUE
    private var state = State()

    private val _version = MutableStateFlow(0)
    /** Bumps on every change, so screens re-read favourites / reminders. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun key(profile: Int) = "iguani_livetv_store_p$profile"

    private fun current(): State {
        val profile = ProfileRepository.activeProfileId
        if (profile != loadedProfile) {
            loadedProfile = profile
            state = runCatching {
                ContinueWatchingEnrichmentStorage.loadPayload(key(profile))?.let { json.decodeFromString(State.serializer(), it) }
            }.getOrNull() ?: State()
            if (!state.syncStarted) {
                // What this device held before the first sync is recorded at time 1: it uploads, but never beats a
                // real decision made elsewhere (the TV's bootstrap rule).
                state = reconcile(state, now = liveNowMs(), bootstrap = true)
                persist(state)
            }
        }
        return state
    }

    private fun persist(next: State) {
        runCatching { ContinueWatchingEnrichmentStorage.savePayload(key(loadedProfile), json.encodeToString(State.serializer(), next)) }
    }

    private fun save(next: State) {
        val before = current()
        val reconciled = reconcile(next, now = liveNowMs(), bootstrap = false)
        state = reconciled
        persist(reconciled)
        _version.value = _version.value + 1
        val syncChanged = reconciled.syncFav != before.syncFav || reconciled.syncRem != before.syncRem ||
            reconciled.syncRecent != before.syncRecent || reconciled.syncRecentT != before.syncRecentT
        if (syncChanged) com.nuvio.app.features.iguani.sports.IguaniDataSync.syncSoon()
    }

    /**
     * Brings the sync fields up to date with the lists (the TV's IGuaniLocalSync.reconcile): an item that appeared is
     * "on" now, one that disappeared is a tombstone now, a changed recent list gets now. [bootstrap]: time 1.
     */
    private fun reconcile(s: State, now: Long, bootstrap: Boolean): State {
        val t = if (bootstrap) 1L else now
        fun sync(present: Set<String>, marks: Map<String, LiveTvSync.Mark>): Map<String, LiveTvSync.Mark> {
            val out = LinkedHashMap(marks)
            present.forEach { id -> if (out[id]?.on != true) out[id] = LiveTvSync.Mark(true, t) }
            out.keys.toList().forEach { id -> if (id !in present && out[id]?.on == true) out[id] = LiveTvSync.Mark(false, now) }
            return out
        }
        val recentText = s.recent.joinToString("\n")
        val recentChanged = recentText != (s.syncRecent ?: "")
        return s.copy(
            syncStarted = true,
            syncFav = sync(s.favorites.toSet(), s.syncFav),
            syncRem = sync(s.reminders.map { it.key }.toSet(), s.syncRem),
            syncRecent = if (recentChanged) recentText else s.syncRecent,
            syncRecentT = if (recentChanged) t else s.syncRecentT,
        )
    }

    /** This profile's Live TV part of iguani_data (sync format). */
    fun exportSync(): LiveTvSync.Data {
        val s = current()
        return LiveTvSync.Data(
            fav = s.syncFav,
            rem = s.syncRem,
            remData = s.reminders.associate { it.key to LiveTvSync.encodeReminder(it) },
            recent = s.syncRecent,
            recentT = if (s.syncRecent == null) 0L else s.syncRecentT,
        )
    }

    /**
     * Merges the account's iguani_data ([remoteData], may be null) into this profile's favourites, reminders and
     * recent channels and stores the result. Returns the merged Live TV data and whether the account copy is missing
     * something this device has. Main thread.
     */
    fun mergeRemote(remoteData: kotlinx.serialization.json.JsonObject?): LiveTvSync.Outcome {
        val s = current()
        val outcome = LiveTvSync.mergeRemote(exportSync(), remoteData, liveNowMs())
        val m = outcome.merged
        val favOn = m.fav.filterValues { it.on }.keys
        val favorites = s.favorites.filter { it in favOn } + favOn.filter { it !in s.favorites }
        val remOn = m.rem.filterValues { it.on }.keys
        val existing = s.reminders.associateBy { it.key }
        fun reminder(key: String) = m.remData[key]?.let(LiveTvSync::decodeReminder) ?: existing[key]
        val reminders = s.reminders.map { it.key }.filter { it in remOn }.mapNotNull(::reminder) +
            remOn.filter { it !in existing }.mapNotNull(::reminder).sortedBy { it.startMs }
        val recent = m.recent?.split('\n')?.filter { it.isNotBlank() } ?: s.recent
        val next = s.copy(
            favorites = favorites,
            reminders = reminders,
            recent = recent,
            syncFav = m.fav,
            syncRem = m.rem,
            syncRecent = m.recent,
            syncRecentT = m.recentT,
        )
        if (next != s) {
            // record anything the lists could not take (e.g. a reminder without details) like a local edit would
            state = reconcile(next, now = liveNowMs(), bootstrap = false)
            persist(state)
            _version.value = _version.value + 1
        }
        return outcome
    }

    fun favorites(): Set<String> = current().favorites.toSet()

    fun isFavorite(id: String) = id in current().favorites

    /** Toggles; returns the new state. */
    fun toggleFavorite(id: String): Boolean {
        val s = current()
        val on = id !in s.favorites
        save(s.copy(favorites = if (on) s.favorites + id else s.favorites - id))
        return on
    }

    fun recent(): List<String> = current().recent

    fun watchCount(id: String): Int = current().counts[id] ?: 0

    fun recordWatch(id: String) {
        val s = current()
        save(
            s.copy(
                recent = (listOf(id) + s.recent.filter { it != id }).take(8),
                counts = s.counts + (id to ((s.counts[id] ?: 0) + 1)),
            )
        )
    }

    // ---------- reminders ----------
    fun reminders(): List<Reminder> = current().reminders

    fun addReminder(r: Reminder) {
        val s = current()
        save(s.copy(reminders = s.reminders.filter { it.key != r.key } + r))
    }

    fun removeReminder(key: String) {
        val s = current()
        save(s.copy(reminders = s.reminders.filter { it.key != key }))
    }

    /** A series reminder ("every new episode") for [title] on this channel is set. */
    fun followsShow(channelId: String, title: String): Boolean =
        reminders().any { it.everyNew && it.channelId == channelId && it.title.equals(title, true) }

    /** Turns the series reminder for [title] on this channel on or off; returns the new state. */
    fun toggleFollowShow(channelId: String, channelName: String, channelNum: Int, title: String, startMs: Long): Boolean {
        if (followsShow(channelId, title)) {
            val s = current()
            save(s.copy(reminders = s.reminders.filterNot { it.everyNew && it.channelId == channelId && it.title.equals(title, true) }))
            return false
        }
        addReminder(Reminder(channelId, channelName, channelNum, title, startMs, everyNew = true, setAtMs = liveNowMs()))
        return true
    }

    fun hasReminder(channelId: String, title: String, startMs: Long): Boolean = reminders().any {
        it.channelId == channelId && (it.startMs == startMs || (it.everyNew && it.title == title))
    }

    /** One-time reminders whose show started more than an hour ago are dropped. */
    fun pruneOld(now: Long) {
        val s = current()
        val kept = s.reminders.filter { it.everyNew || it.startMs > now - 3_600_000L }
        if (kept.size != s.reminders.size) save(s.copy(reminders = kept))
    }

    /** Already-announced airings, so a reminder pops once. */
    fun announced(airingKey: String): Boolean = airingKey in current().announced

    fun markAnnounced(airingKey: String) {
        val s = current()
        save(s.copy(announced = (s.announced + airingKey).takeLast(200)))
    }
}
