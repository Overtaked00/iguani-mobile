package com.nuvio.app.features.iguani.calendar

import co.touchlab.kermit.Logger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.iguani.IguaniPlatform
import com.nuvio.app.features.iguani.IguaniTime
import com.nuvio.app.features.iguani.sports.SportsGame
import com.nuvio.app.features.iguani.sports.SportsRepository
import com.nuvio.app.features.iguani.sports.SportsStore
import com.nuvio.app.features.iguani.sports.SportsTeam
import com.nuvio.app.features.iguani.sports.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * The next 7 days of games of the viewer's followed teams (SportsStore.teams(), keys like "NBA:LAL" or
 * "NCAAB:Duke Blue Devils"), from ESPN's public team schedule
 * (https://site.api.espn.com/apis/site/v2/sports/<sport>/<league>/teams/<team>/schedule), as on the TV
 * (nuvio-arc ui/screens/calendar/FollowedTeamSchedule.kt). One request per followed team, at most every 6 h.
 * College / soccer keys carry a team NAME: its ESPN id is looked up once from the league's team list and kept.
 */
internal object FollowedTeamSchedule {
    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/"
    private const val TTL_MS = 6 * IguaniTime.HOUR_MS
    private const val DAYS_MS = 7 * IguaniTime.DAY_MS
    private const val ID_KEY = "iguani_espn_team_id_"

    private val log = Logger.withTag("FollowedSchedule")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _games = MutableStateFlow<List<SportsGame>>(emptyList())
    /** Upcoming games (soonest first) of followed teams. */
    val games: StateFlow<List<SportsGame>> = _games.asStateFlow()

    /** Our league tag -> ESPN sport/league path and our sports category. */
    private val LEAGUES = mapOf(
        "NFL" to ("football/nfl" to "nfl"),
        "NBA" to ("basketball/nba" to "nba"),
        "WNBA" to ("basketball/wnba" to "nba"),
        "NHL" to ("hockey/nhl" to "nhl"),
        "MLB" to ("baseball/mlb" to "mlb"),
        "NCAAF" to ("football/college-football" to "ncaaf"),
        "NCAAB" to ("basketball/mens-college-basketball" to "ncaab"),
        "EPL" to ("soccer/eng.1" to "soccer"),
        "MLS" to ("soccer/usa.1" to "soccer"),
        "UCL" to ("soccer/uefa.champions" to "soccer"),
    )

    /** Leagues whose team keys hold the abbreviation, which ESPN takes as the team in the URL. */
    private val BY_ABBR = setOf("NFL", "NBA", "WNBA", "NHL", "MLB")

    private val cache = mutableMapOf<String, Pair<Long, String>>()

    private suspend fun get(url: String): String? =
        runCatching { httpGetText(url) }.onFailure { log.w { "fetch failed: $url (${it.message})" } }.getOrNull()

    private fun safe(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "_")

    /** The ESPN team id for a team NAME (college, soccer); looked up once per team, then kept. */
    private suspend fun teamIdByName(league: String, path: String, name: String): String? {
        val key = ID_KEY + safe(league) + "_" + safe(name)
        IguaniPlatform.loadString(key)?.takeIf { it.isNotBlank() }?.let { return it }
        val text = get("$BASE$path/teams?limit=1000") ?: return null
        val teams = runCatching {
            val root = json.parseToJsonElement(text) as JsonObject
            ((((root["sports"] as JsonArray)[0] as JsonObject)["leagues"] as JsonArray)[0] as JsonObject)["teams"] as JsonArray
        }.getOrNull() ?: return null
        val wanted = name.trim()
        var best: String? = null
        for (el in teams) {
            val t = (el as? JsonObject)?.get("team") as? JsonObject ?: continue
            val id = t.str("id") ?: continue
            if (t.str("displayName").equals(wanted, true)) { best = id; break }
            if (best == null && (t.str("location").equals(wanted, true) || t.str("shortDisplayName").equals(wanted, true) ||
                    t.str("name").equals(wanted, true))) best = id
        }
        best?.let { IguaniPlatform.saveString(key, it) }
        return best
    }

    private fun team(c: JsonObject?): SportsTeam? {
        val t = c?.get("team") as? JsonObject ?: return null
        val logo = ((t["logos"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("href") ?: t.str("logo")
        return SportsTeam(
            name = t.str("displayName").orEmpty(),
            short = t.str("shortDisplayName") ?: t.str("name").orEmpty(),
            abbr = t.str("abbreviation").orEmpty(),
            color = com.nuvio.app.features.iguani.sports.parseColor(t.str("color")),
            alt = null, logo = logo, score = null,
        )
    }

    /** National TV first (ESPN, TNT…), then any TV, then streaming / local. */
    private fun network(comp: JsonObject): String {
        val list = (comp["broadcasts"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return ""
        fun rank(o: JsonObject): Int {
            val national = (o["market"] as? JsonObject)?.str("type").equals("National", true)
            val tv = (o["type"] as? JsonObject)?.str("shortName").equals("TV", true)
            return (if (national) 0 else 2) + (if (tv) 0 else 1)
        }
        for (o in list.sortedBy { rank(it) }) {
            val n = (o["media"] as? JsonObject)?.str("shortName")
                ?: ((o["names"] as? JsonArray)?.firstOrNull() as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
            if (n != null) return n
        }
        return ""
    }

    private fun parse(text: String, league: String, cat: String, now: Long): List<SportsGame> {
        val events = runCatching { (json.parseToJsonElement(text) as JsonObject)["events"] as? JsonArray }.getOrNull() ?: return emptyList()
        val out = ArrayList<SportsGame>()
        for (el in events) {
            val e = el as? JsonObject ?: continue
            val id = e.str("id") ?: continue
            val start = IguaniTime.parseInstant(e.str("date")) ?: continue
            if (start < now - 4 * IguaniTime.HOUR_MS || start > now + DAYS_MS) continue
            val comp = (e["competitions"] as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
            val state = (((comp["status"] as? JsonObject)?.get("type")) as? JsonObject)?.str("state") ?: "pre"
            if (state == "post") continue
            var away: SportsTeam? = null
            var home: SportsTeam? = null
            (comp["competitors"] as? JsonArray)?.forEach { c ->
                val o = c as? JsonObject ?: return@forEach
                if (o.str("homeAway") == "home") home = team(o) else away = team(o)
            }
            out += SportsGame(
                id = "espn:$league:$id",
                league = league,
                cat = cat,
                kind = "team",
                state = state,
                detail = "",
                startMs = start,
                network = network(comp),
                title = e.str("shortName") ?: e.str("name").orEmpty(),
                away = away,
                home = home,
                fighters = emptyList(),
                poster = null,
                streamId = null,
                links = 0,
            )
        }
        return out
    }

    /** Loads (from memory when fresh, else ESPN) every followed team's next 7 days into [games]. */
    suspend fun refresh() {
        val now = IguaniTime.now()
        val all = LinkedHashMap<String, SportsGame>()
        for (key in SportsStore.teams()) {
            val league = key.substringBefore(':')
            val who = key.substringAfter(':', "").trim()
            val (path, cat) = LEAGUES[league] ?: continue
            if (who.isEmpty()) continue
            val hit = cache[key]
            val text = if (hit != null && now - hit.first < TTL_MS) {
                hit.second
            } else {
                val team = if (league in BY_ABBR) who.lowercase() else teamIdByName(league, path, who)
                (team?.let { get("$BASE$path/teams/$it/schedule") })?.also { cache[key] = now to it }
                    ?: hit?.second // a stale copy beats nothing
            } ?: continue
            parse(text, league, cat, now).forEach { if (it.id !in all) all[it.id] = it }
        }
        _games.value = all.values.sortedBy { it.startMs ?: Long.MAX_VALUE }
    }

    /** "Lakers vs Rockets": the followed team first. */
    fun titleOf(g: SportsGame): String {
        val a = g.away
        val h = g.home
        if (a == null || h == null) return g.title
        val followed = SportsStore.teams()
        val (first, second) = if (g.teamKey(h) in followed && g.teamKey(a) !in followed) h to a else a to h
        return "${first.short.ifBlank { first.name }} vs ${second.short.ifBlank { second.name }}"
    }

    /** The scoreboard's copy of a game (today's board), when it has one. */
    fun onBoard(g: SportsGame): SportsGame? = SportsRepository.cached?.games?.firstOrNull { it.id == g.id }

    /**
     * Tap on a followed team's game: its page when today's board carries it with a stream, otherwise
     * "remind me" on / off (as the TV does for games that are not on yet). Returns true when it opened the game.
     */
    fun press(g: SportsGame, onOpenGame: (SportsGame) -> Unit): Boolean {
        val board = onBoard(g)
        if (board?.streamId != null) {
            onOpenGame(board)
            return true
        }
        val on = SportsStore.toggleReminder(g.id)
        NuvioToastController.show(if (on) "🔔 We'll remind you about ${titleOf(g)}" else "Reminder removed")
        return false
    }
}
