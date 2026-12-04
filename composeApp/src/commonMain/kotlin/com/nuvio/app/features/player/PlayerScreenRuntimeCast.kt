package com.nuvio.app.features.player

/**
 * Click handler for the player's "Play on TV" button, or null when this platform has no cast support.
 * The platform side (iOS: iosApp/iosApp/Cast) checks whether the TV can reach the stream, shows the
 * device picker and the TV remote, and reports back through [PlayerCastCallback].
 */
internal fun PlayerScreenRuntime.castClickHandler(): (() -> Unit)? {
    val handler = PlayerCastRegistry.handler ?: return null
    return {
        handler.castStream(buildCastRequest(), PlayerScreenCastCallback(this))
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
        subtitles = addonSubtitles.map { sub ->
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
    )
}

private class PlayerScreenCastCallback(
    private val runtime: PlayerScreenRuntime,
) : PlayerCastCallback {
    override fun onCastStarted() {
        runtime.shouldPlay = false
        runtime.playerController?.pause()
    }

    override fun onCastEnded(positionMs: Long) {
        // Pick up on the phone where the TV stopped, paused, so nothing blares from the phone speaker.
        if (positionMs > 0L) runtime.playerController?.seekTo(positionMs)
        runtime.controlsVisible = true
    }

    override fun onPickAnotherStream() {
        runtime.openSourcesPanel()
    }
}
