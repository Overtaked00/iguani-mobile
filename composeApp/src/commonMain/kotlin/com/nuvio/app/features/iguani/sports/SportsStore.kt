package com.nuvio.app.features.iguani.sports

import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.iguani.IguaniPlatform
import com.nuvio.app.features.iguani.IguaniTime
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The viewer's followed teams and game reminders, one copy per profile, kept in the TV's sync format so they merge
 * with the TV app's copy (features.iguani_data of the account's TV settings blob, see [IguaniDataSync]):
 * every item is `id -> [on (1/0), timestamp]`, removals stay as tombstones, the newest decision per item wins.
 *
 * Groups (same names as the TV's IGuaniLocalSync): "sports.teams" (keys "NBA:LAL", "NCAAB:Duke Blue Devils"…),
 * "sports.close" (alert me if it's close) and "sports.remind" (remind me at kick-off), the last two by ESPN game id.
 *
 * Read and written on the main thread only.
 */
internal object SportsStore {
    const val SET_TEAMS = "sports.teams"
    const val SET_CLOSE = "sports.close"
    const val SET_REMIND = "sports.remind"
    val GROUPS = listOf(SET_TEAMS, SET_CLOSE, SET_REMIND)

    private const val STORAGE_KEY = "iguani_sports_state"
    private const val TOMBSTONE_KEEP_MS = 90 * IguaniTime.DAY_MS
    private const val GAME_ALERT_KEEP_MS = 10 * IguaniTime.DAY_MS

    private val json = Json { ignoreUnknownKeys = true }

    /** One decision about one item. */
    data class Entry(val on: Boolean, val t: Long)

    private var loadedFor: Int = Int.MIN_VALUE
    private var sets: MutableMap<String, MutableMap<String, Entry>> = mutableMapOf()

    private val _version = MutableStateFlow(0)
    /** Bumps on every change (local edit or merged account copy); the screens re-read on it. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private fun ensure() {
        val profile = ProfileRepository.activeProfileId
        if (profile == loadedFor) return
        loadedFor = profile
        sets = decode(IguaniPlatform.loadString(ProfileScopedKey.of(STORAGE_KEY, profile)))
    }

    private fun persist() {
        IguaniPlatform.saveString(ProfileScopedKey.of(STORAGE_KEY, loadedFor), encode(sets).toString())
        _version.value = _version.value + 1
    }

    private fun on(group: String): Set<String> {
        ensure()
        return sets[group].orEmpty().filterValues { it.on }.keys
    }

    private fun toggleIn(group: String, id: String): Boolean {
        ensure()
        val g = sets.getOrPut(group) { mutableMapOf() }
        val now = g[id]?.on != true
        g[id] = Entry(now, IguaniTime.now())
        persist()
        IguaniDataSync.syncSoon()
        return now
    }

    fun teams(): Set<String> = on(SET_TEAMS)

    fun isFollowed(key: String) = key in teams()

    /** Toggles; returns the new state. */
    fun toggle(key: String): Boolean = toggleIn(SET_TEAMS, key)

    fun isMyGame(g: SportsGame, followed: Set<String> = teams()): Boolean =
        followed.isNotEmpty() && listOfNotNull(g.away, g.home).any { g.teamKey(it) in followed }

    fun closeAlerts(): Set<String> = on(SET_CLOSE)
    fun toggleCloseAlert(id: String) = toggleIn(SET_CLOSE, id)

    /** Games the viewer asked "Remind me at kick-off" for (ESPN game ids "espn:NBA:401…"). */
    fun reminders(): Set<String> = on(SET_REMIND)
    fun toggleReminder(id: String) = toggleIn(SET_REMIND, id)

    // ------------------------------------------------------------------ sync

    /** This profile's groups in the TV's wire format: {group: {id: [1, t]}}. */
    fun exportGroups(): JsonObject {
        ensure()
        return encode(sets)["sets"] as? JsonObject ?: JsonObject(emptyMap())
    }

    /**
     * Merges the account's groups ([remoteSets] = iguani_data.sets, may be null) into this profile's copy and
     * stores the result. Returns the merged groups (wire format) and whether the account copy is missing something.
     */
    fun mergeRemote(remoteSets: JsonObject?): Pair<Map<String, JsonObject>, Boolean> {
        ensure()
        val now = IguaniTime.now()
        val merged = mutableMapOf<String, MutableMap<String, Entry>>()
        var needsPush = false
        GROUPS.forEach { group ->
            val local = sets[group].orEmpty()
            val remote = decodeGroup(remoteSets?.get(group) as? JsonObject)
            val out = mutableMapOf<String, Entry>()
            (local.keys + remote.keys).forEach { id ->
                val l = local[id]
                val r = remote[id]
                val win = when {
                    l == null -> r
                    r == null -> l
                    r.t > l.t -> r
                    r.t < l.t -> l
                    else -> if (r.on) r else l // same time: keeping it beats losing it
                }
                if (win != null) out[id] = win
            }
            prune(group, out, now)
            merged[group] = out
            if (out != prunedCopy(group, remote, now)) needsPush = true
        }
        val changedLocal = merged != sets.filterKeys { it in GROUPS }
        sets = merged
        if (changedLocal) persist()
        val wire = merged.mapValues { (_, g) -> encodeGroup(g) }
        val remoteEmpty = remoteSets == null && merged.values.all { it.isEmpty() }
        return wire to (needsPush && !remoteEmpty)
    }

    private fun prunedCopy(group: String, g: Map<String, Entry>, now: Long): Map<String, Entry> =
        g.toMutableMap().also { prune(group, it, now) }

    /** Tombstones after 90 days; game alerts / reminders 10 days after they were set (like the TV). */
    private fun prune(group: String, g: MutableMap<String, Entry>, now: Long) {
        g.entries.removeAll { (_, e) ->
            (!e.on && e.t < now - TOMBSTONE_KEEP_MS) ||
                ((group == SET_CLOSE || group == SET_REMIND) && e.on && e.t in 2 until now - GAME_ALERT_KEEP_MS)
        }
    }

    // ------------------------------------------------------------------ encoding

    private fun encodeGroup(g: Map<String, Entry>): JsonObject = buildJsonObject {
        g.forEach { (id, e) ->
            put(id, buildJsonArray {
                add(JsonPrimitive(if (e.on) 1 else 0))
                add(JsonPrimitive(e.t))
            })
        }
    }

    private fun encode(all: Map<String, Map<String, Entry>>): JsonObject = buildJsonObject {
        put("v", JsonPrimitive(1))
        put("sets", buildJsonObject { all.forEach { (group, g) -> put(group, encodeGroup(g)) } })
    }

    private fun decodeGroup(o: JsonObject?): Map<String, Entry> {
        o ?: return emptyMap()
        val out = mutableMapOf<String, Entry>()
        o.forEach { (id, v: JsonElement) ->
            val arr = v as? JsonArray ?: return@forEach
            val on = (arr.getOrNull(0) as? JsonPrimitive)?.intOrNull ?: return@forEach
            val t = (arr.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: 0L
            out[id] = Entry(on == 1, t)
        }
        return out
    }

    private fun decode(raw: String?): MutableMap<String, MutableMap<String, Entry>> {
        val root = raw?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val s = root?.get("sets") as? JsonObject
        return GROUPS.associateWith { decodeGroup(s?.get(it) as? JsonObject).toMutableMap() }.toMutableMap()
    }
}
