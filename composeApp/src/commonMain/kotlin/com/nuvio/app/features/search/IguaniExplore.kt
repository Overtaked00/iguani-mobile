package com.nuvio.app.features.search

import com.nuvio.app.features.catalog.CatalogPage
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import com.nuvio.app.features.collection.TmdbCollectionSourceResolver
import com.nuvio.app.features.iguani.IguaniTime

/**
 * iGuani's Discover page, ported from the TV app (nuvio-arc core/catalog/ExploreCatalogs): films or shows by genre, sorted
 * by popular, new or top rated. One source in place of every catalog of every add-on, which listed the same films under
 * dozens of names.
 */
internal object IguaniExplore {
    private const val BASE_URL = "iguani:explore"
    private const val POPULAR = "popular"
    private const val NEW = "new"
    private const val TOP = "top"

    private val MOVIE_GENRES = linkedMapOf(
        "Action" to 28, "Adventure" to 12, "Animation" to 16, "Comedy" to 35, "Crime" to 80, "Documentary" to 99,
        "Drama" to 18, "Family" to 10751, "Fantasy" to 14, "History" to 36, "Horror" to 27, "Music" to 10402,
        "Mystery" to 9648, "Romance" to 10749, "Science Fiction" to 878, "Thriller" to 53, "War" to 10752, "Western" to 37,
    )
    private val SHOW_GENRES = linkedMapOf(
        "Action & Adventure" to 10759, "Animation" to 16, "Comedy" to 35, "Crime" to 80, "Documentary" to 99,
        "Drama" to 18, "Family" to 10751, "Kids" to 10762, "Mystery" to 9648, "Reality" to 10764,
        "Sci-Fi & Fantasy" to 10765, "War & Politics" to 10768, "Western" to 37,
    )

    val options: List<DiscoverCatalogOption> =
        listOf("movie" to MOVIE_GENRES, "series" to SHOW_GENRES).flatMap { (type, genres) ->
            listOf(POPULAR to "Popular", NEW to "New", TOP to "Top rated").map { (id, name) ->
                DiscoverCatalogOption(
                    key = "$BASE_URL:$type:$id",
                    addonName = "iGuani",
                    manifestUrl = BASE_URL,
                    type = type,
                    catalogId = id,
                    catalogName = name,
                    genreOptions = genres.keys.toList(),
                    supportsPagination = true,
                )
            }
        }

    fun handles(option: DiscoverCatalogOption): Boolean = option.manifestUrl == BASE_URL

    /** [skip] is TMDB's page number (0 for the first), as the resolver hands it back in nextSkip. */
    suspend fun page(option: DiscoverCatalogOption, genre: String?, skip: Int): CatalogPage {
        val isMovie = option.type == "movie"
        return TmdbCollectionSourceResolver.discover(
            mediaType = if (isMovie) TmdbCollectionMediaType.MOVIE else TmdbCollectionMediaType.TV,
            page = skip.coerceAtLeast(1),
            query = query(isMovie, option.catalogId, genre, IguaniTime.today()),
        )
    }

    fun query(isMovie: Boolean, sort: String, genre: String?, today: Long): Map<String, String> = buildMap {
        put("sort_by", if (sort == TOP) "vote_average.desc" else "popularity.desc")
        if (isMovie) {
            put("primary_release_date.lte", iso(today))
            if (sort == NEW) put("primary_release_date.gte", iso(today - 182))
            put("vote_count.gte", if (sort == TOP) "1000" else if (sort == NEW) "15" else "100")
            MOVIE_GENRES[genre]?.let { put("with_genres", "$it") }
            // Out to watch at home (digital, disc or TV): a film only in cinemas has no good copy yet.
            put("with_release_type", "4|5|6")
            put("region", "US")
            put("release_date.lte", iso(today))
        } else {
            put("first_air_date.lte", iso(today))
            if (sort == NEW) put("first_air_date.gte", iso(today - 274))
            put("vote_count.gte", if (sort == TOP) "300" else if (sort == NEW) "5" else "50")
            SHOW_GENRES[genre]?.let { put("with_genres", "$it") }
            // News, talk and soaps, which run daily, would fill "popular"; reality only when asked for.
            put("without_genres", if (genre == "Reality") "10763,10767" else "10763,10764,10767,10766")
        }
    }

    private fun iso(day: Long): String = IguaniTime.ymd(day).let {
        "${it.year}-${it.month.toString().padStart(2, '0')}-${it.day.toString().padStart(2, '0')}"
    }
}
