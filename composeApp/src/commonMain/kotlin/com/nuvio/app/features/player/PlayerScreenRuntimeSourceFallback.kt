package com.nuvio.app.features.player

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.debrid.DebridSettingsRepository
import com.nuvio.app.features.debrid.DirectDebridPlayableResult
import com.nuvio.app.features.debrid.DirectDebridPlaybackResolver
import com.nuvio.app.features.streams.SameNameTitles
import com.nuvio.app.features.streams.SmartBestRank
import com.nuvio.app.features.streams.StreamAutoPlaySelector
import com.nuvio.app.features.streams.smartBestTarget
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.isIos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SOURCE_FALLBACK_POLL_COUNT = 30
private const val SOURCE_FALLBACK_POLL_INTERVAL_MS = 500L

private val log = Logger.withTag("PlayerSourceFallback")

/**
 * Plays [stream] at [url] in place of the current source. Before playback has started the
 * pending resume position is kept, otherwise playback continues from the current position.
 */
internal fun PlayerScreenRuntime.playReplacementSource(stream: StreamItem, url: String, videoId: String) {
    if (playerSettingsUiState.streamReuseLastLinkEnabled) {
        saveDirectStreamForReuse(stream, url, videoId, activeSeasonNumber, activeEpisodeNumber)
    }
    if (activeSourceUrl == autoSelectedSourceUrl) autoSelectedSourceUrl = url
    if (initialLoadCompleted) {
        activeInitialPositionMs = playbackSnapshot.positionMs.coerceAtLeast(0L)
        activeInitialProgressFraction = null
    }
    flushWatchProgress()
    stopActiveP2pStream()
    // A newer engine session has already replaced it; otherwise the source it played is left.
    UsenetPlayback.release(activeSourceUrl)
    externalSubtitles = stream.externalSubtitles
    activeSourceUrl = url
    activeSourceAudioUrl = null
    activeSourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request)
    activeSourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response)
    activeStreamType = stream.streamType
    activeSourceIdentityKey = stream.playerSourceIdentityKey() ?: activeSourceIdentityKey
    activeSourceFilename = stream.behaviorHints.filename
    activeStreamTitle = stream.streamLabel
    activeStreamSubtitle = stream.streamSubtitle
    activeStreamFilename = streamPlaybackFilename(stream, url)
    activeProviderName = stream.addonName
    activeProviderAddonId = stream.addonId
    activeStream = stream
    currentStreamBingeGroup = stream.behaviorHints.bingeGroup
    activeSubtitleExtras = SubtitleRequestExtras.from(stream.behaviorHints, url)
    currentStreamFilename = stream.behaviorHints.filename
    currentStreamInfoHash = stream.infoHash
    showSourcesPanel = false
    controlsVisible = true
}

/** Shows [message] as the playback error unless the next matching source is tried instead. */
internal fun PlayerScreenRuntime.showErrorUnlessSourceFallback(message: String?) {
    if (tryNextUsenetReleaseAfterError(message)) return
    if (tryFallbackToNextSourceAfterError(message)) return
    errorMessage = message
    controlsVisible = !playerControlsLocked
}

