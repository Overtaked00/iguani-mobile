package com.nuvio.app.features.tmdb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.iguani.IguaniTime
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * iGuani, ported from the TV app (nuvio-arc core/tmdb/TheaterFilms): films that are still only in theaters. What the
 * indexes list for them is recorded in a theater or fake, so Play asks first instead of picking one.
 */
internal object TheaterFilms {
    private val json = Json { ignoreUnknownKeys = true }
    private val known = mutableMapOf<String, Boolean>()
    private val mutex = Mutex()

    /** Whether the answer is needed at all: only a film's own page. */
    fun applies(meta: MetaDetails): Boolean = meta.type.equals("movie", ignoreCase = true) && meta.videos.isEmpty()

    /** False whenever it can't be told: Play then works as always. */
    suspend fun isTheaterOnly(meta: MetaDetails): Boolean {
        if (!applies(meta)) return false
        val today = CurrentDateProvider.todayIsoDate()
        return mutex.withLock {
            val key = "${meta.id}|$today"
            known[key] ?: try {
                TmdbService.ensureTmdbId(meta.id, "movie", fallbackImdbId = meta.imdbId)?.let { id ->
                    val url = buildTmdbUrl(
                        endpoint = "movie/$id",
                        apiKey = TmdbSettingsRepository.effectiveApiKey(),
                        query = mapOf("append_to_response" to "release_dates,watch/providers"),
                    )
                    theaterOnly(parse(httpGetText(url)), today).also { known[key] = it }
                } ?: false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    fun parse(text: String): TmdbTheaterFacts = json.decodeFromString(text)
}

/** Null while it is being looked up. */
@Composable
internal fun rememberTheaterOnly(meta: MetaDetails): Boolean? {
    val only by produceState(if (TheaterFilms.applies(meta)) null else false, meta.id, meta.type) {
        value = TheaterFilms.isTheaterOnly(meta)
    }
    return only
}

/**
 * Opened in theaters lately, with no digital, disc or TV release anywhere so far and no service that rents or streams it.
 * A store that only sells it doesn't count: they take pre-orders. An older film without those dates is one TMDB knows
 * little about, not one still in theaters.
 */
internal fun theaterOnly(facts: TmdbTheaterFacts, today: String): Boolean {
    val releases = facts.releaseDates?.results.orEmpty().flatMap { it.releaseDates }.mapNotNull { item ->
        item.releaseDate?.take(10)?.takeIf { it.length == 10 && it <= today }?.let { item.type to it }
    }
    val opened = releases.filter { it.first in THEATRICAL }.minOfOrNull { it.second } ?: return false
    val openedDay = IguaniTime.parseIsoDay(opened) ?: return false
    val todayDay = IguaniTime.parseIsoDay(today) ?: return false
    return todayDay - openedDay <= THEATER_DAYS &&
        releases.none { it.first in AT_HOME } &&
        facts.providers?.results.orEmpty().values.none { it.hasIt }
}

private const val THEATER_DAYS = 200L
private val THEATRICAL: Set<Int?> = setOf(2, 3)
private val AT_HOME: Set<Int?> = setOf(4, 5, 6)

@Serializable
internal data class TmdbTheaterFacts(
    @SerialName("release_dates") val releaseDates: Releases? = null,
    @SerialName("watch/providers") val providers: Providers? = null,
) {
    @Serializable
    data class Releases(val results: List<Country> = emptyList())

    @Serializable
    data class Country(@SerialName("release_dates") val releaseDates: List<Release> = emptyList())

    @Serializable
    data class Release(val type: Int? = null, @SerialName("release_date") val releaseDate: String? = null)

    @Serializable
    data class Providers(val results: Map<String, Offers> = emptyMap())

    @Serializable
    data class Offers(
        val flatrate: List<Provider> = emptyList(),
        val rent: List<Provider> = emptyList(),
        val free: List<Provider> = emptyList(),
        val ads: List<Provider> = emptyList(),
    ) {
        /** To stream or rent now. Being on sale can be a pre-order. */
        val hasIt: Boolean get() = flatrate.isNotEmpty() || rent.isNotEmpty() || free.isNotEmpty() || ads.isNotEmpty()
    }

    @Serializable
    data class Provider(@SerialName("provider_id") val id: Int? = null)
}
