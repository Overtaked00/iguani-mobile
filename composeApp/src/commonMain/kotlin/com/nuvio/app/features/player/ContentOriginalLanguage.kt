package com.nuvio.app.features.player

import com.nuvio.app.features.details.MetaDetails

/**
 * iGuani: anime, as the TV app tells it (PlayerRuntimeControllerInitialization: a Kitsu/MAL/AniList
 * id, the "Anime" genre, or Animation from Japan). Anime plays in its original Japanese audio with
 * English subtitles even when the meta carries no language.
 */
internal fun isAnimeContent(
    id: String?,
    type: String?,
    genres: List<String>,
    country: String?,
): Boolean {
    val normalizedId = id?.trim()?.lowercase().orEmpty()
    if (AnimeIdPrefixes.any { normalizedId.startsWith(it) }) return true
    if (type?.trim()?.equals("anime", ignoreCase = true) == true) return true
    if (genres.any { it.trim().equals("anime", ignoreCase = true) }) return true
    val isAnimation = genres.any { it.trim().equals("animation", ignoreCase = true) }
    return isAnimation && countryToLanguageCode(country) == "ja"
}

private val AnimeIdPrefixes = listOf("kitsu:", "mal:", "anilist:", "anidb:")

/**
 * The title's original language (ISO 639-1): the meta's language (filled from TMDB's
 * original_language when TMDB enrichment is on), else Japanese for anime, else the country's
 * language. Null when nothing is known.
 */
internal fun contentOriginalLanguage(
    id: String?,
    type: String?,
    language: String?,
    country: String?,
    genres: List<String>,
): String? =
    normalizeLanguageCode(language)
        ?: "ja".takeIf { isAnimeContent(id, type, genres, country) }
        ?: countryToLanguageCode(country)

internal fun MetaDetails.originalLanguage(): String? =
    contentOriginalLanguage(id = id, type = type, language = language, country = country, genres = genres)
