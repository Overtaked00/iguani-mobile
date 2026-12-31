package com.nuvio.app.features.streams

import com.nuvio.app.features.debrid.DebridStreamBasics
import com.nuvio.app.features.debrid.DebridStreamMetadata
import com.nuvio.app.features.debrid.DebridStreamQuality
import com.nuvio.app.features.debrid.DebridStreamResolution
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * iGuani, ported from the TV app (nuvio-arc core/streams/SameNameTitles): tells apart films and shows that share a name.
 * The public indexes list Netflix's "ONE PIECE 2023 S01E01" under the 1999 series, and a remake under the original. The
 * year in a file's name is compared with the title's, and for episodes the stated length and the size too. Nothing is
 * hidden: a file of another title is only the last one played by itself ([StreamItem.titleDoubt]).
 */
internal object SameNameTitles {
    const val FITS = 0
    /** Can't be told, but looks like a file of another title. */
    const val UNSURE = 1
    const val OTHER_TITLE = 2

    /** How long auto-play waits for the slower sources while only another title's files are in. */
    const val WAIT_MS = 8_000L
    private const val META_WAIT_MS = 1_500L

    /** [name] as shown (it can hold a number that reads as a year), the years its files can carry, an episode's length. */
    data class Title(val name: String, val years: Set<Int>, val episodeMinutes: Int? = null)

