package com.nuvio.app.features.player

import com.nuvio.app.features.streams.AddonStreamGroup
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamsUiState

/**
 * iGuani: how likely a TV (Chromecast / AirPlay) is to play a stream on its own. Used by "Pick another stream"
 * after a cast failed: TV-friendly streams go first and the ones a TV can't reach at all are greyed out.
 *
 * The TV fetches the link itself, so it can't use request headers, torrents/usenet served by the phone, separate
 * audio files or ClearKey. Beyond that it's a guess from the name: MP4/HLS at 1080p plays nearly everywhere;
 * MKV, HEVC, 4K/HDR/Dolby Vision, DTS/TrueHD/Atmos and AV1 often don't on built-in TV cast players.
 */
internal enum class TvCastFit { Good, Maybe, No }

private val tvRiskTokens = listOf(
    "mkv", "hevc", "x265", "h265", "h.265", "av1", "10bit", "10-bit",
    "2160p", "4k", "uhd", "hdr",
    "dts", "truehd", "atmos", "remux",
)

private fun StreamItem.tvSearchText(): String = listOfNotNull(
    behaviorHints.filename, clientResolve?.filename, name, title, description, url,
).joinToString(" ").lowercase()

/**
 * Dolby Vision without an HDR10 fallback (profile 5, most web/streaming rips) plays on a TV cast player with a
 * purple/green tint on cast players that can't read it, because the TV shows its colour layer raw. Some TVs and
 * Chromecasts do read it, so it isn't greyed out: it just goes to the very bottom of the list.
 */
private val dolbyVisionPattern = Regex("""(?<![a-z0-9])(dv|dovi|dolby[ ._-]?vision)(?![a-z0-9])""")

internal fun StreamItem.isDolbyVision(): Boolean = dolbyVisionPattern.containsMatchIn(tvSearchText())

/** Number of name hints that a TV may not play, used to order the "maybe" streams. */
internal fun StreamItem.tvCastRisk(): Int {
    val text = tvSearchText()
    // AirPlay can't open MKV/WebM at all and Chromecast often can't, so those sort below every other "maybe".
    val wrongContainer = Regex("""\.(mkv|webm|avi)(?![a-z0-9])""").containsMatchIn(text) || "matroska" in text
    return tvRiskTokens.count { it in text } + (if (wrongContainer) 5 else 0) + (if (isDolbyVision()) 10 else 0)
}

internal fun StreamItem.tvCastFit(): TvCastFit {
    val needsHeaders = !headersForTv().isNullOrEmpty()
    val phoneOnly = nzbUrl != null || (url.isNullOrBlank() && externalUrl.isNullOrBlank() && !debridResolved &&
        infoHash != null && clientResolve == null && debridCacheStatus == null)
    // A link-only entry (externalUrl, no video url) is a web page, e.g. an addon's "support us" donation link:
    // nothing a TV can play, and switching to it opens the browser instead of casting.
    val webPageOnly = shouldOpenExternally
    if (needsHeaders || phoneOnly || webPageOnly || behaviorHints.clearKeys != null || ytId != null) return TvCastFit.No
    return if (tvCastRisk() == 0) TvCastFit.Good else TvCastFit.Maybe
}

private fun StreamItem.headersForTv(): Map<String, String>? = behaviorHints.proxyHeaders?.request

/** Same streams, TV-friendly first (stable within each fit), the ones a TV can't reach last. */
internal fun StreamsUiState.sortedForTvCast(): StreamsUiState = copy(
    groups = groups.map { group: AddonStreamGroup ->
        group.copy(
            streams = group.streams.withIndex()
                .sortedWith(
                    compareBy<IndexedValue<StreamItem>>(
                        { it.value.tvCastFit().ordinal },
                        { it.value.tvCastRisk() },
                        { it.index },
                    ),
                )
                .map { it.value },
        )
    }.sortedBy { group -> group.streams.minOfOrNull { it.tvCastFit().ordinal } ?: TvCastFit.No.ordinal },
)
