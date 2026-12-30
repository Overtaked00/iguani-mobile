package com.nuvio.app.features.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrendingShowsRowTest {
    @Test
    fun trendingShowsGoRightUnderTrendingMovies() {
        assertEquals(
            listOf("services", TRENDING_MOVIES_KEY, TRENDING_SHOWS_KEY, "sports", "genres"),
            trendingShowsUnderMovies(listOf("services", TRENDING_MOVIES_KEY, "sports", "genres", TRENDING_SHOWS_KEY)),
        )
        assertNull(trendingShowsUnderMovies(listOf("services", TRENDING_SHOWS_KEY)))
        assertNull(trendingShowsUnderMovies(listOf("services", TRENDING_MOVIES_KEY)))
    }
}
