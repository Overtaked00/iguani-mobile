package com.nuvio.app.features.iguani.sports

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.sync.putSyncOriginClientId
import com.nuvio.app.features.profiles.ProfileRepository
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Shares Sports "My teams" and game reminders with the iGuani TV app.
 *
 * The TV keeps them in its own profile settings blob (platform "tv") under `features.iguani_data` (see the TV's
 * IGuaniLocalSync / ProfileSettingsSyncService). This reads that blob, merges the sports groups item by item
 * (newest decision wins, see [SportsStore.mergeRemote]) and, when the account copy is missing something the phone
 * has, writes the same blob back with ONLY `features.iguani_data.sets.sports.*` changed; every other key (the TV's
 * settings, Live TV favourites, reminders…) is sent back exactly as it was read.
 *
 * Nothing is written when the account has no TV blob yet (then the lists stay on this device until a TV syncs).
 */
internal object IguaniDataSync {
    private const val TV_PLATFORM = "tv"
    private const val FEATURE = "iguani_data"
    private const val PUSH_DEBOUNCE_MS = 1_500L

    private val log = Logger.withTag("IguaniDataSync")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mutex = Mutex()
    private var pending: Job? = null

    @Serializable
    private data class BlobRow(
        @SerialName("profile_id") val profileId: Int = 0,
        @SerialName("settings_json") val settingsJson: JsonObject? = null,
    )

    /** After a local edit: one sync a moment later (edits in a row make one sync). */
    fun syncSoon() {
        pending?.cancel()
        pending = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            syncNow()
        }
    }

    /** Pull + merge (+ push when needed). Safe to call any time; does nothing when signed out. */
    suspend fun syncNow() {
        val auth = AuthRepository.state.value
        if (auth !is AuthState.Authenticated || auth.isAnonymous) return
        mutex.withLock {
            val profile = ProfileRepository.activeProfileId
            runCatching {
                val blob = withContext(Dispatchers.Default) { pull(profile) } ?: return@runCatching
                if (ProfileRepository.activeProfileId != profile) return@runCatching
                val features = blob["features"] as? JsonObject ?: JsonObject(emptyMap())
                val data = features[FEATURE] as? JsonObject
                val remoteSets = data?.get("sets") as? JsonObject
                val (mergedGroups, needsPush) = withContext(Dispatchers.Main) { SportsStore.mergeRemote(remoteSets) }
                if (!needsPush) return@runCatching
                val newSets = JsonObject((remoteSets ?: JsonObject(emptyMap())) + mergedGroups)
                val newData = JsonObject((data ?: JsonObject(mapOf("v" to JsonPrimitive(1)))) + ("sets" to newSets))
                val newFeatures = JsonObject(features + (FEATURE to newData))
                val newBlob = JsonObject(blob + ("features" to newFeatures))
                withContext(Dispatchers.Default) { push(profile, newBlob) }
                log.i { "pushed iGuani sports data for profile $profile" }
            }.onFailure { log.w { "iGuani sports sync failed: ${it.message}" } }
        }
    }

    private suspend fun pull(profile: Int): JsonObject? {
        val params = buildJsonObject {
            put("p_profile_id", profile)
            put("p_platform", TV_PLATFORM)
        }
        val result = SupabaseProvider.client.postgrest.rpc("sync_pull_profile_settings_blob", params)
        return result.decodeList<BlobRow>().firstOrNull()?.settingsJson
    }

    private suspend fun push(profile: Int, blob: JsonObject) {
        val params = buildJsonObject {
            put("p_profile_id", profile)
            put("p_platform", TV_PLATFORM)
            put("p_settings_json", blob)
            putSyncOriginClientId()
        }
        SupabaseProvider.client.postgrest.rpc("sync_push_profile_settings_blob", params)
    }
}
