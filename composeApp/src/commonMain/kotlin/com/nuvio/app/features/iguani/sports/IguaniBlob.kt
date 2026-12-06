package com.nuvio.app.features.iguani.sports

import com.nuvio.app.features.iguani.livetv.LiveTvSync
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Builds the TV profile-settings blob to write back after a merge (pure, so it can be tested). Only the keys this app
 * owns change: `features.iguani_data.sets.sports.*` when [sportsGroups] is given, and the Live TV keys
 * (`sets.live.fav`, `sets.live.rem`, `remData`, `vals.live.recent`) when [live] is given. Every other key of the blob
 * is the same element as read, in the same place.
 */
internal object IguaniBlob {
    const val FEATURE = "iguani_data"

    /**
     * The blob to push, or null when nothing may be written: no TV blob on the account (or an empty one — writing a
     * blob the TV never made could reset its settings), or nothing to change.
     */
    fun withMerged(
        blob: JsonObject?,
        sportsGroups: Map<String, JsonObject>?,
        live: LiveTvSync.Data?,
    ): JsonObject? {
        if (blob == null || blob.isEmpty()) return null
        if (sportsGroups == null && live == null) return null
        val features = blob["features"] as? JsonObject ?: JsonObject(emptyMap())
        var data = features[FEATURE] as? JsonObject
        if (sportsGroups != null) {
            val sets = data?.get("sets") as? JsonObject ?: JsonObject(emptyMap())
            data = JsonObject((data ?: JsonObject(mapOf("v" to JsonPrimitive(1)))) + ("sets" to JsonObject(sets + sportsGroups)))
        }
        if (live != null) data = LiveTvSync.writeInto(data, live)
        val newFeatures = JsonObject(features + (FEATURE to data!!))
        return JsonObject(blob + ("features" to newFeatures))
    }
}