/**
 * When the engine gave up on the Usenet release playing now, plays the next release of its
 * automatic Usenet fallback, from the current position. It applies to releases the user picked
 * too, and only while Automatic Usenet fallback is on.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryNextUsenetReleaseAfterError(message: String?): Boolean {
    if (usenetFallbackJob?.isActive == true) return true
    val failedUrl = activeSourceUrl
    if (!UsenetPlayback.failedForGood(failedUrl)) return false
    val session = usenetFallbackSession?.takeIf { it.ownsPlayback(failedUrl) }
        ?: UsenetPlayback.takeFallback(failedUrl)?.also { usenetFallbackSession = it }
        ?: return false
    if (!session.canFallbackFrom(failedUrl)) return false
    val videoId = activeVideoId ?: return false
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    session.playbackFailed()
    errorMessage = null

    usenetFallbackJob = scope.launch {
        val next = session.resolveNext { candidate, attempt ->
            NuvioToastController.show(UsenetPlayback.nextReleaseMessage(attempt, session.lastFailureReason))
            UsenetPlayback.prepare(candidate, season, episode)
        }
        // The user switched source or left meanwhile; that choice wins.
        if (activeSourceUrl != failedUrl || usenetFallbackSession !== session) return@launch
        val url = next?.playableDirectUrl
        if (next == null || url.isNullOrBlank()) {
            errorMessage = UsenetPlayback.exhaustedMessage(session, otherwise = message)
            controlsVisible = !playerControlsLocked
            return@launch
        }
        log.i { "Usenet release failed, falling back to the next release from ${next.addonName}" }
        playReplacementSource(next, url, videoId)
    }
    return true
}

/**
 * When the auto-selected source fails before playback starts, quietly plays the next source that
 * auto source selection would pick, up to the configured number of further sources. It never
 * applies to a source the user picked, and it excludes the engine switch on error.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerScreenRuntime.tryFallbackToNextSourceAfterError(message: String?): Boolean {
    if (sourceFallbackJob?.isActive == true) return true
    val settings = playerSettingsUiState
    if (!settings.streamAutoPlayFallbackActive) return false
    if (!isIos && settings.autoSwitchPlaybackEngineOnError) return false
    if (initialLoadCompleted) return false
    val failedUrl = activeSourceUrl
    if (failedUrl.isBlank() || failedUrl != autoSelectedSourceUrl) return false
    if (sourceFallbackAttempts >= settings.streamAutoPlayFallbackMaxSources) return false
    val videoId = activeVideoId ?: return false

    activeStream?.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
    val failedInfoHash = activeStream?.p2pInfoHash ?: currentStreamInfoHash
    val failedAddonId = activeProviderAddonId
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    errorMessage = null

    sourceFallbackJob = scope.launch {
        try {
            // Joins the shared source search, so results the stream screen already found are reused.
            PlayerStreamsRepository.loadSources(
                type = contentType ?: parentMetaType,
                parentMetaId = parentMetaId,
                videoId = videoId,
                season = season,
                episode = episode,
            )
            var polls = 0
            while (sourceFallbackAttempts < playerSettingsUiState.streamAutoPlayFallbackMaxSources) {
                val state = PlayerStreamsRepository.sourceState.value
                val next = nextSourceFallbackCandidate(
                    streams = state.groups.flatMap { it.streams },
                    settings = playerSettingsUiState,
                    triedKeys = sourceFallbackTriedKeys,
                    failedAddonId = failedAddonId,
                    failedInfoHash = failedInfoHash,
                    smartTarget = smartBestTarget(contentType ?: parentMetaType, parentMetaId, season, episode),
                )
                if (next == null) {
                    val searchDone = state.emptyStateReason != null || (!state.isAnyLoading && state.groups.isNotEmpty())
                    if (searchDone || polls >= SOURCE_FALLBACK_POLL_COUNT) break
                    delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                    polls++
                    continue
                }
                next.playerSourceIdentityKey()?.let(sourceFallbackTriedKeys::add)
                sourceFallbackAttempts++

                val playable = if (next.needsUsenetPreparation) {
                    try {
                        UsenetPlayback.prepare(next, season, episode)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // The engine remembered a release that cannot play; the next one is tried.
                        null
                    }
                } else {
                    when (val resolved = DirectDebridPlaybackResolver.resolveToPlayableStream(next, season, episode)) {
                        is DirectDebridPlayableResult.Success -> resolved.stream
                        else -> null
                    }
                }
                val url = playable?.playableDirectUrl
                if (playable == null || url.isNullOrBlank() || url == failedUrl) {
                    log.d { "Fallback source from ${next.addonName} has no playable link, trying the next one" }
                    continue
                }
                log.i { "Source failed to start, falling back to ${playable.streamLabel} from ${playable.addonName}" }
                playReplacementSource(playable, url, videoId)
                return@launch
            }
        } finally {
            PlayerStreamsRepository.stopSourcesLoading()
        }
        // The last source that failed may have been saved for reuse.
        removeFailedStreamFromCache()
        errorMessage = message
        controlsVisible = !playerControlsLocked
    }
    return true
}

/**
 * iGuani, as on the TV: a file the app picked that runs over twice the episode's length is another show with the same name
 * (Netflix's hour-long One Piece for the 24-minute anime). It moves to a source that states the right length. Without one
 * it stays: a long special with a wrong running time in its page must still play.
 *
 * A file of a few minutes is a fake, for films too ("Film.2026.1080p.WEB" while it is still in cinemas): any other source
 * is better, and without one it says so.
 */
