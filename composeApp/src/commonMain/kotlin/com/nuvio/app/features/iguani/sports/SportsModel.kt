package com.nuvio.app.features.iguani.sports

import com.nuvio.app.features.iguani.IguaniTime

/** A league / filter pill, as on the TV. */
internal data class SportsPill(val id: String, val label: String)

internal val SPORTS_PILLS = listOf(
    SportsPill("live", "Live now"), SportsPill("my", "★ My teams"), SportsPill("all", "All"), SportsPill("nfl", "NFL"),
    SportsPill("ncaaf", "College FB"), SportsPill("nba", "NBA"), SportsPill("ncaab", "College BB"), SportsPill("nhl", "NHL"),
    SportsPill("soccer", "Soccer"), SportsPill("fights", "UFC · Boxing"), SportsPill("motorsport", "F1"),
    SportsPill("later", "Later today"),
)

/** One line of the grid: a section title (full width) or a game card. */
internal sealed class SportsGridRow(val key: String) {
    class Header(val title: String, val sub: String?, val logo: String? = null) : SportsGridRow("h:$title")
    class Game(val game: SportsGame) : SportsGridRow(game.id)
}

internal data class SportsSection(val title: String, val games: List<SportsGame>, val logo: String? = null)

/** My teams first, then games we can play, then the server's order (live by league, upcoming by start time). */
internal fun List<SportsGame>.orderedFor(followed: Set<String>): List<SportsGame> =
    sortedWith(
        compareBy<SportsGame> { if (SportsStore.isMyGame(it, followed)) 0 else 1 }
            .thenBy { if (it.hasLinks) 0 else 1 },
    )

private val GENERIC_SOCCER = setOf("", "soccer", "football", "more sports")

/**
 * Soccer by league: the top leagues by the worker's rank, then the rest A-Z, "Other" last. Inside a league: live,
 * then upcoming by kick-off, then finished.
 */
private fun soccerSections(list: List<SportsGame>, followed: Set<String>): List<SportsSection> {
    fun nameOf(g: SportsGame): String =
        if (g.kind == "extra" && g.leagueName.trim().lowercase() in GENERIC_SOCCER) "Other" else g.leagueName.ifBlank { "Other" }
    val stateOrder = mapOf("in" to 0, "pre" to 1, "post" to 2)
    return list.groupBy(::nameOf).map { (name, games) ->
        val sorted = games.orderedFor(followed).sortedWith(
            compareBy<SportsGame> { stateOrder[it.state] ?: 3 }
                .thenBy { if (it.isUpcoming) it.startMs ?: Long.MAX_VALUE else 0L },
        )
        SportsSection(name, sorted, games.firstNotNullOfOrNull { it.leagueLogo })
    }.sortedWith(
        compareBy<SportsSection> { s ->
            if (s.title == "Other") 1000 else s.games.minOf { g -> if (g.rank in 1..10) g.rank else 50 }
        }.thenBy { it.title.lowercase() },
    )
}

/** "tomorrow" or "Tue Dec 29" for a game on another day; null for today's. */
internal fun otherDay(ms: Long, now: Long = IguaniTime.now()): String? {
    val day = IguaniTime.epochDay(ms)
    return when (day - IguaniTime.epochDay(now)) {
        0L -> null
        1L -> "tomorrow"
        else -> "${IguaniTime.weekdayShort(day)} ${IguaniTime.shortDate(day)}"
    }
}

/** "at 2:30 PM", "tomorrow at 1:00 PM" or "Tue Dec 29 at 2:30 PM". */
internal fun startsWhen(ms: Long, now: Long = IguaniTime.now()): String =
    listOfNotNull(otherDay(ms, now), "at ${IguaniTime.time(ms)}").joinToString(" ")

private const val NEXT_GAMES = "Coming up"

/** Pills that are not of one sport. */
private val MIXED = setOf("live", "all", "later")

/** A page with nothing on or coming shows the next games instead of an empty screen. */
internal fun wantsNextGames(pill: String, sections: List<SportsSection>): Boolean =
    pill != "my" && sections.none { s -> s.games.any { it.isLive || it.isUpcoming } }

/** The sports to read ahead for a pill; every sport together only when the board has nothing left at all. */
internal fun nextGamesPills(pill: String, board: List<SportsGame>): List<String> = when {
    pill !in MIXED -> listOf(pill)
    board.any { it.isUpcoming } -> emptyList()
    else -> listOf("nba", "nfl")
}

