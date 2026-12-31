package com.nuvio.app.features.tmdb

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TheaterFilmsTest {
    private fun only(dates: String, providers: String = "", today: String = "2026-12-30") = theaterOnly(
        TheaterFilms.parse(
            """{"title":"x","release_dates":{"results":[{"iso_3166_1":"US","release_dates":[$dates]}]},
               "watch/providers":{"results":{$providers}}}""",
        ),
        today,
    )

    private fun date(day: String, type: Int) = """{"certification":"R","release_date":"${day}T00:00:00.000Z","type":$type}"""

    // Werwulf
    private val werwulf = date("2026-12-09", 1) + "," + date("2026-12-25", 3)

    @Test
    fun onlyInTheaters() {
        assertTrue(only(werwulf))
        val preOrder = """"CA":{"link":"https://x","buy":[{"provider_id":2,"provider_name":"Store"}]}"""
        assertTrue(only(werwulf, preOrder))
        assertTrue(only(werwulf + "," + date("2027-01-20", 4)))
    }

    @Test
    fun outAtHome() {
        assertFalse(only(werwulf + "," + date("2027-01-20", 4), today = "2027-01-20"))
        listOf(4, 5, 6).forEach { assertFalse(only(werwulf + "," + date("2026-12-29", it))) }
        assertFalse(only(werwulf, """"US":{"rent":[{"provider_id":2}]}"""))
        assertFalse(only(werwulf, """"IN":{"flatrate":[{"provider_id":8}]}"""))
    }

    @Test
    fun oldUnopenedOrUnknownFilmsAreLeftAlone() {
        assertFalse(only(date("1987-05-01", 3)))
        assertFalse(only(date("2027-02-01", 3)))
        assertFalse(only(date("2026-12-09", 1)))
        assertFalse(only(""))
        assertFalse(theaterOnly(TmdbTheaterFacts(), "2026-12-30"))
    }
}
