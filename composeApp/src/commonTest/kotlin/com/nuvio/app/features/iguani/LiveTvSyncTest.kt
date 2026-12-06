package com.nuvio.app.features.iguani

import com.nuvio.app.features.iguani.livetv.LiveTvSync
import com.nuvio.app.features.iguani.livetv.LiveTvSync.Mark
import com.nuvio.app.features.iguani.sports.IguaniBlob
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Live TV favourites / reminders / recent sync with the TV app's iguani_data (the TV's IGuaniLocalSync rules). */
class LiveTvSyncTest {
    private val now = 1_780_000_000_000L
    private val day = 86_400_000L

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun favouritesFromBothSidesAreUnioned() {
        val local = LiveTvSync.Data(fav = mapOf("sports:ch:espn" to Mark(true, now - 1_000)))
        val remote = obj("""{"v":1,"sets":{"live.fav":{"sports:ch:tnt":[1,${now - 2_000}]}}}""")

        val out = LiveTvSync.mergeRemote(local, remote, now)

        assertEquals(setOf("sports:ch:espn", "sports:ch:tnt"), out.merged.fav.filterValues { it.on }.keys)
        assertTrue(out.needsPush, "the account copy lacks the phone's favourite")
    }

    @Test
    fun tombstoneBeatsAnOlderAdd() {
        // removed on the TV after the phone added it
        val local = LiveTvSync.Data(fav = mapOf("sports:ch:espn" to Mark(true, now - 10_000)))
        val remote = obj("""{"sets":{"live.fav":{"sports:ch:espn":[0,${now - 5_000}]}}}""")
        val out = LiveTvSync.mergeRemote(local, remote, now)
        assertEquals(Mark(false, now - 5_000), out.merged.fav["sports:ch:espn"])
        assertFalse(out.needsPush, "the account already has the newest decision")

        // removed on the phone after the TV added it: the tombstone goes up
        val local2 = LiveTvSync.Data(fav = mapOf("sports:ch:espn" to Mark(false, now - 1_000)))
        val remote2 = obj("""{"sets":{"live.fav":{"sports:ch:espn":[1,${now - 5_000}]}}}""")
        val out2 = LiveTvSync.mergeRemote(local2, remote2, now)
        assertEquals(Mark(false, now - 1_000), out2.merged.fav["sports:ch:espn"])
        assertTrue(out2.needsPush)
    }

    @Test
    fun sameTimeKeepsTheItem() {
        val local = LiveTvSync.Data(fav = mapOf("a" to Mark(false, 50)))
        val remote = obj("""{"sets":{"live.fav":{"a":[1,50]}}}""")
        assertEquals(Mark(true, 50), LiveTvSync.mergeRemote(local, remote, now).merged.fav["a"])
    }

    @Test
    fun newerRecentWins() {
        val local = LiveTvSync.Data(recent = "sports:ch:espn\nsports:ch:tnt", recentT = now - 1_000)
        val remoteNewer = obj("""{"vals":{"live.recent":["sports:ch:fox",${now - 500}]}}""")
        val a = LiveTvSync.mergeRemote(local, remoteNewer, now)
        assertEquals("sports:ch:fox", a.merged.recent)
        assertFalse(a.needsPush)

        val remoteOlder = obj("""{"vals":{"live.recent":["sports:ch:fox",${now - 5_000}]}}""")
        val b = LiveTvSync.mergeRemote(local, remoteOlder, now)
        assertEquals("sports:ch:espn\nsports:ch:tnt", b.merged.recent)
        assertTrue(b.needsPush)
    }

    @Test
    fun remindersMergeWithDetailsAndPastOneTimeOnesDrop() {
        val future = now + day
        val past = now - 2 * 3_600_000L
        val remote = obj(
            """{"sets":{"live.rem":{"once|sports:ch:espn|$future":[1,${now - 100}],"once|sports:ch:tnt|$past":[1,${now - 100}]}},
               "remData":{"once|sports:ch:espn|$future":{"channelId":"sports:ch:espn","channelName":"ESPN","channelNum":3,
               "title":"SportsCenter","startMs":$future,"everyNew":false},
               "once|sports:ch:tnt|$past":{"channelId":"sports:ch:tnt","channelName":"TNT","channelNum":5,"title":"Old","startMs":$past,"everyNew":false}}}"""
        )
        val out = LiveTvSync.mergeRemote(LiveTvSync.Data(), remote, now)
        assertEquals(setOf("once|sports:ch:espn|$future"), out.merged.rem.keys)
        val r = assertNotNull(out.merged.remData["once|sports:ch:espn|$future"]?.let(LiveTvSync::decodeReminder))
        assertEquals("SportsCenter", r.title)
        assertEquals(3, r.channelNum)
    }

    @Test
    fun oldTombstonesArePruned() {
        val local = LiveTvSync.Data(fav = mapOf("gone" to Mark(false, now - 91 * day), "kept" to Mark(false, now - 89 * day)))
        val out = LiveTvSync.mergeRemote(local, obj("""{"sets":{}}"""), now)
        assertEquals(setOf("kept"), out.merged.fav.keys)
    }

