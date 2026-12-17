package com.nuvio.app.features.player

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.isSelectableForPlayback
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Click handler for the player's "Play on TV" button, or null when this platform has no cast support.
 * The platform side (iOS: iosApp/iosApp/Cast) checks whether the TV can reach the stream, shows the
 * device picker and the TV remote, and reports back through [PlayerCastCallback].
 */
internal fun PlayerScreenRuntime.castClickHandler(): (() -> Unit)? {
    val handler = PlayerCastRegistry.handler ?: return null
    return {
        val current = activeStream
        if (current != null && current.tvCastRisk() >= TV_SWITCH_RISK && activeVideoId != null) {
            castFriendlierStreamOrCurrent(handler)
        } else {
            handler.castStream(buildCastRequest(), PlayerScreenCastCallback(this))
        }
    }
}

/** Dolby Vision alone scores 10, HEVC/HDR/4K add 1 each; a plain H.264 MKV scores 5 and is cast as is. */
private const val TV_SWITCH_RISK = 6

/**
 * iGuani: the stream playing here is one a TV's own player often gets wrong (Dolby Vision turns purple, HDR changes
 * the brightness, HEVC/4K may not play). Look through this episode's other streams for a plainer one (ideally
 * 1080p H.264), switch to it and cast that; if there is none, cast what is playing.
 */
private fun PlayerScreenRuntime.castFriendlierStreamOrCurrent(handler: PlayerCastHandler) {
    val current = activeStream ?: return
    val vid = activeVideoId ?: return
    scope.launch {
        PlayerStreamsRepository.loadSources(
            type = contentType ?: parentMetaType,
            parentMetaId = parentMetaId,
            videoId = vid,
            season = activeSeasonNumber,
            episode = activeEpisodeNumber,
        )
        val debrid = DebridSettingsRepository.uiState.value.canResolvePlayableLinks
        var best: StreamItem? = null
        // Results arrive addon by addon; stop as soon as a plain one shows up, or after 12 s.
        for (attempt in 0 until 24) {
            delay(500)
            val state = PlayerStreamsRepository.sourceState.value
            best = state.allStreams
                .filter { it.isSelectableForPlayback(debrid) && it.tvCastFit() != TvCastFit.No }
                .minByOrNull { it.tvCastRisk() }
            val b = best
            if (b != null && b.tvCastRisk() < TV_SWITCH_RISK) break
            if (!state.isAnyLoading && attempt > 3) break
        }
        val pick = best
        if (pick == null || pick.tvCastRisk() >= current.tvCastRisk()) {
            handler.castStream(buildCastRequest(), PlayerScreenCastCallback(this@castFriendlierStreamOrCurrent))
            return@launch
        }
        NuvioToastController.show("Sending a TV-friendly version: ${pick.behaviorHints.filename ?: pick.streamLabel}")
        // It opens here (paused) only to get its link and length for the TV; it must not play here.
        castPreparing = true
        shouldPlay = false
        playerController?.pause()
        switchToSource(pick)
        castWhenNewSourceReady()
    }
}

private fun PlayerScreenRuntime.buildCastRequest(): PlayerCastRequest {
    val isEpisode = activeSeasonNumber != null && activeEpisodeNumber != null
    val episodeCode = if (isEpisode) {
        "S${activeSeasonNumber.toString().padStart(2, '0')}E${activeEpisodeNumber.toString().padStart(2, '0')}"
    } else {
        null
    }
    val castSubtitle = listOfNotNull(episodeCode, activeEpisodeTitle?.takeIf { it.isNotBlank() })
        .joinToString(" - ")
        .ifBlank { activeStreamTitle.takeIf { it.isNotBlank() } }
    return PlayerCastRequest(
        // A torrent plays from the local engine URL; the TV can't reach either form.
        sourceUrl = p2pResolvedSourceUrl ?: activeSourceUrl,
        sourceHeaders = activeSourceHeaders,
        title = title.ifBlank { activeStreamTitle },
        subtitle = castSubtitle,
        posterUrl = listOf(poster, background).firstOrNull { !it.isNullOrBlank() }?.trim(),
        resumePositionMs = currentPlaybackPositionMs().coerceAtLeast(0L),
        durationMs = playbackSnapshot.durationMs.coerceAtLeast(0L),
        subtitles = castSubtitlesInOrder().map { sub ->
            PlayerCastSubtitle(
                url = sub.url,
                name = buildString {
                    if (!sub.addonName.isNullOrBlank()) append("[${sub.addonName}] ")
                    append(sub.display)
                },
                language = sub.language,
            )
        },
        servedFromPhone = activeTorrentInfoHash != null || activeSourceUrl.startsWith("torrent:"),
        hasSeparateAudio = !activeSourceAudioUrl.isNullOrBlank(),
        isEncrypted = activeStream?.behaviorHints?.clearKeys != null,
        canPickAnotherStream = activeVideoId != null,
        firstSubtitleActive = selectedCastSubtitle() != null,
    )
}

