package com.nuvio.app.features.iguani

import com.nuvio.app.features.iguani.livetv.LiveChannel
import com.nuvio.app.features.iguani.livetv.LiveProgram
import com.nuvio.app.features.iguani.livetv.hasNoTimes
import com.nuvio.app.features.iguani.sports.SportsGame
import com.nuvio.app.features.iguani.sports.UpcomingGames
import com.nuvio.app.features.iguani.sports.nextGamesPills
import com.nuvio.app.features.iguani.sports.otherDay
import com.nuvio.app.features.iguani.sports.sportsSectionsFor
import com.nuvio.app.features.iguani.sports.wantsNextGames
import com.nuvio.app.features.iguani.sports.withNextGames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpcomingGamesTest {
    private val now = IguaniTime.parseInstant("2026-12-29T17:00Z")!!

    private fun side(where: String, name: String) =
        """{"homeAway":"$where","team":{"displayName":"$name","abbreviation":"${name.take(3)}","color":"ff0000","logo":"https://a.espncdn.com/i/x.png"}}"""

    private fun event(id: String, date: String, state: String = "pre", description: String = "Scheduled", league: String = "700") =
        """{"id":"$id","uid":"s:600~l:$league~e:$id","date":"$date","name":"A at B",
           "status":{"type":{"state":"$state","description":"$description"}},
           "competitions":[{"broadcasts":[{"names":["USA"]}],"competitors":[${side("home", "Coventry")},${side("away", "Brentford")}]}]}"""

    @Test
    fun onlyGamesStillToBePlayedInKnownLeaguesAreRead() {
        val text = """{"events":[${event("1", "2026-12-30T19:30Z")},${event("2", "2026-12-28T19:30Z")},
            ${event("3", "2026-12-30T19:30Z", description = "Postponed")},${event("4", "2026-12-30T19:30Z", state = "post")},
            ${event("5", "2026-12-30T19:30Z", league = "1")}]}"""
        val game = UpcomingGames.parse(text, now, "soccer").single()
        assertEquals("espn:EPL:1", game.id)
        assertEquals("Premier League", game.leagueName)
        assertEquals("USA", game.network)
        assertEquals("Brentford", game.away?.name)
        assertEquals("https://a.espncdn.com/combiner/i?img=/i/x.png&w=160&h=160", game.home?.logo)
        assertFalse(game.hasLinks)
        assertEquals(emptyList(), UpcomingGames.parse("not json", now, "nba"))
    }

    @Test
    fun aRaceAndAFightCard() {
        val f1 = """{"events":[{"id":"9","date":"2027-03-12T11:30Z","name":"Bahrain Grand Prix","status":{"type":{"state":"pre"}},
            "competitions":[{"type":{"abbreviation":"FP1"},"date":"2027-03-12T11:30Z"},{"type":{"abbreviation":"Race"},"date":"2027-03-14T15:00Z"}]}]}"""
        assertEquals(IguaniTime.parseInstant("2027-03-14T15:00Z"), UpcomingGames.parse(f1, now, "motorsport").single().startMs)
        val ufc = """{"events":[{"id":"8","date":"2027-01-16T22:00Z","name":"UFC Fight Night","status":{"type":{"state":"pre"}},
            "competitions":[{"competitors":[{"athlete":{"displayName":"X"}}]},{"competitors":[{"athlete":{"displayName":"Rodriguez"}},{"athlete":{"displayName":"Garcia"}}]}]}]}"""
        assertEquals(listOf("Rodriguez", "Garcia"), UpcomingGames.parse(ufc, now, "fights").single().fighters)
    }

    @Test
    fun anEmptyPageShowsTheNextGamesAndTomorrowIsNotLaterToday() {
        val far = game("far", now + 3 * IguaniTime.DAY_MS)
        val today = game("today", now + 60_000L)
        val empty = sportsSectionsFor("nba", emptyList(), emptySet(), now)
        assertTrue(wantsNextGames("nba", empty))
        assertFalse(wantsNextGames("my", empty))
        assertEquals(listOf("Coming up"), withNextGames("nba", empty, emptyList(), listOf(far), now).map { it.title })
        assertEquals(listOf("Later today", "Coming up"), sportsSectionsFor("nba", listOf(far, today), emptySet(), now).map { it.title })
        assertFalse(wantsNextGames("nba", sportsSectionsFor("nba", listOf(far), emptySet(), now)))
        assertEquals(emptyList(), nextGamesPills("live", listOf(far)))
        assertEquals(listOf("nhl"), nextGamesPills("nhl", listOf(far)))
        assertNull(otherDay(now + 60_000L, now))
        assertEquals("tomorrow", otherDay(now + IguaniTime.DAY_MS, now))
    }

    @Test
    fun aChannelWithoutAScheduleHasNoTimes() {
        fun show(title: String, hours: Int) = LiveProgram(now - 1, now + hours * IguaniTime.HOUR_MS, title, null, null, null, false)
        val channel = LiveChannel("sports:ch:ae", 1, "A&E", "Entertainment", null, true, listOf(show("A&E", 12), show("Later", 14)))
        assertTrue(show("A&E", 12).hasNoTimes(channel))
        assertFalse(show("The First 48", 12).hasNoTimes(channel))
        assertFalse(show("A&E", 1).hasNoTimes(channel))
        assertEquals(emptyList(), channel.upNext(now))
    }

    private fun game(id: String, start: Long) = SportsGame(
        id = id, league = "NBA", cat = "nba", kind = "event", state = "pre", detail = "", startMs = start, network = "", title = id,
        away = null, home = null, fighters = emptyList(), poster = null, streamId = null, links = 0,
    )
}