    @Test
    fun unknownKeysArePreservedByteForByte() {
        val raw = """{"player":{"preferredAudio":"eng","bufferMs":12000.50,"flags":[true,false,null]},""" +
            """"features":{"other_feature":{"x":[1,2,{"y":"z"}]},"iguani_data":{"v":1,"sets":{""" +
            """"sports.teams":{"NBA:LAL":[1,123]},"cw.hidden":{"tt1|5":[1,9]},"live.fav":{"sports:ch:tnt":[1,100]}},""" +
            """"vals":{"sports.muted":[true,77],"sports.use":["nba:3",88]},"future_key":{"a":1e3}}},"z_last":"keep"}"""
        val blob = obj(raw)
        val live = LiveTvSync.mergeRemote(
            LiveTvSync.Data(fav = mapOf("sports:ch:espn" to Mark(true, 500)), recent = "sports:ch:espn", recentT = 500),
            (blob["features"] as JsonObject)["iguani_data"] as JsonObject,
            now,
        )
        assertTrue(live.needsPush)
        val out = assertNotNull(IguaniBlob.withMerged(blob, sportsGroups = null, live = live.merged))

        // every key outside the Live TV ones serialises exactly as it was read, in the same order
        fun text(o: JsonObject, vararg path: String): String {
            var e: JsonObject = o
            path.dropLast(1).forEach { e = e[it] as JsonObject }
            return e[path.last()].toString()
        }
        assertEquals(text(blob, "player"), text(out, "player"))
        assertEquals(text(blob, "z_last"), text(out, "z_last"))
        assertEquals(text(blob, "features", "other_feature"), text(out, "features", "other_feature"))
        assertEquals(text(blob, "features", "iguani_data", "future_key"), text(out, "features", "iguani_data", "future_key"))
        assertEquals(text(blob, "features", "iguani_data", "v"), text(out, "features", "iguani_data", "v"))
        for (k in listOf("sports.teams", "cw.hidden")) {
            assertEquals(text(blob, "features", "iguani_data", "sets", k), text(out, "features", "iguani_data", "sets", k))
        }
        for (k in listOf("sports.muted", "sports.use")) {
            assertEquals(text(blob, "features", "iguani_data", "vals", k), text(out, "features", "iguani_data", "vals", k))
        }
        assertEquals(blob.keys.toList(), out.keys.toList())
        assertEquals("12000.50", (blob["player"] as JsonObject)["bufferMs"].toString())
        assertTrue(out.toString().contains("\"bufferMs\":12000.50"))

        // and the Live TV keys carry the merge in the TV's shape
        val data = (out["features"] as JsonObject)["iguani_data"] as JsonObject
        assertEquals("""{"sports:ch:tnt":[1,100],"sports:ch:espn":[1,500]}""", text(data, "sets", "live.fav"))
        assertEquals("""["sports:ch:espn",500]""", text(data, "vals", "live.recent"))

        // removing only the Live TV keys gives back the blob as it was read
        fun strip(o: JsonObject): String {
            val d = (o["features"] as JsonObject)["iguani_data"] as JsonObject
            val sets = JsonObject((d["sets"] as JsonObject) - "live.fav" - "live.rem")
            val vals = JsonObject((d["vals"] as JsonObject) - "live.recent")
            val nd = JsonObject(d - "remData" + ("sets" to sets) + ("vals" to vals))
            return JsonObject(o + ("features" to JsonObject((o["features"] as JsonObject) + ("iguani_data" to nd)))).toString()
        }
        assertEquals(strip(blob), strip(out))
    }

    @Test
    fun emptyOrMissingTvBlobIsNeverWritten() {
        val live = LiveTvSync.Data(fav = mapOf("sports:ch:espn" to Mark(true, 500)))
        assertNull(IguaniBlob.withMerged(null, sportsGroups = null, live = live))
        assertNull(IguaniBlob.withMerged(JsonObject(emptyMap()), sportsGroups = null, live = live))
        // nothing to change: no write either
        assertNull(IguaniBlob.withMerged(obj("""{"features":{}}"""), sportsGroups = null, live = null))
    }

    @Test
    fun noAccountCopyAndNothingLocalMeansNoPush() {
        assertFalse(LiveTvSync.mergeRemote(LiveTvSync.Data(), null, now).needsPush)
        // the TV's "no history" default ("" at time 0) is not a decision either
        assertFalse(LiveTvSync.mergeRemote(LiveTvSync.Data(), obj("""{"vals":{"live.recent":["",0]}}"""), now).needsPush)
    }

    @Test
    fun matchingCopiesNeedNoPush() {
        val remote = obj(
            """{"sets":{"live.fav":{"a":[1,10],"b":[0,20]}},"vals":{"live.recent":["a",30]},"remData":{}}"""
        )
        val local = LiveTvSync.Data(fav = mapOf("a" to Mark(true, 10), "b" to Mark(false, 20)), recent = "a", recentT = 30)
        assertFalse(LiveTvSync.mergeRemote(local, remote, now).needsPush)
    }
}