private fun PlayerScreenRuntime.selectedCastSubtitle(): AddonSubtitle? {
    val key = selectedAddonSubtitleId ?: return null
    return addonSubtitles.firstOrNull { it.id == key || it.url == key }
}

/** The subtitle showing here first, so the TV can switch the same one on. */
private fun PlayerScreenRuntime.castSubtitlesInOrder(): List<AddonSubtitle> {
    val selected = selectedCastSubtitle() ?: return addonSubtitles
    return listOf(selected) + addonSubtitles.filter { it !== selected }
}

private class PlayerScreenCastCallback(
    private val runtime: PlayerScreenRuntime,
) : PlayerCastCallback {
    override fun onCastStarted() {
        runtime.castPreparing = false
        runtime.shouldPlay = false
        runtime.playerController?.pause()
        if (runtime.isCastingToTv) return
        runtime.isCastingToTv = true
        // Hold the player here paused for the whole cast: anything that starts it again is undone at once.
        runtime.scope.launch {
            while (runtime.isCastingToTv) {
                if (runtime.playbackSnapshot.isPlaying) {
                    runtime.shouldPlay = false
                    runtime.playerController?.pause()
                }
                delay(250)
            }
        }
    }

    override fun onCastEnded(positionMs: Long) {
        runtime.isCastingToTv = false
        runtime.castPreparing = false
        // Pick up here where the TV stopped, paused, so nothing blares from the speakers; play resumes it.
        runtime.shouldPlay = false
        runtime.playerController?.pause()
        if (positionMs > 0L) runtime.playerController?.seekTo(positionMs)
        runtime.controlsVisible = true
    }

    override fun onPickAnotherStream() {
        runtime.castPickMode = true
        runtime.openSourcesPanel()
    }
}

/**
 * iGuani: after "Pick another stream" from a failed cast, send the new pick to the TV by itself once it has
 * opened here (its link resolved and its length known), so the user doesn't have to tap "Play on TV" again.
 * Gives up after a minute (e.g. the pick failed to play here too).
 */
internal fun PlayerScreenRuntime.castWhenNewSourceReady() {
    val previousUrl = activeSourceUrl
    scope.launch {
        repeat(120) {
            delay(500)
            val switched = activeSourceUrl != previousUrl
            if (switched && !playbackSnapshot.isLoading && playbackSnapshot.durationMs > 0L) {
                // A new source starts out wanting to play; keep it paused here until the TV has it.
                shouldPlay = false
                castClickHandler()?.invoke()
                castPreparing = false
                return@launch
            }
        }
        // Gave up: let the player here work normally again (still paused; play starts it).
        shouldPlay = false
        castPreparing = false
    }
}

/**
 * iGuani: while the TV plays (or a stream is being readied for it), play here is refused, so the Mac/phone and
 * the TV never play at the same time. Returns true when it refused.
 */
internal fun PlayerScreenRuntime.blockLocalPlayWhileCasting(): Boolean {
    if (!isCastingToTv && !castPreparing) return false
    shouldPlay = false
    playerController?.pause()
    NuvioToastController.show(
        if (isCastingToTv) "Playing on your TV. Use the TV controls, or stop casting to watch here."
        else "Getting it ready for your TV…",
    )
    return true
}
