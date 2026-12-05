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

internal fun sportsSectionsFor(pill: String, all: List<SportsGame>, followed: Set<String>, now: Long): List<SportsSection> {
    fun byState(list: List<SportsGame>) = listOf(
        SportsSection("Live now", list.filter { it.isLive }.orderedFor(followed)),
        SportsSection("Later today", list.filter { it.isUpcoming }.orderedFor(followed)),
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
        "later" -> listOf(SportsSection("Later today", all.filter { it.isUpcoming }.orderedFor(followed)))
        "soccer" -> soccerSections(all.filter { it.cat == "soccer" }, followed)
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
    game.isUpcoming -> game.startMs?.let { "Starts ${IguaniTime.time(it)}" } ?: "Not started"
    game.isFinal -> "Final"
    else -> "No link yet"
}

/** Why a game can't be opened, as the TV says it; null when it can (it has a stream id). */
internal fun sportsCannotOpenReason(g: SportsGame): String? = when {
    g.streamId != null -> null
    g.isUpcoming -> g.startMs?.let {
        "Starts at ${IguaniTime.time(it)} · you can tune in from ${IguaniTime.time(it - PREGAME_MS)}"
    } ?: "Not started yet"
    g.isFinal -> "This game has finished"
    else -> "No link yet for this game · scores only"
}
