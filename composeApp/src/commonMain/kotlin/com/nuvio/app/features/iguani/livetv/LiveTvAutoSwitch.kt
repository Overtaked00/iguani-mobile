package com.nuvio.app.features.iguani.livetv

import com.nuvio.app.features.streams.StreamItem

/**
 * Live TV auto-switch, ported from the TV app's LiveStallGuard / switchToNextLiveLink (ui/screens/livetv/LiveTvStall.kt).
 *
 * Live games and channels only ("sports:" ids). After the stream first plays, a link that can't keep up — three
 * rebuffers within 90 s, or one stall over 8 s — is remembered as slow on this channel for 30 min and playback moves to
 * the next link ("Switched to a smoother link"), at most 4 times per tune. A link that fails outright moves on too (up
 * to 4 times per tune), with "Switching to link X of N"; when no link is left the player says so.
 *
 * This file holds the pure parts (the watchdog and the link pick) so they can be tested; the player glue is in
 * features/player/PlayerScreenRuntimeLiveAutoSwitch.kt.
 */
internal object LiveAutoSwitch {
    /** Rebuffer watchdog limits, the TV's (measured on a Fire TV: a link loading 3-s segments in 1.2-1.5x real time). */
    const val STALL_WINDOW_MS = 90_000L
    const val STALLS_TO_SWITCH = 3
    const val LONG_STALL_MS = 8_000L
    const val MAX_STALL_SWITCHES = 4
    const val MAX_ERROR_SWITCHES = 4
    /** How long a switch waits for the link list to load (the TV's 25 s). */
    const val LINK_LIST_WAIT_MS = 25_000L
}

/**
 * Watches one player's snapshots for stalls. Feed it every snapshot with [onSnapshot]; it returns the reason to move
 * to the next link, or null. Budgets are per tune (per channel / game id), the stall history per link.
 */
internal class LiveStallWatchdog {
    private var tuneId: String? = null
    private var sourceUrl: String? = null
    private val stalls = ArrayDeque<Long>()
    private var played = false
    private var stallStartMs: Long? = null
    private var longStallFired = false
    private var lastPositionMs = -1L
    private var positionSinceMs = 0L
    var stallSwitches = 0
        private set
    var errorSwitches = 0
        private set

    /** A new channel / game is a new tune with its own switch budget; a new link starts a fresh stall history. */
    fun track(videoId: String?, url: String?) {
        if (videoId != tuneId) {
            tuneId = videoId
            stallSwitches = 0
            errorSwitches = 0
        }
        if (url != sourceUrl) {
            sourceUrl = url
            stalls.clear()
            played = false
            stallStartMs = null
            longStallFired = false
            lastPositionMs = -1L
        }
    }

    /**
     * [isLoading] = the engine is buffering (MPV paused-for-cache / idle while not paused), [wantsPlay] = not paused
     * by the viewer. Returns why the link should be left, or null.
     */
    fun onSnapshot(isLoading: Boolean, isPlaying: Boolean, wantsPlay: Boolean, positionMs: Long, nowMs: Long): String? {
        if (!isLoading) {
            stallStartMs = null
            longStallFired = false
        }
        if (isPlaying && !isLoading) {
            if (!played) {
                played = true
                lastPositionMs = positionMs
                positionSinceMs = nowMs
            }
            // A picture frozen while the engine says it plays: the clock has not moved for 8 s (same limit as a stall).
            if (positionMs != lastPositionMs) {
                lastPositionMs = positionMs
                positionSinceMs = nowMs
            } else if (wantsPlay && nowMs - positionSinceMs >= LiveAutoSwitch.LONG_STALL_MS) {
                positionSinceMs = nowMs
                return "frozen over 8 s"
            }
            return null
        }
        if (!isLoading || !played || !wantsPlay) return null
        val start = stallStartMs
        if (start == null) {
            // a new rebuffer
            stallStartMs = nowMs
            stalls.addLast(nowMs)
            while (stalls.isNotEmpty() && nowMs - stalls.first() > LiveAutoSwitch.STALL_WINDOW_MS) stalls.removeFirst()
            if (stalls.size >= LiveAutoSwitch.STALLS_TO_SWITCH) return "${stalls.size} rebuffers in 90 s"
            return null
        }
        if (!longStallFired && nowMs - start >= LiveAutoSwitch.LONG_STALL_MS) {
            longStallFired = true
            return "stalled over 8 s"
        }
        return null
    }

    /** Takes one stall switch from this tune's budget; false when it is used up. */
    fun takeStallSwitch(): Boolean {
        if (stallSwitches >= LiveAutoSwitch.MAX_STALL_SWITCHES) return false
        stallSwitches++
        stalls.clear()
        return true
    }

    /** Takes one error switch from this tune's budget; false when it is used up. */
    fun takeErrorSwitch(): Boolean {
        if (errorSwitches >= LiveAutoSwitch.MAX_ERROR_SWITCHES) return false
        errorSwitches++
        return true
    }
}

/**
 * The link to switch to from [currentUrl], as the TV picks it: never a manual-only channel feed, never one that failed
 * in this tune ([dead]); the plugin's ✅ RECOMMENDED first unless measured slow or stalled here, then ✅ before unmarked
 * before 🟡/⏳/❔; inside a tier the best language group, links measured smooth here first, the highest quality, then the
 * faster. Links that stalled here in the last 30 min only when nothing else is left. Ties keep the list order from the
 * link after the current one. Returns the index in [links], or null when there is no other link.
 */
internal fun pickNextLiveLink(
    channelId: String?,
    links: List<StreamItem>,
    currentUrl: String?,
    dead: Set<String>,
): Int? {
    val n = links.size
    val start = links.indexOfFirst { LiveLinkSpeed.urlOf(it) == currentUrl }
    if (n == 0 || (n == 1 && start == 0)) return null
    val order = (1..n).map { (start + it).mod(n) }.filter { it != start }
    fun url(i: Int) = LiveLinkSpeed.urlOf(links[i])
    fun alive(i: Int) = url(i)?.let { it !in dead && it != currentUrl } ?: false
    fun lang(i: Int) = LiveLinkSpeed.languageRank(links[i])
    fun ratio(i: Int) = LiveLinkSpeed.ratioOf(url(i))
    fun smooth(i: Int) = ratio(i)?.let { it < LiveLinkSpeed.KEEPS_UP } == true
    fun manual(i: Int) = LiveLinkSpeed.isManualOnly(links[i])
    fun tier(i: Int): Int {
        val t = LiveLinkSpeed.tier(links[i])
        return if (t == LiveLinkSpeed.TIER_RECOMMENDED && LiveLinkSpeed.isKnownBad(channelId, links[i])) LiveLinkSpeed.TIER_CHECKED else t
    }
    fun ok(i: Int) = !manual(i) && alive(i) && !LiveLinkSpeed.isSlow(channelId, url(i))
    val rank = compareBy<Int>(
        { tier(it) },
        { lang(it) },
        { if (smooth(it)) 0 else 1 },
        { -LiveLinkSpeed.quality(links[it]) },
        { if (smooth(it)) ratio(it) ?: 0.0 else 0.0 },
    )
    return order.filter { ok(it) }.sortedWith(rank).firstOrNull()
        ?: order.filter { !manual(it) && alive(it) }.sortedWith(compareBy<Int>({ tier(it) }, { lang(it) })).firstOrNull()
}
