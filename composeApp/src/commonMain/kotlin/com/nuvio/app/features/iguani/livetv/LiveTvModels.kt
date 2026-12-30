package com.nuvio.app.features.iguani.livetv

import com.nuvio.app.core.format.formatLocalTime
import kotlin.time.Clock

/*
 * iGuani Live TV for the phone / iPad / Mac app: the same guide, channels and rules as the TV app
 * (~/ideas/nuvio-arc, branch iguani-arc, ui/screens/livetv/LiveTvData.kt). Every channel id is a "sports:" id, so
 * the iGuani Live plugin (plugin type "live", see features/plugins/PluginContentIds.kt) finds its links.
 */

/** The guide the TV app reads (the Sports worker): channels with what's on now / next. */
internal const val LIVE_TV_GUIDE_URL = "https://nuvio-sports.nuvio-cw.workers.dev/live/guide.json"

internal data class LiveProgram(
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val sub: String?,
    val desc: String?,
    val img: String?,
    val isNew: Boolean,
    /** False when the guide gave no isNew flag for this airing. */
    val newKnown: Boolean = true,
)

/** A channel with no schedule gets one 12-hour entry with its own name, whose times mean nothing. */
internal fun LiveProgram.hasNoTimes(channel: LiveChannel): Boolean =
    title == channel.name && endMs - startMs >= 11 * 3_600_000L

internal data class LiveChannel(
    val id: String,
    val num: Int,
    val name: String,
    val cat: String,
    val logo: String?,
    val live: Boolean,
    val programs: List<LiveProgram>,
) {
    /** What is on at [now], or the next thing coming up when nothing is on. */
    fun nowProgram(now: Long): LiveProgram? =
        programs.firstOrNull { it.startMs <= now && now < it.endMs } ?: programs.firstOrNull { it.startMs > now }

    fun upNext(now: Long, count: Int = 3): List<LiveProgram> {
        val cur = nowProgram(now)?.takeUnless { it.hasNoTimes(this) } ?: return emptyList()
        return programs.filter { it.startMs >= cur.endMs }.take(count)
    }
}

internal data class LiveGuide(val updatedMs: Long, val categories: List<String>, val channels: List<LiveChannel>)

/**
 * The programme's OWN picture, or null when it has none: the guide sets img to the channel logo when TMDB has no
 * picture, and a logo drawn as show art (crop) comes out stretched. Callers draw the logo centered on a dark panel.
 */
internal fun LiveProgram.ownImage(channel: LiveChannel?): String? {
    val i = img?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val logo = channel?.logo?.trim()?.takeIf { it.isNotEmpty() } ?: return i
    fun norm(u: String) = u.substringAfter("://").trimEnd('/').lowercase()
    return if (norm(i) == norm(logo)) null else i
}

/** The TV app's chips, in its order. */
internal val LIVE_TV_CATEGORIES = listOf(
    "Recent", "★ Favorites", "All", "News", "Sports", "Entertainment", "Reality", "Food", "Kids", "Movies", "Live Games",
)

internal fun liveNowMs(): Long = Clock.System.now().toEpochMilliseconds()

private val AM_PM = Regex("""[\s  ]*([AaPp]\.?\s?[Mm]\.?)\s*$""")

/** "9:00 PM" (the device's own clock style). */
internal fun liveTimeText(ms: Long): String = formatLocalTime(ms)

/** "9:00" (no AM / PM), for the start of a "9:00 – 10:00 PM" range. */
internal fun liveTimeShort(ms: Long): String = formatLocalTime(ms).replace(AM_PM, "").trim()

/** Channels for a chip, "your channels first" (most watched), then by channel number, as on the TV. */
internal fun liveChannelsFor(category: String, all: List<LiveChannel>): List<LiveChannel> {
    val byUse = compareByDescending<LiveChannel> { LiveTvStore.watchCount(it.id) }.thenBy { it.num }
    return when (category) {
        "Recent" -> LiveTvStore.recent().mapNotNull { id -> all.firstOrNull { it.id == id } }
        "★ Favorites" -> all.filter { LiveTvStore.isFavorite(it.id) }.sortedWith(byUse)
        "All" -> all.sortedWith(byUse)
        "Live Games" -> all.filter { !it.id.startsWith("sports:ch:") || it.cat.equals("Live Games", true) }.sortedBy { it.num }
        else -> all.filter { it.cat.equals(category, ignoreCase = true) }.sortedWith(byUse)
    }
}

/**
 * The channel list the viewer is surfing (the current chip) and the channel playing, like the TV's LiveTvSession,
 * so a later player channel-up / channel-down can use it.
 */
internal object LiveTvSession {
    var channels: List<LiveChannel> = emptyList()
        private set
    var currentId: String? = null
        private set
    var lastId: String? = null
        private set

    fun start(list: List<LiveChannel>, channel: LiveChannel) {
        channels = list
        if (currentId != null && currentId != channel.id) lastId = currentId
        currentId = channel.id
    }

    fun channel(id: String?): LiveChannel? = channels.firstOrNull { it.id == id }

    /** The last tune's links per channel (tune order), so the auto-switch needn't search again. */
    private val tunedLinks = HashMap<String, List<com.nuvio.app.features.streams.StreamItem>>()

    fun rememberLinks(channelId: String, links: List<com.nuvio.app.features.streams.StreamItem>) {
        if (links.isNotEmpty()) tunedLinks[channelId] = links
    }

    fun linksFor(channelId: String?): List<com.nuvio.app.features.streams.StreamItem> =
        channelId?.let { tunedLinks[it] }.orEmpty()

    /** The channel [delta] places from [fromId] in the surfing list (wraps around). */
    fun neighbour(fromId: String, delta: Int): LiveChannel? {
        val list = channels
        if (list.isEmpty()) return null
        val i = list.indexOfFirst { it.id == fromId }
        if (i < 0) return list.first()
        return list[((i + delta) % list.size + list.size) % list.size]
    }
}