    /** The film or episode searched; null (nothing is judged) when it is neither, or can't be told quickly. */
    suspend fun titleFor(type: String, metaId: String?, videoId: String, season: Int?, episode: Int?): Title? {
        val isFilm = type.equals("movie", ignoreCase = true)
        if (!videoId.startsWith("tt") || (!isFilm && season == null)) return null
        return try {
            val id = videoId.substringBefore(':')
            val meta = known(type, metaId ?: id) ?: known(type, id)
                ?: withTimeoutOrNull(META_WAIT_MS) { MetaDetailsRepository.fetch(type, id) }
            meta?.let { title(it, season.takeUnless { isFilm }, episode) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** How long the film runs, when its page is at hand. */
    suspend fun filmMinutes(type: String, metaId: String?, videoId: String): Int? = try {
        val meta = known(type, metaId ?: videoId) ?: known(type, videoId)
            ?: withTimeoutOrNull(META_WAIT_MS) { MetaDetailsRepository.fetch(type, videoId) }
        minutesOf(meta?.runtime)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun known(type: String, id: String): MetaDetails? = MetaDetailsRepository.peek(type, id)

    /** Null when the year is not known well enough to judge by. */
    fun title(meta: MetaDetails, season: Int?, episode: Int?): Title? {
        val video = meta.videos.firstOrNull { season != null && it.season == season && it.episode == episode }
        // some pages give a show's years only through its first episode
        val first = firstYear(meta.releaseInfo)
            ?: meta.videos.filter { it.season == 1 }.firstNotNullOfOrNull { firstYear(it.released) }
            ?: return null
        if (season == null) return Title(meta.name, setOf(first))
        val aired = firstYear(video?.released)
        // the files of a later season often carry its own year
        if (aired == null && season != 1) return null
        return Title(meta.name, setOfNotNull(first, aired), video?.runtime?.takeIf { it > 0 } ?: minutesOf(meta.runtime))
    }

    fun mark(streams: List<StreamItem>, title: Title?): List<StreamItem> =
        markAll(listOf(AddonStreamGroup(addonName = "", addonId = "", streams = streams)), title).single().streams

    /** All sources together: what one shows about the other title helps judge the rest. */
    fun markAll(groups: List<AddonStreamGroup>, title: Title?): List<AddonStreamGroup> {
        if (title == null || groups.all { it.streams.isEmpty() }) return groups
        val minutes = title.episodeMinutes
        val inName = YEAR.findAll(title.name).map { it.value.toInt() }.toSet()
        val judged = groups.map { group ->
            group.streams.map { stream ->
                val years = spans(nameOf(stream)).filterNot { it.first == it.last && it.first in inName }
                val stated = statedMinutes(stream)
                Judged(
                    stream = stream,
                    hasYear = years.isNotEmpty(),
                    lengthFits = lengthFits(stated, minutes),
                    other = isTooLong(stated, minutes) ||
                        years.isNotEmpty() && years.none { span -> title.years.any { it in (span.first - 1)..(span.last + 1) } },
                )
            }
        }
        val others = judged.flatten().filter { it.other }.map { it.basics }
        val naming = groups.map { group -> group.streams.map { namingOf(it, title.name) } }
        // only next to a file that is plainly this show: without one, the longer name may just be how it is written
        val hasPlain = judged.indices.any { g -> judged[g].indices.any { !judged[g][it].other && naming[g][it] == Naming.PLAIN } }
        return groups.mapIndexed { g, group ->
            val mine = judged[g]
            // A source can write the searched year, and even the episode's length, on any file. A streaming service's copy
            // far too big for that length gives it away: nothing it says counts then. A disc's copy can be that big.
            val madeUp = minutes != null && mine.any { it.lengthFits && it.fromStreaming && tooBigFor(it.basics, minutes) }
            val distrusted = minutes != null && mine.any {
                !it.other && !it.lengthFits && tooBigFor(it.basics, minutes) && (it.fromStreaming || looksLike(it.basics, others))
            }
            group.copy(streams = mine.mapIndexed { i, it ->
                val doubt = when {
                    it.other || hasPlain && naming[g][i] == Naming.SPIN_OFF -> OTHER_TITLE
                    madeUp -> UNSURE
                    it.lengthFits -> FITS
                    distrusted || !it.hasYear && looksLike(it.basics, others) -> UNSURE
                    else -> FITS
                }
                if (it.stream.titleDoubt == doubt) it.stream else it.stream.copy(titleDoubt = doubt)
            })
        }
    }

    private enum class Naming { PLAIN, SPIN_OFF, UNKNOWN }

    /**
     * How a file's name goes on after the show's: straight to the episode ("One Piece - 0001", "One.Piece.S01E01"), or with
     * more words and an episode without a season ("One.Piece.Log.Fish-Man.Island.Saga.EP01", a re-cut that numbers from 1).
     */
    private fun namingOf(stream: StreamItem, title: String): Naming {
        val show = plainWords(title).replace("~ ", "")
        val name = plainWords(stream.behaviorHints.filename ?: stream.title.orEmpty().lineSequence().first())
        if (show.isEmpty() || !name.startsWith("$show ")) return Naming.UNKNOWN
        val rest = name.removePrefix("$show ")
        val marker = EPISODE_MARK.find(rest) ?: return Naming.UNKNOWN
        val extra = rest.substring(0, marker.range.first).split(' ')
            .filter { word -> word.isNotEmpty() && word.none { it.isDigit() || it == '~' } && word !in NOT_PART_OF_A_NAME }
        return when {
            extra.isEmpty() -> Naming.PLAIN
            marker.groupValues[1].isNotEmpty() -> Naming.UNKNOWN // says its season: a subtitle or an arc's name
            else -> Naming.SPIN_OFF
        }
    }

    /** Lower case, single spaces, no "[Group]" in front; " - " stays as "~". */
    private fun plainWords(text: String): String =
        text.lowercase().replace(GROUP_IN_FRONT, "").replace('.', ' ').replace('_', ' ').replace(" - ", " ~ ")
            .map { if (it.isLetterOrDigit() || it == '~') it else ' ' }.joinToString("")
            .split(' ').filter { it.isNotEmpty() }.joinToString(" ")

    private class Judged(val stream: StreamItem, val hasYear: Boolean, val lengthFits: Boolean, val other: Boolean) {
        val basics: DebridStreamBasics by lazy(LazyThreadSafetyMode.NONE) { DebridStreamMetadata.basics(stream) }
        val fromStreaming get() = basics.quality == DebridStreamQuality.WEB_DL || basics.quality == DebridStreamQuality.WEBRIP
    }

    /** The length the source states ("Length: 24m", "⏱ 1h 5m"), in minutes. */
    fun statedMinutes(stream: StreamItem): Int? =
        listOfNotNull(stream.description, stream.title, stream.name).firstNotNullOfOrNull { text ->
            LENGTH.find(text.replace("🕒", "⏱"))?.let(::minutesIn)
        }

    fun lengthFits(stream: StreamItem, episodeMinutes: Int?): Boolean = lengthFits(statedMinutes(stream), episodeMinutes)

    private fun lengthFits(stated: Int?, episodeMinutes: Int?): Boolean =
        stated != null && episodeMinutes != null && episodeMinutes > 0 &&
            stated * 100 in episodeMinutes * 75..episodeMinutes * 135

    /** Over twice the episode's length and 20 minutes more: a double episode stays under that. */
    fun isTooLong(minutes: Int?, episodeMinutes: Int?): Boolean =
        minutes != null && episodeMinutes != null && episodeMinutes >= 10 &&
            minutes * 10 > episodeMinutes * 22 && minutes - episodeMinutes >= 20

    /** Under ten minutes and a twentieth of a running time of an hour or more: a fake (3:51 for a two-hour film still in cinemas). */
    fun isFakeLength(durationMs: Long, expectedMinutes: Int?): Boolean =
        expectedMinutes != null && expectedMinutes >= 60 && durationMs in 1 until 10 * 60_000L &&
            durationMs * 20 < expectedMinutes * 60_000L

    /** Something arrived, but nothing that is surely this title: worth waiting for the sources still searching. */
    fun onlyDoubtful(groups: List<AddonStreamGroup>): Boolean {
        val streams = groups.flatMap { it.streams }
        return streams.isNotEmpty() && streams.none { it.titleDoubt == FITS }
    }

    private fun tooBigFor(basics: DebridStreamBasics, episodeMinutes: Int): Boolean {
        val size = basics.size ?: return false
        val mbps = size * 8.0 / (episodeMinutes.coerceAtLeast(1) * 60.0) / 1_000_000.0
        return mbps > when (basics.resolution) {
            DebridStreamResolution.P2160, DebridStreamResolution.P1440 -> 35.0
            DebridStreamResolution.P1080 -> 14.0
            else -> 7.0
        }
    }

    private fun looksLike(mine: DebridStreamBasics, others: List<DebridStreamBasics>): Boolean {
        val size = mine.size ?: return false
        return others.any { o -> o.resolution == mine.resolution && o.size?.let { abs(size - it) <= it / 4 } == true }
    }

    private fun minutesOf(runtime: String?): Int? =
        RUNTIME.find(runtime.orEmpty().dropWhile { !it.isDigit() })?.let(::minutesIn)

    private fun minutesIn(match: MatchResult): Int? =
        ((match.groupValues[1].toIntOrNull() ?: 0) * 60 + (match.groupValues[2].toIntOrNull() ?: 0)).takeIf { it > 0 }

    /** The file's own name when it has a year, else the first line (the release's name): the rest is an add-on's chatter. */
    private fun nameOf(stream: StreamItem): String {
        val file = stream.behaviorHints.filename.orEmpty()
        if (YEAR.containsMatchIn(file)) return file
        return listOfNotNull(stream.title, stream.description).joinToString(" ") { it.lineSequence().first() }
    }

    /** "2023" -> 2023..2023, "(1999-2007)" -> 1999..2007. */
    private fun spans(name: String): List<IntRange> = SPAN.findAll(name).map { m ->
        val from = m.groupValues[1].toInt()
        val to = m.groupValues[2].toIntOrNull()?.takeIf { it >= from } ?: from
        from..to
    }.toList()

    private fun firstYear(text: String?): Int? = YEAR.find(text.orEmpty())?.value?.toInt()

    private val LENGTH = Regex(
        "(?:length|duration|duraci[oó]n|⏱|⌛|⏰)[^0-9\\n]{0,6}(?:([0-9]{1,2})\\s?h[a-z]*[ :]*)?(?:([0-9]{1,3})\\s?m)?",
        RegexOption.IGNORE_CASE,
    )
    private val RUNTIME = Regex("(?:([0-9]{1,2})\\s?h[a-z]*\\s*)?(?:([0-9]{1,3})\\s?m?)?", RegexOption.IGNORE_CASE)

    private val GROUP_IN_FRONT = Regex("^(?:\\s*\\[[^\\]]*\\])+\\s*")
    // group 1: an episode with its season; otherwise an episode alone
    private val EPISODE_MARK = Regex(
        "(?<![^ ])(?:(s[0-9]{1,2}(?: ?e[0-9]{1,4})?|[0-9]{1,2}x[0-9]{1,4}|(?:season|temporada) ?[0-9]{1,2})|" +
            "(?:e|ep|episode|episodio|cap|capitulo) ?[0-9]{1,4}|~ [0-9]{1,4}|0[0-9]{2,3})(?:v[0-9])?(?![^ ])",
    )
    private val NOT_PART_OF_A_NAME = setOf(
        "tv", "anime", "series", "serie", "complete", "uncut", "uncensored", "remastered", "dual", "multi", "audio", "dub",
        "dubbed", "sub", "subbed", "hd", "bd", "dvd", "dvdrip", "bluray", "web", "dl", "webrip", "hdtv", "us", "uk",
    )

    private const val Y = "19[2-9][0-9]|20[0-3][0-9]"
    // not part of a site's or group's name ("descargas2020", "edge2020"), nor of a picture size ("1920 x 1080")
    private const val BEFORE = "(?<![0-9A-Za-z])"
    private const val AFTER = "(?![0-9pP]|\\s?[xX]\\s?[0-9])"
    private val YEAR = Regex("$BEFORE(?:$Y)$AFTER")
    private val SPAN = Regex("$BEFORE($Y)(?:\\s?[-–]\\s?($Y))?$AFTER")
}
