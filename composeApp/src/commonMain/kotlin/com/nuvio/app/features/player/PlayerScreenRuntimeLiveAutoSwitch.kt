package com.nuvio.app.features.player

import co.touchlab.kermit.Logger
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.iguani.livetv.LiveAutoSwitch
import com.nuvio.app.features.iguani.livetv.LiveLinkSpeed
import com.nuvio.app.features.iguani.livetv.LiveTvSession
import com.nuvio.app.features.iguani.livetv.pickNextLiveLink
import com.nuvio.app.features.plugins.isIguaniLiveId
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/*
 * iGuani Live TV auto-switch in the player (the TV's LiveStallGuard, ui/screens/livetv/LiveTvStall.kt): for live games
 * and channels only, a link that stalls or fails moves on to the next link by itself. Films and episodes never get
 * here ([isLiveAutoSwitchPlayback] is false for them).
 */

private val log = Logger.withTag("IguaniLiveStall")
private val clockOrigin = TimeSource.Monotonic.markNow()
private fun monotonicMs(): Long = clockOrigin.elapsedNow().inWholeMilliseconds

/** A live game / channel ("sports:" id), or the debug-only `livetest:` channel. */
internal fun PlayerScreenRuntime.isLiveAutoSwitchPlayback(): Boolean {
    val id = activeVideoId ?: return false
    if (isIguaniLiveId(id)) return true
    return id == DebugPlaybackSandbox.LiveVideoId && IguaniDebugLaunch.liveLinks != null
}

private fun PlayerScreenRuntime.liveNoun(): String {
    val id = activeVideoId.orEmpty()
    return if (id.startsWith("sports:", true) && !id.startsWith("sports:ch:", true)) "game" else "channel"
}

/** Every snapshot of a live game / channel goes through the stall watchdog. */
internal fun PlayerScreenRuntime.onLiveAutoSwitchSnapshot(snapshot: PlayerPlaybackSnapshot) {
    if (!isLiveAutoSwitchPlayback() || errorMessage != null) return
    val watchdog = liveStallWatchdog
    watchdog.track(activeVideoId, activeSourceUrl)
    val reason = watchdog.onSnapshot(
        isLoading = snapshot.isLoading,
        isPlaying = snapshot.isPlaying,
        wantsPlay = shouldPlay,
        positionMs = snapshot.positionMs,
        nowMs = monotonicMs(),
    ) ?: return
    if (liveSwitchJob?.isActive == true) return
    if (!watchdog.takeStallSwitch()) {
        log.i { "$reason, but the ${LiveAutoSwitch.MAX_STALL_SWITCHES} stall switches of this tune are used" }
        return
    }
    val videoId = activeVideoId
    val slowUrl = activeSourceUrl
    LiveLinkSpeed.markSlow(videoId, slowUrl)
    log.i { "$reason: moving to the next link (#${watchdog.stallSwitches})" }
    liveSwitchJob = scope.launch {
        // quiet while it looks; one notice once it switched
        when (switchToNextLiveLink(slowUrl) { }) {
            true -> NuvioToastController.show("Switched to a smoother link")
            false -> NuvioToastController.show("This link is slow · no other link for this ${liveNoun()} right now")
        }
    }
}

/**
 * A live link that failed outright (dead, 404, blocked…): plays the next link instead of stopping on an error screen,
 * up to 4 times per tune; then, or when no link is left, the error shows with a clear message.
 * Returns true when it handled the error (the caller must not show it).
 */
internal fun PlayerScreenRuntime.tryLiveLinkSwitchAfterError(message: String): Boolean {
    if (!isLiveAutoSwitchPlayback()) return false
    if (liveSwitchJob?.isActive == true) return true
    val videoId = activeVideoId
    val failedUrl = activeSourceUrl
    liveStallWatchdog.track(videoId, failedUrl)
    if (failedUrl.isNotBlank()) liveDeadUrls += failedUrl
    LiveLinkSpeed.markSlow(videoId, failedUrl)
    errorMessage = null
    if (!liveStallWatchdog.takeErrorSwitch()) {
        log.i { "link failed ($message); ${LiveAutoSwitch.MAX_ERROR_SWITCHES} links tried in this tune, stopping" }
        showLiveExhausted(message)
        return true
    }
    log.i { "link failed ($message): trying the next link (#${liveStallWatchdog.errorSwitches})" }
    liveSwitchJob = scope.launch {
        val switched = switchToNextLiveLink(failedUrl) { NuvioToastController.show(it) }
        if (!switched && activeSourceUrl == failedUrl) showLiveExhausted(message)
    }
    return true
}

private fun PlayerScreenRuntime.showLiveExhausted(message: String) {
    val tried = liveDeadUrls.size
    errorMessage = "No link for this ${liveNoun()} is working right now (tried $tried).\n$message"
    controlsVisible = !playerControlsLocked
}

/**
 * Plays the next link of this channel / game (loading the list first if needed), skipping links that already failed.
 * Returns false when there is no other link. [notify] gets the TV's notices.
 */
private suspend fun PlayerScreenRuntime.switchToNextLiveLink(fromUrl: String, notify: (String) -> Unit): Boolean {
    val videoId = activeVideoId ?: return false
    val links = liveLinkList(videoId, fromUrl, notify)
    if (activeSourceUrl != fromUrl) return false // the viewer picked another link meanwhile; that choice wins
    val pick = pickNextLiveLink(videoId, links, fromUrl, liveDeadUrls)
    log.i { "switch: links=${links.size} current=${links.indexOfFirst { it.playableDirectUrl == fromUrl }} pick=$pick" }
    if (pick == null) {
        notify("No other link for this ${liveNoun()} right now")
        return false
    }
    val stream = links[pick]
    val url = stream.playableDirectUrl ?: return false
    val note = LiveLinkSpeed.note(url)
    notify("Switching to link ${pick + 1} of ${links.size}" + (note?.let { " · $it" } ?: ""))
    playReplacementSource(stream, url, videoId)
    // live: start at the live edge, not at the old link's position
    activeInitialPositionMs = 0L
    activeInitialProgressFraction = null
    return true
}

/** The channel's links: the debug route's, the last tune's, else the player's source list (iGuani Live included). */
private suspend fun PlayerScreenRuntime.liveLinkList(videoId: String, currentUrl: String, notify: (String) -> Unit): List<StreamItem> {
    IguaniDebugLaunch.liveLinks?.takeIf { videoId == DebugPlaybackSandbox.LiveVideoId }?.let { urls ->
        return urls.mapIndexed { i, url ->
            StreamItem(name = "Test link ${i + 1}", url = url, addonName = "iGuani debug", addonId = "iguani-debug")
        }
    }
    LiveTvSession.linksFor(videoId).takeIf { list -> list.size > 1 && list.any { it.playableDirectUrl == currentUrl } }
        ?.let { return it }
    PlayerStreamsRepository.loadSources(
        type = contentType ?: parentMetaType,
        videoId = videoId,
        parentMetaId = parentMetaId,
    )
    fun current(): List<StreamItem> = PlayerStreamsRepository.sourceState.value.groups
        .flatMap { it.streams }
        .filter { !it.playableDirectUrl.isNullOrBlank() }
    delay(150)
    var waited = 0L
    while (waited < LiveAutoSwitch.LINK_LIST_WAIT_MS) {
        val state = PlayerStreamsRepository.sourceState.value
        val loading = state.isAnyLoading && state.emptyStateReason == null
        if (!loading || current().size > 1) break
        if (waited == 0L) notify("Finding another link…")
        delay(300)
        waited += 300
    }
    return current()
}
