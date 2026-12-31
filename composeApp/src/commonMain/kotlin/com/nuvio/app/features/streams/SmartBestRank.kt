package com.nuvio.app.features.streams

import com.nuvio.app.features.debrid.DebridStreamEncode
import com.nuvio.app.features.debrid.DebridStreamFacts
import com.nuvio.app.features.debrid.DebridStreamLanguage
import com.nuvio.app.features.debrid.DebridStreamMetadata
import com.nuvio.app.features.debrid.DebridStreamPreferences
import com.nuvio.app.features.debrid.DebridStreamQuality
import com.nuvio.app.features.debrid.DebridStreamResolution

/**
 * iGuani "best for this device": the auto-pick the TV app uses (nuvio-arc core/player/SmartBestRank),
 * ported to the phone. It wants the source that starts at once and plays smoothly, not the biggest
 * file, so a 60 GB 4K remux loses to a 6 GB 1080p WEB-DL. Used only by
 * [StreamAutoPlayMode.SMART_BEST]; the list order on screen is untouched.
 *
 * Order, best first:
 *  1. dropped: CAM/TS/TC/SCR/telesync, trailers/samples/extras, another episode's file;
 *     then, before all else, files of another title with the same name last ([SameNameTitles])
 *  2. fits: not a remux and within the size cap (movie 25 GB, episode 4 GB) before remux/over the cap
 *  3. audio: the original language plus an English track, then the original only, then untagged,
 *     then dub-only files in another language
 *  4. non-English originals: says it has English subtitles (or comes with them) before not saying so
 *  5. starts at once (debrid cached, direct link, media server) before unknown, before uncached/P2P
 *  6. 4K/1080p before 720p before lower/unknown
 *  7. movies 4-15 GB / episodes 0.4-2.5 GB (the smooth band) before other sizes
 *  8. resolution (4K before 1080p), then WEB-DL/BluRay encode before WEBRip before others
 *  9. HDR/DV, audio, channels
 * 10. size: largest first inside the cap, smallest first over it; ties keep incoming order
 */
object SmartBestRank {
    private const val GB = 1024L * 1024L * 1024L
    private const val MOVIE_CAP = 25L * GB
    private const val EPISODE_CAP = 4L * GB
    private const val MOVIE_BAND_MIN = 4L * GB
    private const val MOVIE_BAND_MAX = 15L * GB
    private const val EPISODE_BAND_MIN = 400L * 1024L * 1024L
    private const val EPISODE_BAND_MAX = 2560L * 1024L * 1024L

    private val DEFAULT_PREFERENCES = DebridStreamPreferences()

