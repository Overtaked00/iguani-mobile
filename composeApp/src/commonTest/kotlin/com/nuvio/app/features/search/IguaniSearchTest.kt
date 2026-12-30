package com.nuvio.app.features.search

import com.nuvio.app.features.home.MetaPreview
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IguaniSearchTest {
    private fun film(id: String, name: String, poster: String? = "p") = MetaPreview(id = id, type = "movie", name = name, poster = poster)

    @Test
    fun aTypoStillFindsTheFilmAndExactTitlesStayFirst() {
        assertEquals(listOf("gump", "x"), mergeSearch(listOf(film("x", "Forest")), listOf(film("gump", "Forrest Gump")), "forest gump").map { it.id })
        assertEquals(
            listOf("exact", "best", "other"),
            mergeSearch(listOf(film("other", "Up in the Air"), film("exact", "Up")), listOf(film("best", "Upgrade"), film("exact", "Up")), "up").map { it.id },
        )
    }

    @Test
    fun accentsAndPunctuationDoNotMatter() {
        val list = listOf(film("a", "The Story of WALL"), film("w", "WALL·E"), film("r", "Rubí"))
        assertEquals("w", list.rankedForQuery("walle").first().id)
        assertEquals("r", list.rankedForQuery("rubi").first().id)
        assertEquals("b", listOf(film("a", "Up", poster = null), film("b", "Up")).rankedForQuery("up").first().id)
    }

    @Test
    fun discoverAsksForWhatCanBeWatchedAtHome() {
        assertEquals(listOf("Popular", "New", "Top rated"), IguaniExplore.options.filter { it.type == "movie" }.map { it.catalogName })
        val new = IguaniExplore.query(isMovie = true, sort = "new", genre = "Horror", today = 0)
        assertEquals("27", new["with_genres"])
        assertEquals("1970-01-01", new["primary_release_date.lte"])
        assertEquals("4|5|6", new["with_release_type"])
        assertTrue("10764" in IguaniExplore.query(false, "popular", null, 0)["without_genres"]!!)
        assertFalse("10764" in IguaniExplore.query(false, "popular", "Reality", 0)["without_genres"]!!)
    }
}
