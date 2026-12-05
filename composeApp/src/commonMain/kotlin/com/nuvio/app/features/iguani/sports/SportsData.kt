package com.nuvio.app.features.iguani.sports

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.iguani.IguaniTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * iGuani Sports data, ported from the TV app (nuvio-arc, ui/screens/sports/SportsData.kt): today's scoreboard from
 * the Sports worker ([SCORES_URL]), which reads ESPN's public scoreboards and matches each game to our stream game
 * ("sports:<key>", the same id the Sports Live catalog lists, type "tv"). Live games we carry that ESPN doesn't
 * list come as simple cards (kind = "extra").
 */
internal const val SCORES_URL = "https://nuvio-sports.nuvio-cw.workers.dev/scores.json"

/** How early a game can be started (pre-game shows, warm-ups). */
internal const val PREGAME_MS = 60 * 60_000L

/** The Sports Live addon lists its games as this type; the details page / iGuani Live plugin take it as is. */
internal const val SPORTS_META_TYPE = "tv"

internal data class SportsTeam(
    val name: String,
    val short: String,
    val abbr: String,
    /** ARGB (0xFFRRGGBB) or null. */
    val color: Long?,
    val alt: Long?,
    val logo: String?,
    val score: String?,
)

internal data class SportsGame(
    val id: String,
    /** League tag shown on the card: NFL, NBA, NCAAB, NCAAW, NHL, EPL, MLS, UCL, MLB, UFC, F1, or our league name. */
    val league: String,
    /** Our category: nfl, nba, ncaab, nhl, soccer, fights, motorsport, mlb, ncaaf, cricket, more… */
    val cat: String,
    /** "team" (two teams), "event" (UFC card, F1 race) or "extra" (a live game ESPN doesn't list). */
    val kind: String,
    /** "pre", "in" or "post". */
    val state: String,
    val detail: String,
    val startMs: Long?,
    val network: String,
    val title: String,
    val away: SportsTeam?,
    val home: SportsTeam?,
    val fighters: List<String>,
    val poster: String?,
    /** "sports:<key>" when we have links for this game. */
    val streamId: String?,
    /** Number of checked links; -1 = has sources, not counted yet; 0 = none. */
    val links: Int,
    val period: Int = 0,
    val clockSec: Int? = null,
    /** Full league name for section headers ("Premier League"); our league text for games ESPN doesn't list. */
    val leagueName: String = league,
    /** Soccer: 1-10 for the top leagues (Premier League first), 50 for the rest, 99 for games ESPN doesn't list. */
    val rank: Int = 0,
    val leagueLogo: String? = null,
) {
    val isLive get() = state == "in"
    val isUpcoming get() = state == "pre"
    val isFinal get() = state == "post"
    val hasLinks get() = streamId != null && links != 0

    /** Within an hour of the start: the pre-game show is usually on and the sources already carry the stream. */
    val isPregame get() = isUpcoming && (startMs?.let { it - IguaniTime.now() <= PREGAME_MS } ?: false)

    /** Plays now: live (or in its pre-game hour), and a source carries it. */
    val playable get() = (isLive || isPregame) && hasLinks

    /** Key used for "My teams": league + abbreviation (pro), league + full name (college, soccer). Same as the TV. */
    fun teamKey(t: SportsTeam): String {
        val lg = if (league == "NCAAW") "NCAAB" else league
        return if (league in setOf("NFL", "NBA", "NHL", "MLB")) "$lg:${t.abbr}" else "$lg:${t.name}"
    }
}

internal data class SportsBoard(val games: List<SportsGame>, val loadedAtMs: Long)

internal object SportsRepository {
    private val log = Logger.withTag("IguaniSports")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _board = MutableStateFlow<SportsBoard?>(null)
    val board: StateFlow<SportsBoard?> = _board.asStateFlow()

    val cached: SportsBoard? get() = _board.value

    /** Today's board; on a network failure the last good copy. */
    suspend fun load(): SportsBoard? {
        val fresh = runCatching { parse(httpGetText(SCORES_URL)) }
            .onFailure { log.w { "scores.json failed: ${it.message}" } }
            .getOrNull()
        if (fresh != null && fresh.games.isNotEmpty()) _board.value = fresh
        return fresh?.takeIf { it.games.isNotEmpty() } ?: _board.value ?: fresh
    }

    fun parse(text: String): SportsBoard {
        val root = json.parseToJsonElement(text) as? JsonObject ?: return SportsBoard(emptyList(), IguaniTime.now())
        val arr = root["games"] as? JsonArray
        val out = ArrayList<SportsGame>(arr?.size ?: 0)
        arr?.forEach { el ->
            val g = el as? JsonObject ?: return@forEach
            val id = g.str("id") ?: return@forEach
            val fighters = (g["fighters"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
                .orEmpty()
            out += SportsGame(
                id = id,
                league = g.str("lg").orEmpty(),
                cat = g.str("cat") ?: "more",
                kind = g.str("kind") ?: "team",
                state = g.str("state") ?: "pre",
                detail = g.str("detail").orEmpty(),
                startMs = g.long("start")?.takeIf { it > 0 },
                network = g.str("net").orEmpty(),
                title = g.str("title").orEmpty(),
                away = team(g["away"] as? JsonObject),
                home = team(g["home"] as? JsonObject),
                fighters = fighters,
                poster = g.str("poster"),
                streamId = g.str("streamId"),
                links = g.int("links") ?: 0,
                period = g.int("period") ?: 0,
                clockSec = g.int("clock"),
                leagueName = g.str("lgName") ?: g.str("lg").orEmpty(),
                rank = g.int("rank") ?: 0,
                leagueLogo = g.str("lgLogo"),
            )
        }
        return SportsBoard(out, IguaniTime.now())
    }

    private fun team(o: JsonObject?): SportsTeam? {
        o ?: return null
        return SportsTeam(
            name = o.str("name").orEmpty(),
            short = o.str("short").orEmpty(),
            abbr = o.str("abbr").orEmpty(),
            color = parseColor(o.str("color")),
            alt = parseColor(o.str("alt")),
            logo = o.str("logo"),
            score = o.str("score"),
        )
    }
}

internal fun parseColor(s: String?): Long? {
    val hex = s?.trim()?.removePrefix("#") ?: return null
    if (hex.length != 6) return null
    return hex.toLongOrNull(16)?.let { 0xFF000000L or it }
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
