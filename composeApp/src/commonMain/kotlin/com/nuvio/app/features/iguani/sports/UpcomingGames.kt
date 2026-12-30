package com.nuvio.app.features.iguani.sports

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.iguani.IguaniTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * iGuani, ported from the TV app (nuvio-arc ui/screens/sports/UpcomingGames.kt): the next games of a sport, for a page
 * with nothing on (the scoreboard only reaches 18 hours ahead). From ESPN's public scoreboards, read only when such a
 * page is on show and kept for [TTL_MS].
 */
internal object UpcomingGames {
    private val log = Logger.withTag("UpcomingGames")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/"
    private const val TTL_MS = 30 * 60_000L
    private const val MAX_DAYS = 7
    /** F1 rests from December to March. */
    private const val MAX_MONTHS = 4
    /** Enough games: no need to read further ahead. */
    private const val ENOUGH = 8
    const val MAX_GAMES = 24

    /** [tag] and [name] as the scoreboard server writes them, so followed teams work the same. */
    private class League(val id: String, val tag: String, val name: String, val rank: Int = 50)

    private val LEAGUES = listOf(
        League("700", "EPL", "Premier League", 1), League("740", "LALIGA", "LaLiga", 2),
        League("730", "SERIEA", "Serie A", 3), League("720", "BUND", "Bundesliga", 4),
        League("710", "LIGUE1", "Ligue 1", 5), League("775", "UCL", "Champions League", 6),
        League("776", "UEL", "Europa League", 7), League("20296", "UECL", "Conference League", 8),
        League("770", "MLS", "MLS", 9), League("760", "LIGAMX", "Liga MX", 10),
        League("660", "LIGAPRO", "LigaPro Ecuador"), League("5454", "SUDAM", "Copa Sudamericana"),
        League("783", "LIBERT", "Copa Libertadores"), League("715", "POR", "Liga Portugal"),
        League("725", "ERED", "Eredivisie"), League("630", "BRA", "Brasileirão"),
        League("745", "ARG", "Liga Profesional Argentina"), League("640", "CHI", "Primera División de Chile"),
        League("735", "SPFL", "Scottish Premiership"), League("3946", "TUR", "Süper Lig"),
        League("3922", "FRIENDLY", "International Friendly"),
    )

    private enum class By { DAY, MONTH, WHOLE }

    /** By the page's pill: ESPN's path, our tag, and how its schedule is read. */
    private class Sport(
        val pill: String, val path: String, val tag: String, val by: By, val query: String = "", val event: Boolean = false,
    )

    private val SPORTS = listOf(
        Sport("soccer", "soccer/all", "", By.DAY, "&limit=300"),
        Sport("nfl", "football/nfl", "NFL", By.MONTH),
        // answers with the whole bowl season, or the week
        Sport("ncaaf", "football/college-football", "NCAAF", By.WHOLE),
        Sport("nba", "basketball/nba", "NBA", By.DAY),
        Sport("ncaab", "basketball/mens-college-basketball", "NCAAB", By.DAY, "&groups=50&limit=300"),
        Sport("nhl", "hockey/nhl", "NHL", By.DAY),
        Sport("fights", "mma/ufc", "UFC", By.MONTH, event = true),
        Sport("motorsport", "racing/f1", "F1", By.MONTH, event = true),
    )

    private class Kept(val games: List<SportsGame>, val atMs: Long)

    private val kept = HashMap<String, Kept>()
    private val mutex = Mutex()

    /** The next games of a pill ("nfl", "soccer"…), soonest first. */
    suspend fun load(pill: String): List<SportsGame> = withContext(Dispatchers.Default) {
        val sport = SPORTS.firstOrNull { it.pill == pill } ?: return@withContext emptyList()
        mutex.withLock {
            val now = IguaniTime.now()
            kept[pill]?.takeIf { now - it.atMs < TTL_MS }?.let { return@withLock it.games }
            val found = ArrayList<SportsGame>()
            var answered = false
            for (date in datesFor(sport, now)) {
                val ask = (if (date.isEmpty()) "" else "dates=$date") + sport.query
                val text = get("${sport.path}/scoreboard?$ask") ?: break
                answered = true
                found += parse(text, now, pill)
                if (found.size >= if (sport.event) 1 else ENOUGH) break
            }
            val games = found.distinctBy { it.id }.sortedBy { it.startMs }.take(MAX_GAMES)
            if (answered) kept[pill] = Kept(games, now)
            games
        }
    }