/** [sections] with the next games: the board's own first (they know their links), then the [fetched] ones. */
internal fun withNextGames(
    pill: String, sections: List<SportsSection>, board: List<SportsGame>, fetched: List<SportsGame>, now: Long,
): List<SportsSection> {
    val ours = board.filter { it.isUpcoming && (pill in MIXED || it.cat == pill) }
    val known = board.map { it.id }.toSet()
    val next = (ours + fetched.filter { it.id !in known }).distinctBy { it.id }
        .filter { (it.startMs ?: 0L) > now }.sortedBy { it.startMs }.take(UpcomingGames.MAX_GAMES)
    return if (next.isEmpty()) sections else listOf(SportsSection(NEXT_GAMES, next)) + sections
}

/** "Liga Nacional de Básquet": the server's guess from "Liga" is soccer, the league's own name says otherwise. */
private fun isOtherBallGame(g: SportsGame): Boolean =
    g.kind == "extra" && OTHER_BALL.containsMatchIn("${g.leagueName} ${g.league}")

private val OTHER_BALL = Regex("b[aá]squet|basket|baloncesto|v[oó]l[ei]|volley|handball|balonmano", RegexOption.IGNORE_CASE)

internal fun sportsSectionsFor(pill: String, all: List<SportsGame>, followed: Set<String>, now: Long): List<SportsSection> {
    // the board reaches into tomorrow: those are not "later today"
    fun later(list: List<SportsGame>): List<SportsSection> = list.filter { it.isUpcoming }.orderedFor(followed)
        .partition { g -> g.startMs?.let { otherDay(it, now) } == null }
        .let { (today, after) -> listOf(SportsSection("Later today", today), SportsSection(NEXT_GAMES, after)) }
    fun byState(list: List<SportsGame>) = listOf(
        SportsSection("Live now", list.filter { it.isLive }.orderedFor(followed)),
    ) + later(list) + listOf(
        SportsSection("Final", list.filter { it.isFinal }.orderedFor(followed)),
    )
    return when (pill) {
        "live" -> listOf(
            SportsSection("Live now", all.filter { it.isLive }.orderedFor(followed)),
            SportsSection(
                "Starting soon",
                all.filter { it.isUpcoming && (it.startMs ?: Long.MAX_VALUE) <= now + 3 * IguaniTime.HOUR_MS }.orderedFor(followed),
            ),
        )
        "my" -> byState(all.filter { SportsStore.isMyGame(it, followed) })
        "all" -> byState(all)
        "later" -> later(all)
        "soccer" -> soccerSections(all.filter { it.cat == "soccer" && !isOtherBallGame(it) }, followed)
        else -> byState(all.filter { it.cat == pill })
    }.filter { it.games.isNotEmpty() }
}

internal fun sportsGridRows(sections: List<SportsSection>): List<SportsGridRow> = buildList {
    sections.forEachIndexed { i, sec ->
        add(SportsGridRow.Header(sec.title, if (i == 0 && sec.title == "Live now") "scores update every minute" else null, sec.logo))
        sec.games.forEach { add(SportsGridRow.Game(it)) }
    }
}

/** "4:16 - 1st · Fox" for a live game, "CBS" for an upcoming one, "No link yet" when nobody carries it. */
internal fun sportsBottomLine(g: SportsGame): String {
    val parts = mutableListOf<String>()
    if (g.kind == "extra") {
        parts += g.league
        if (g.links > 0) parts += "${g.links} links"
    } else {
        if (!g.isUpcoming && g.detail.isNotBlank()) parts += g.detail
        if (g.network.isNotBlank()) parts += g.network
    }
    if (!g.isFinal && !g.hasLinks) parts += "No link yet"
    return parts.joinToString(" · ")
}

internal fun sportsEmptyMessage(pill: String): String = when (pill) {
    "my" -> "Follow a team from a game's ★ Follow team button and its games show up here."
    "later" -> "Nothing else on today."
    "live" -> "No games on right now."
    else -> "No ${SPORTS_PILLS.firstOrNull { it.id == pill }?.label ?: ""} games today."
}

internal fun sportsWatchLabel(game: SportsGame): String = when {
    game.playable && game.isPregame -> "▶  Watch pre-game"
    game.playable -> "▶  Watch live"
    // a team game's time stands between the two teams already
    game.isUpcoming -> game.startMs?.let { ms ->
        otherDay(ms)?.takeIf { game.kind == "team" }?.let { "Starts $it" } ?: "Starts ${startsWhen(ms).removePrefix("at ")}"
    } ?: "Not started"
    game.isFinal -> "Final"
    else -> "No link yet"
}

/** Why a game can't be opened, as the TV says it; null when it can (it has a stream id). */
internal fun sportsCannotOpenReason(g: SportsGame): String? = when {
    g.streamId != null -> null
    g.isUpcoming -> g.startMs?.let {
        "Starts ${startsWhen(it)} · you can tune in from ${IguaniTime.time(it - PREGAME_MS)}"
    } ?: "Not started yet"
    g.isFinal -> "This game has finished"
    else -> "No link yet for this game · scores only"
}
