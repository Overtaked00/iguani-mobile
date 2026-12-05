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
 * Kept on this device only (a JSON payload in the app's key-value store, the one ContinueWatchingEnrichmentStorage
 * wraps: SharedPreferences on Android, NSUserDefaults on iOS / Mac). The TV app also syncs these to the account inside
 * its profile-settings blob (`features.iguani_data`, IGuaniLocalSync with per-item timestamps + tombstones); this app
 * has no such blob yet, so that sync is not ported (see the hand-off notes).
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
        }
        return state
    }

    private fun save(next: State) {
        current()
        state = next
        runCatching { ContinueWatchingEnrichmentStorage.savePayload(key(loadedProfile), json.encodeToString(State.serializer(), next)) }
        _version.value = _version.value + 1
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