    /** The days or months to ask for, one by one: ESPN goes by Eastern days and refuses ranges. */
    private fun datesFor(sport: Sport, now: Long): List<String> {
        val today = (now - 5 * IguaniTime.HOUR_MS).floorDiv(IguaniTime.DAY_MS)
        fun two(n: Int) = n.toString().padStart(2, '0')
        return when (sport.by) {
            By.WHOLE -> listOf("")
            By.DAY -> (0 until MAX_DAYS).map { IguaniTime.ymd(today + it).let { d -> "${d.year}${two(d.month)}${two(d.day)}" } }
            By.MONTH -> IguaniTime.ymd(today).let { d ->
                (0 until MAX_MONTHS).map { i -> (d.month - 1 + i).let { m -> "${d.year + m / 12}${two(m % 12 + 1)}" } }
            }
        }
    }

    private suspend fun get(path: String): String? = try {
        httpGetText(BASE + path)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.w { "$path: ${e.message}" }
        null
    }

    /** The games of [text] that start after [now]; for soccer only the leagues we know. */
    fun parse(text: String, now: Long, pill: String): List<SportsGame> {
        val sport = SPORTS.firstOrNull { it.pill == pill } ?: return emptyList()
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return emptyList()
        return root.objects("events").filter(::willBePlayed).mapNotNull { e ->
            when {
                sport.event -> eventGame(e, sport, now)
                pill == "soccer" -> {
                    val id = LEAGUE_ID.find(e.str("uid").orEmpty())?.groupValues?.get(1)
                    val league = LEAGUES.firstOrNull { it.id == id } ?: return@mapNotNull null
                    teamGame(e, league.tag, pill, now)?.copy(leagueName = league.name, rank = league.rank)
                }
                else -> teamGame(e, sport.tag, pill, now)
            }
        }
    }

    private val LEAGUE_ID = Regex("~l:([0-9]+)")
    private val OFF = Regex("postponed|cancell?ed", RegexOption.IGNORE_CASE)

    private fun willBePlayed(e: JsonObject): Boolean {
        val status = e.obj("status")?.obj("type") ?: return false
        return status.str("state") == "pre" && !OFF.containsMatchIn(status.str("description").orEmpty())
    }

    private fun channel(comp: JsonObject): String =
        ((comp.objects("broadcasts").firstOrNull()?.get("names") as? JsonArray)?.firstOrNull() as? JsonPrimitive)
            ?.contentOrNull.orEmpty()

    private fun teamGame(e: JsonObject, tag: String, cat: String, now: Long): SportsGame? {
        val start = IguaniTime.parseInstant(e.str("date"))?.takeIf { it > now } ?: return null
        val comp = e.objects("competitions").firstOrNull() ?: return null
        val sides = comp.objects("competitors")
        val away = team(sides.firstOrNull { it.str("homeAway") == "away" }) ?: return null
        val home = team(sides.firstOrNull { it.str("homeAway") == "home" }) ?: return null
        return SportsGame(
            id = "espn:$tag:${e.str("id")}", league = tag, cat = cat, kind = "team", state = "pre", detail = "",
            startMs = start, network = channel(comp), title = e.str("name").orEmpty(), away = away, home = home,
            fighters = emptyList(), poster = null, streamId = null, links = 0,
        )
    }

    /** A UFC card (its main event is listed last) or a Grand Prix (the race, not the practice it opens with). */
    private fun eventGame(e: JsonObject, sport: Sport, now: Long): SportsGame? {
        val comps = e.objects("competitions")
        val race = comps.firstOrNull { it.obj("type")?.str("abbreviation").equals("Race", ignoreCase = true) }
        val main = race ?: comps.lastOrNull() ?: return null
        val start = IguaniTime.parseInstant((race ?: e).str("date"))?.takeIf { it > now } ?: return null
        val names = if (race != null) emptyList() else main.objects("competitors").mapNotNull { it.obj("athlete")?.str("displayName") }
        return SportsGame(
            id = "espn:${sport.tag}:${e.str("id")}", league = sport.tag, cat = sport.pill, kind = "event", state = "pre",
            detail = "", startMs = start, network = channel(main), title = e.str("name").orEmpty(), away = null, home = null,
            fighters = names.take(2), poster = null, streamId = null, links = 0,
        )
    }

    private fun team(side: JsonObject?): SportsTeam? {
        val t = side?.obj("team") ?: return null
        val name = t.str("displayName").orEmpty()
        return SportsTeam(
            name = name, short = t.str("shortDisplayName") ?: name, abbr = t.str("abbreviation").orEmpty(),
            color = parseColor(t.str("color")), alt = parseColor(t.str("alternateColor")),
            // the small size the scoreboard server asks for too
            logo = t.str("logo")?.replace("https://a.espncdn.com/i/", "https://a.espncdn.com/combiner/i?img=/i/")
                ?.let { if ("combiner" in it) "$it&w=160&h=160" else it },
            score = null,
        )
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