    private val BAD_SOURCE = Regex(
        "(?<![a-z0-9])(cam|camrip|hdcam|hd-cam|ts|hdts|hd-ts|telesync|tc|hdtc|telecine|scr|screener|dvdscr|pdvd|predvd)(?![a-z0-9])",
        RegexOption.IGNORE_CASE,
    )
    private val NOT_THE_TITLE = Regex(
        "(?<![a-z0-9])(trailer|teaser|sample|featurette|extras|behind[ ._-]the[ ._-]scenes|deleted[ ._-]scenes)(?![a-z0-9])",
        RegexOption.IGNORE_CASE,
    )
    // Fakes of films still in cinemas: "Film.2026.1080p.WEB" whose video is really "readme.mkv", a few minutes long.
    private val FAKE_FILE = Regex("(?<![a-z0-9])read[ ._-]?me\\.(mkv|mp4|avi|m4v|ts)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val EPISODE_TAG = Regex("(?<![a-z0-9])s(\\d{1,2})[ ._-]?e(\\d{1,3})(?:[ ._-]?-?e?(\\d{1,3}))?", RegexOption.IGNORE_CASE)
    private val DUBBED = Regex("(?<![a-z0-9])(dubbed|dub)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val UNCACHED = Regex(
        "\\[(rd|ad|pm|tb|dl|ed|oc|pd|pk|tr|eb)\\s*download\\]|uncached|not cached|⏳",
        RegexOption.IGNORE_CASE,
    )
    private val CACHED = Regex(
        "\\[(rd|ad|pm|tb|dl|ed|oc|pd|pk|tr|eb)\\+\\]|⚡|instant|(?<![a-z])cached",
        RegexOption.IGNORE_CASE,
    )
    private val MULTI_AUDIO = Regex("(?<![a-z0-9])(multi|dual[ ._-]?audio|multi[ ._-]?audio)(?![a-z0-9])", RegexOption.IGNORE_CASE)
    private val ENGLISH_SUBS = Regex(
        "(?<![a-z0-9])(esubs?|eng[ ._-]?subs?|english[ ._-]?sub(s|bed|titles?)?|subbed|multi[ ._-]?subs?|msubs?)(?![a-z0-9])|\\bsubs?\\b|" +
            "\\bsubtitles?:[^\\n]*\\benglish\\b", // "Subtitles: English · 10 languages"
        RegexOption.IGNORE_CASE,
    )
    private val BAD_QUALITIES = setOf(
        DebridStreamQuality.CAM, DebridStreamQuality.TS, DebridStreamQuality.TC, DebridStreamQuality.SCR,
    )

    /**
     * What Play was pressed on: the episode (null for a movie) and the title's original language
     * (ISO 639-1, e.g. "en", "ja", "ko"); null = unknown, read as English.
     */
    data class Target(val season: Int?, val episode: Int?, val originalLanguage: String? = null) {
        val isEpisode: Boolean get() = episode != null
    }

    private class Scored(
        val index: Int,
        val stream: StreamItem,
        val facts: DebridStreamFacts,
        val dropReason: String?,
        val languageTier: Int,
        val subsTier: Int,
        val startTier: Int,
        val fitTier: Int,
        val resolutionGroup: Int,
        val bandTier: Int,
        val qualityTier: Int,
        val encodeTier: Int,
    )

    /** Best-first; dropped streams (rule 1) are left out, so an all-CAM list comes back empty (the list opens). */
    fun rank(
        streams: List<StreamItem>,
        target: Target? = null,
        preferences: DebridStreamPreferences? = null,
    ): List<StreamItem> {
        if (streams.isEmpty()) return streams
        val effective = preferences ?: DEFAULT_PREFERENCES
        val scored = streams.mapIndexed { index, stream -> score(index, stream, effective, target) }
        // When most of the list reads as an "extra", the word is in the title itself (Trailer Park Boys).
        val extrasAreTitle = scored.count { it.dropReason == "extra" } * 2 > scored.size
        val kept = scored.filter { it.dropReason == null || (extrasAreTitle && it.dropReason == "extra") }
        return kept.sortedWith(order).map { it.stream }
    }

    private val order: Comparator<Scored> =
        compareBy<Scored> { it.stream.titleDoubt }
            .thenBy { it.fitTier }
            .thenBy { it.languageTier }
            .thenBy { it.subsTier }
            .thenBy { it.startTier }
            .thenBy { it.resolutionGroup }
            .thenBy { it.bandTier }
            .thenBy { it.facts.resolutionRank }
            .thenBy { it.qualityTier }
            .thenBy { it.encodeTier }
            .thenBy { it.facts.visualRank }
            .thenBy { it.facts.audioRank }
            .thenBy { it.facts.channelRank }
            .thenComparator { a, b ->
                val sa = a.facts.size ?: -1L
                val sb = b.facts.size ?: -1L
                // Over the cap the smallest acceptable wins; inside it the larger (better bitrate) does.
                if (a.fitTier == 1 && b.fitTier == 1) sa.compareTo(sb) else sb.compareTo(sa)
            }
            .thenBy { it.index }

    private fun score(index: Int, stream: StreamItem, preferences: DebridStreamPreferences, target: Target?): Scored {
        val facts = DebridStreamMetadata.facts(stream, preferences)
        val text = textOf(stream)
        val episodeTags = EPISODE_TAG.findAll(text).toList()
        val episodeSized = target?.isEpisode == true || (target?.season == null && episodeTags.isNotEmpty())
        val dropReason = when {
            facts.quality in BAD_QUALITIES || BAD_SOURCE.containsMatchIn(text) -> "cam/ts"
            FAKE_FILE.containsMatchIn(text) -> "fake"
            NOT_THE_TITLE.containsMatchIn(text) -> "extra"
            target?.isEpisode == true && episodeTags.isNotEmpty() &&
                episodeTags.none { matchesEpisode(it, target) } -> "other episode"
            else -> null
        }
        val original = target?.originalLanguage?.trim()?.lowercase()?.takeIf { it.length == 2 } ?: "en"
        val languageTier = languageTier(facts.languages, text, original)
        val subsTier = if (
            original == "en" ||
            ENGLISH_SUBS.containsMatchIn(text) ||
            stream.externalSubtitles.any { it.language.startsWith("en", ignoreCase = true) }
        ) 0 else 1
        val size = facts.size
        val cap = if (episodeSized) EPISODE_CAP else MOVIE_CAP
        val isRemux = facts.quality == DebridStreamQuality.BLURAY_REMUX
        val fitTier = if (isRemux || (size != null && size > cap)) 1 else 0
        val resolutionGroup = when (facts.resolution) {
            DebridStreamResolution.P2160, DebridStreamResolution.P1440, DebridStreamResolution.P1080 -> 0
            DebridStreamResolution.P720 -> 1
            else -> 2
        }
        val bandTier = when {
            size == null -> 1
            episodeSized -> if (size in EPISODE_BAND_MIN..EPISODE_BAND_MAX) 0 else 1
            else -> if (size in MOVIE_BAND_MIN..MOVIE_BAND_MAX) 0 else 1
        }
        val qualityTier = when (facts.quality) {
            DebridStreamQuality.WEB_DL, DebridStreamQuality.BLURAY -> 0
            DebridStreamQuality.WEBRIP -> 1
            DebridStreamQuality.UNKNOWN, DebridStreamQuality.HDRIP, DebridStreamQuality.HD_RIP,
            DebridStreamQuality.HDTV -> 2
            DebridStreamQuality.BLURAY_REMUX -> 3
            else -> 4
        }
        val encodeTier = when (facts.encode) {
            // iPhones decode HEVC/AVC in hardware; AV1 only on recent models, so it goes after them.
            DebridStreamEncode.HEVC, DebridStreamEncode.AVC, DebridStreamEncode.UNKNOWN -> 0
            DebridStreamEncode.AV1 -> 1
            else -> 2
        }
        return Scored(
            index = index,
            stream = stream,
            facts = facts,
            dropReason = dropReason,
            languageTier = languageTier,
            subsTier = subsTier,
            startTier = startTier(stream),
            fitTier = fitTier,
            resolutionGroup = resolutionGroup,
            bandTier = bandTier,
            qualityTier = qualityTier,
            encodeTier = encodeTier,
        )
    }

    /**
     * 0 = the original-language audio AND an English track (for an English original: any English
     * file); 1 = original-language audio only; 2 = no language tag / MULTi without naming the
     * original; 3 = only other languages (a dub).
     */
    private fun languageTier(languages: List<DebridStreamLanguage>, text: String, original: String): Int {
        val known = languages.filter { it != DebridStreamLanguage.UNKNOWN && it != DebridStreamLanguage.MULTI }
        val hasOriginal = known.any { it.code == original }
        val hasEnglish = known.any { it == DebridStreamLanguage.EN }
        val multi = DebridStreamLanguage.MULTI in languages || MULTI_AUDIO.containsMatchIn(text)
        val dubbed = DUBBED.containsMatchIn(text)
        return when {
            original == "en" -> when {
                hasEnglish -> 0
                known.isEmpty() -> if (dubbed) 3 else 0
                multi -> 1
                else -> 3
            }
            hasOriginal && (hasEnglish || (multi && known.size > 1)) -> 0
            hasOriginal && !(dubbed && known.size == 1) -> 1
            known.isEmpty() || (multi && !hasEnglish) -> if (dubbed && !multi) 3 else 2
            multi -> 2
            else -> 3
        }
    }

    private fun matchesEpisode(match: MatchResult, target: Target): Boolean {
        val season = match.groupValues[1].toIntOrNull()
        val first = match.groupValues[2].toIntOrNull() ?: return false
        val last = match.groupValues[3].toIntOrNull()?.takeIf { it >= first } ?: first
        val episode = target.episode ?: return true
        if (target.season != null && season != null && season != target.season) return false
        return episode in first..last
    }

    /** 0 = starts at once, 1 = unknown, 2 = has to download first (uncached debrid, P2P torrent). */
    private fun startTier(stream: StreamItem): Int {
        if (stream.serverTarget != null) return 0
        when (stream.debridCacheStatus?.state) {
            StreamDebridCacheState.CACHED -> return 0
            StreamDebridCacheState.NOT_CACHED -> return 2
            else -> Unit
        }
        if (stream.clientResolve?.isCached == true) return 0
        if (stream.clientResolve?.isCached == false) return 2
        val label = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")
        if (UNCACHED.containsMatchIn(label)) return 2
        if (CACHED.containsMatchIn(label)) return 0
        if (stream.isTorrentStream) return 2
        if (stream.playableDirectUrl != null) return 0
        return 1
    }

    private fun textOf(stream: StreamItem): String = listOfNotNull(
        stream.behaviorHints.filename,
        stream.name,
        stream.title,
        stream.description,
    ).joinToString(" ")
}