internal fun PlayerScreenRuntime.leaveOtherTitleByLength(durationMs: Long) {
    val url = activeSourceUrl
    if (durationMs <= 0L || lengthCheckedSourceUrl == url) return
    lengthCheckedSourceUrl = url
    if (url.isBlank() || url != autoSelectedSourceUrl) return // the viewer's own pick
    val season = activeSeasonNumber
    val episode = activeEpisodeNumber
    val videoId = activeVideoId ?: return
    val type = contentType ?: parentMetaType
    val isFilm = type.equals("movie", ignoreCase = true)
    if (!isFilm && (season == null || episode == null)) return
    scope.launch {
        val minutes = if (isFilm) SameNameTitles.filmMinutes(type, parentMetaId, videoId)
        else SameNameTitles.titleFor(type, parentMetaId, videoId, season, episode)?.episodeMinutes
        val fake = SameNameTitles.isFakeLength(durationMs, minutes)
        val otherShow = !isFilm && SameNameTitles.isTooLong((durationMs / 60_000L).toInt(), minutes)
        if (!fake && !otherShow || activeSourceUrl != url) return@launch
        log.w { "Not this title by length: ${durationMs / 1_000L} s for $minutes min" }
        if (fake) removeFailedStreamFromCache()
        try {
            PlayerStreamsRepository.loadSources(
                type = type, parentMetaId = parentMetaId, videoId = videoId, season = season, episode = episode,
            )
            val tried = mutableSetOf<String>()
            activeStream?.playerSourceIdentityKey()?.let(tried::add)
            for (poll in 0 until SOURCE_FALLBACK_POLL_COUNT) {
                if (activeSourceUrl != url) return@launch
                val state = PlayerStreamsRepository.sourceState.value
                val next = nextSourceFallbackCandidate(
                    streams = state.groups.flatMap { it.streams }.filter {
                        it.titleDoubt == SameNameTitles.FITS && (fake || SameNameTitles.lengthFits(it, minutes))
                    },
                    settings = playerSettingsUiState,
                    triedKeys = tried,
                    failedAddonId = null,
                    failedInfoHash = null,
                    smartTarget = smartBestTarget(type, parentMetaId, season, episode),
                )
                if (next == null) {
                    if (!state.isAnyLoading && state.groups.isNotEmpty()) {
                        if (fake) NuvioToastController.show("That link was a fake, and there is no other good one yet.")
                        return@launch
                    }
                    delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                    continue
                }
                next.playerSourceIdentityKey()?.let(tried::add)
                val playable = (DirectDebridPlaybackResolver.resolveToPlayableStream(next, season, episode)
                    as? DirectDebridPlayableResult.Success)?.stream
                val nextUrl = playable?.playableDirectUrl
                if (playable == null || nextUrl.isNullOrBlank() || nextUrl == url) continue
                if (activeSourceUrl != url) return@launch
                NuvioToastController.show(
                    if (fake) "That link was a fake. Switching…" else "That link was another show. Switching…",
                )
                // From where this episode was to start, not from the seconds seen of the other show.
                initialLoadCompleted = false
                playReplacementSource(playable, nextUrl, videoId)
                return@launch
            }
        } finally {
            PlayerStreamsRepository.stopSourcesLoading()
        }
    }
}

/**
 * The best stream auto source selection would pick from [streams], leaving out the sources
 * already tried and other copies of the torrent that failed.
 */
internal fun nextSourceFallbackCandidate(
    streams: List<StreamItem>,
    settings: PlayerSettingsUiState,
    triedKeys: Set<String>,
    failedAddonId: String?,
    failedInfoHash: String?,
    installedAddonNames: Set<String> = AddonRepository.uiState.value.addons.enabledAddons().map { it.displayTitle }.toSet() +
        UsenetPlayback.autoPlayAddonNames(),
    debridEnabled: Boolean = DebridSettingsRepository.snapshot().canResolvePlayableLinks,
    activeResolverProviderId: String? = DebridSettingsRepository.snapshot().activeResolverProviderId,
    smartTarget: SmartBestRank.Target? = null,
): StreamItem? {
    val untried = streams.filterNot { stream ->
        val key = stream.playerSourceIdentityKey()
        (key != null && key in triedKeys) ||
            (failedInfoHash != null && stream.addonId == failedAddonId &&
                stream.p2pInfoHash.equals(failedInfoHash, ignoreCase = true))
    }
    return StreamAutoPlaySelector.evaluateAutoPlayStream(
        streams = untried,
        mode = settings.streamAutoPlayMode,
        regexPattern = settings.streamAutoPlayRegex,
        source = settings.streamAutoPlaySource,
        installedAddonNames = installedAddonNames,
        selectedAddons = settings.streamAutoPlaySelectedAddons,
        selectedPlugins = settings.streamAutoPlaySelectedPlugins,
        debridEnabled = debridEnabled,
        activeResolverProviderId = activeResolverProviderId,
        smartTarget = smartTarget,
    ).readyStreams.firstOrNull()
}
