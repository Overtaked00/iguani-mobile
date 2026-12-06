package com.nuvio.app.features.iguani.livetv

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Live TV favourites, reminders and recent channels in the TV app's sync format (IGuaniLocalSync, the
 * `features.iguani_data` object of the account's TV profile-settings blob), and the TV's merge rules. Pure: the store
 * ([LiveTvStore.mergeRemote]) and the account round trip (sports/IguaniDataSync) call it.
 *
 * Wire shape (only these keys belong to Live TV; everything else in iguani_data is left exactly as it was):
 * ```
 * "sets":    { "live.fav": { "<channelId>": [1|0, t] }, "live.rem": { "<reminderKey>": [1|0, t] }, …other groups… }
 * "remData": { "<reminderKey>": { channelId, channelName, channelNum, title, startMs, everyNew, setAt? } }
 * "vals":    { "live.recent": ["<id>\n<id>…", t], …other values… }
 * ```
 * Sets merge item by item, the newer timestamp wins (same time: "on" wins), removals stay as tombstones for 90 days;
 * a value takes the newer timestamp (same time: this device's copy); one-time reminders an hour past their start drop.
 */
internal object LiveTvSync {
    const val SET_FAV = "live.fav"
    const val SET_REM = "live.rem"
    const val VAL_RECENT = "live.recent"
    const val REM_DATA = "remData"

    private const val DAY_MS = 86_400_000L
    private const val TOMBSTONE_KEEP_MS = 90 * DAY_MS
    private const val ONCE_GRACE_MS = 3_600_000L

    /** One decision about one item. */
    @Serializable
    data class Mark(val on: Boolean, val t: Long)

    /** The Live TV part of iguani_data. [recent] null = no value recorded (the TV's "" at time 0). */
    data class Data(
        val fav: Map<String, Mark> = emptyMap(),
        val rem: Map<String, Mark> = emptyMap(),
        val remData: Map<String, JsonObject> = emptyMap(),
        val recent: String? = null,
        val recentT: Long = 0L,
    ) {
        fun isEmpty(): Boolean = fav.isEmpty() && rem.isEmpty() && (recent == null || recentT <= 0L)
    }

    class Outcome(val merged: Data, val needsPush: Boolean)

    /**
     * Merges the account's iguani_data ([remoteData], may be null) into [local]. [Outcome.needsPush] is true when the
     * account copy is missing something this device has (never when there is no account copy and nothing to send).
     */
    fun mergeRemote(local: Data, remoteData: JsonObject?, now: Long): Outcome {
        val remote = prune(decode(remoteData), now)
        val merged = prune(merge(local, remote), now)
        val needsPush = merged != remote && !(remoteData == null && merged.isEmpty())
        return Outcome(merged, needsPush)
    }

    fun merge(local: Data, remote: Data): Data {
        fun mergeSet(l: Map<String, Mark>, r: Map<String, Mark>): Map<String, Mark> {
            val out = LinkedHashMap<String, Mark>()
            (r.keys + l.keys).forEach { id -> // the account's order first, then this device's new items
                val a = l[id]
                val b = r[id]
                val win = when {
                    a == null -> b
                    b == null -> a
                    b.t > a.t -> b
                    b.t < a.t -> a
                    else -> if (b.on) b else a // same time: keeping it beats losing it
                }
                if (win != null) out[id] = win
            }
            return out
        }
        // The reminder key names the reminder; the account's copy of its details is kept when both have one, so two
        // copies that differ only in a detail (a channel name, "setAt") don't push each other forever.
        val remData = LinkedHashMap<String, JsonObject>().apply {
            putAll(local.remData)
            putAll(remote.remData)
        }
        val useRemoteRecent = local.recent == null || (remote.recent != null && remote.recentT > local.recentT)
        return Data(
            fav = mergeSet(local.fav, remote.fav),
            rem = mergeSet(local.rem, remote.rem),
            remData = remData,
            recent = if (useRemoteRecent) remote.recent else local.recent,
            recentT = if (useRemoteRecent) remote.recentT else local.recentT,
        )
    }

    /** Drops tombstones older than 90 days, one-time reminders over an hour past their start, details of off reminders. */
    fun prune(d: Data, now: Long): Data {
        fun keepMark(group: String, id: String, m: Mark): Boolean {
            if (!m.on && m.t < now - TOMBSTONE_KEEP_MS) return false
            if (group == SET_REM && id.startsWith("once|")) {
                val start = id.substringAfterLast('|').toLongOrNull() ?: 0L
                if (start <= now - ONCE_GRACE_MS) return false
            }
            return true
        }
        val fav = d.fav.filter { (id, m) -> keepMark(SET_FAV, id, m) }
        val rem = d.rem.filter { (id, m) -> keepMark(SET_REM, id, m) }
        val remData = d.remData.filterKeys { rem[it]?.on == true }
        return d.copy(fav = fav, rem = rem, remData = remData)
    }

    // ------------------------------------------------------------------ wire

    fun decode(data: JsonObject?): Data {
        data ?: return Data()
        val sets = data["sets"] as? JsonObject
        val vals = data["vals"] as? JsonObject
        val recentArr = vals?.get(VAL_RECENT) as? JsonArray
        val recent = (recentArr?.getOrNull(0) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val recentT = (recentArr?.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: 0L
        val remData = (data[REM_DATA] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }?.toMap()
        return Data(
            fav = decodeGroup(sets?.get(SET_FAV) as? JsonObject),
            rem = decodeGroup(sets?.get(SET_REM) as? JsonObject),
            remData = remData.orEmpty(),
            // a default value with no history ("" at time 0) is not a decision
            recent = recent?.takeUnless { it.isEmpty() && recentT <= 0L },
            recentT = if (recent == null || (recent.isEmpty() && recentT <= 0L)) 0L else recentT,
        )
    }

    private fun decodeGroup(o: JsonObject?): Map<String, Mark> {
        o ?: return emptyMap()
        val out = LinkedHashMap<String, Mark>()
        o.forEach { (id, v) ->
            val arr = v as? JsonArray ?: return@forEach
            val on = (arr.getOrNull(0) as? JsonPrimitive)?.intOrNull ?: return@forEach
            val t = (arr.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: 0L
            out[id] = Mark(on == 1, t)
        }
        return out
    }

    private fun encodeGroup(g: Map<String, Mark>): JsonObject = buildJsonObject {
        g.forEach { (id, m) ->
            put(id, buildJsonArray {
                add(JsonPrimitive(if (m.on) 1 else 0))
                add(JsonPrimitive(m.t))
            })
        }
    }

    /**
     * [data] (the account's iguani_data, may be null) with ONLY the Live TV keys replaced by [live]; every other key
     * and value is the same element as before, in the same place.
     */
    fun writeInto(data: JsonObject?, live: Data): JsonObject {
        val base = data ?: JsonObject(mapOf("v" to JsonPrimitive(1)))
        val sets = JsonObject(
            (base["sets"] as? JsonObject ?: JsonObject(emptyMap())) +
                (SET_FAV to encodeGroup(live.fav)) +
                (SET_REM to encodeGroup(live.rem))
        )
        val oldVals = base["vals"] as? JsonObject
        val vals = when {
            live.recent != null -> JsonObject(
                (oldVals ?: JsonObject(emptyMap())) + (VAL_RECENT to buildJsonArray {
                    add(JsonPrimitive(live.recent))
                    add(JsonPrimitive(live.recentT))
                })
            )
            else -> oldVals
        }
        var out: Map<String, kotlinx.serialization.json.JsonElement> = base + ("sets" to sets) + (REM_DATA to JsonObject(live.remData))
        if (vals != null) out = out + ("vals" to vals)
        return JsonObject(out)
    }

    // ------------------------------------------------------------------ reminder details

    /** A reminder's details as the TV writes them (LiveTvStore.save: "setAt" only when known). */
    fun encodeReminder(r: LiveTvStore.Reminder): JsonObject = buildJsonObject {
        put("channelId", r.channelId)
        put("channelName", r.channelName)
        put("channelNum", r.channelNum)
        put("title", r.title)
        put("startMs", r.startMs)
        put("everyNew", r.everyNew)
        if (r.setAtMs > 0L) put("setAt", r.setAtMs)
    }

    fun decodeReminder(o: JsonObject): LiveTvStore.Reminder? {
        fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val channelId = str("channelId") ?: return null
        return LiveTvStore.Reminder(
            channelId = channelId,
            channelName = str("channelName").orEmpty(),
            channelNum = (o["channelNum"] as? JsonPrimitive)?.intOrNull ?: 0,
            title = str("title").orEmpty(),
            startMs = (o["startMs"] as? JsonPrimitive)?.longOrNull ?: 0L,
            everyNew = (o["everyNew"] as? JsonPrimitive)?.booleanOrNull ?: false,
            setAtMs = (o["setAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }
}
