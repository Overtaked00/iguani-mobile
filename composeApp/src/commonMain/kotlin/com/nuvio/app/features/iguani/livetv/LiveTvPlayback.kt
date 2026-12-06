package com.nuvio.app.features.iguani.livetv

import co.touchlab.kermit.Logger
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerStreamsRepository
import com.nuvio.app.features.player.sanitizePlaybackHeaders
import com.nuvio.app.features.player.sanitizePlaybackResponseHeaders
import com.nuvio.app.features.plugins.IGUANI_LIVE_PLUGIN_TYPE
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.plugins.pluginContentId
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.toStreamItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The hook between the Live TV page and the app's player.
 *
 * The page has no navigator of its own, so a tuned channel is published on [requests] as a ready [PlayerLaunch];
 * the app shell collects it and opens the player exactly like a picked stream:
 *
 * ```
 * // MainAppContent.kt, next to the deep-link LaunchedEffect
 * LaunchedEffect(navController) {
 *     if (!ownsAppRuntime) return@LaunchedEffect
 *     LiveTvPlayback.requests.collect { launch ->
 *         val launchId = PlayerLaunchStore.put(launch)
 *         navController.navigate(PlayerRoute(launchId = launchId, title = launch.title))
 *     }
 * }
 * ```
 */
object LiveTvPlayback {
    private val _requests = MutableSharedFlow<PlayerLaunch>(extraBufferCapacity = 1)
    val requests: SharedFlow<PlayerLaunch> = _requests.asSharedFlow()

    /** False when nothing collects [requests] (the shell hook is missing): the caller says so. */
    internal fun open(launch: PlayerLaunch): Boolean {
        if (_requests.subscriptionCount.value == 0) return false
        return _requests.tryEmit(launch)
    }
}

/**
 * Finds and picks a channel's link like the TV's tune: the iGuani Live plugin (type "live") runs for the channel's
 * "sports:" id and its list is ordered by [LiveLinkSpeed.order] (its ✅ RECOMMENDED first), the top three are checked
 * on this device, and the best one starts. The user never picks a link unless they open "Choose a link".
 * Builds without plugins (iOS App Store) use the add-ons' links for the id (the Sports add-on) instead.
 */
internal object LiveTvTuner {
    private val log = Logger.withTag("IguaniLiveTune")
    private const val PLUGIN_TIMEOUT_MS = 40_000L
    private const val ADDON_TIMEOUT_MS = 25_000L

    /** Every link for [channel], in tune order. [onStep] gets the tuning-screen line to show. */
    suspend fun findLinks(channel: LiveChannel, onStep: (String) -> Unit = {}): List<StreamItem> {
        onStep("Tuning in…")
        val fromPlugins = pluginLinks(channel.id)
        val pluginOrder = fromPlugins.isNotEmpty()
        val links = fromPlugins.ifEmpty {
            onStep("Looking for another source…")
            addonLinks(channel.id)
        }
        if (links.isEmpty()) return emptyList()
        onStep("Checking the best link…")
        var ordered = LiveLinkSpeed.order(channel.id, links, pluginOrder)
        LiveLinkSpeed.measure(channel.id, ordered, count = 3, budgetMs = 2_500L)
        ordered = LiveLinkSpeed.order(channel.id, ordered, pluginOrder = pluginOrder && ordered.firstOrNull() === links.firstOrNull())
        log.i { "${channel.name}: ${ordered.size} links, first=${ordered.firstOrNull()?.let(::liveLinkName)}" }
        LiveTvSession.rememberLinks(channel.id, ordered)
        return ordered
    }

    /** The link that starts by itself: never a manual-only channel feed, never one that failed here. */
    fun autoPick(channelId: String, ordered: List<StreamItem>): StreamItem? =
        ordered.firstOrNull { LiveLinkSpeed.tier(it) != LiveLinkSpeed.TIER_MANUAL && !LiveLinkSpeed.isSlow(channelId, LiveLinkSpeed.urlOf(it)) }
            ?: ordered.firstOrNull { LiveLinkSpeed.tier(it) != LiveLinkSpeed.TIER_MANUAL }

    private suspend fun pluginLinks(channelId: String): List<StreamItem> {
        if (!AppFeaturePolicy.pluginsEnabled) return emptyList()
        val scrapers = runCatching { PluginRepository.getEnabledScrapersForType(IGUANI_LIVE_PLUGIN_TYPE) }.getOrDefault(emptyList())
        if (scrapers.isEmpty()) return emptyList()
        PluginRepository.setLocalPluginSearchPaused(false)
        val id = pluginContentId(videoId = channelId, season = null, episode = null)
        return coroutineScope {
            scrapers.map { scraper ->
                async {
                    val results = withTimeoutOrNull(PLUGIN_TIMEOUT_MS) {
                        PluginRepository.executeScraper(scraper, id, IGUANI_LIVE_PLUGIN_TYPE, null, null).getOrNull()
                    }.orEmpty()
                    results.mapNotNull { r ->
                        // The plugin's title carries the link's specs ("1080p · English · checked 9:41 PM",
                        // "Channel feed · may show another event"); toStreamItem keeps only the name, so add it back.
                        r.toStreamItem(scraper = scraper, addonName = scraper.name, addonId = "plugin:${scraper.id}")
                            .copy(title = r.title.takeIf { it.isNotBlank() && it != r.name })
                            .takeIf { !it.playableDirectUrl.isNullOrBlank() }
                    }
                }
            }.awaitAll().flatten()
        }
    }

    /** The add-ons' links for the id, through the player's own source search (so its Sources panel shares them). */
    private suspend fun addonLinks(channelId: String): List<StreamItem> {
        PlayerStreamsRepository.loadSources(type = "tv", videoId = channelId, parentMetaId = channelId)
        var waited = 0L
        while (waited < ADDON_TIMEOUT_MS) {
            val state = PlayerStreamsRepository.sourceState.value
            val done = state.emptyStateReason != null || (!state.isAnyLoading && state.groups.isNotEmpty())
            if (done) break
            delay(300)
            waited += 300
        }
        return PlayerStreamsRepository.sourceState.value.groups
            .filterNot { it.addonId.startsWith("plugin") }
            .flatMap { it.streams }
            .filter { !it.playableDirectUrl.isNullOrBlank() }
    }

    /** Opens the player on [stream] for [channel]; false (after a message) when the player could not be opened. */
    fun play(channel: LiveChannel, surfList: List<LiveChannel>, stream: StreamItem, autoSelected: Boolean): Boolean {
        val url = stream.playableDirectUrl ?: return false
        val now = liveNowMs()
        val program = channel.nowProgram(now)
        val launch = PlayerLaunch(
            profileId = ProfileRepository.activeProfileId,
            title = channel.name,
            sourceUrl = url,
            sourceHeaders = sanitizePlaybackHeaders(stream.behaviorHints.proxyHeaders?.request),
            sourceResponseHeaders = sanitizePlaybackResponseHeaders(stream.behaviorHints.proxyHeaders?.response),
            externalSubtitles = stream.externalSubtitles,
            streamType = stream.streamType,
            logo = channel.logo,
            poster = program?.ownImage(channel) ?: channel.logo,
            background = program?.ownImage(channel),
            episodeTitle = program?.title,
            streamTitle = liveLinkName(stream),
            streamSubtitle = liveLinkDetail(stream).ifBlank { null },
            pauseDescription = program?.let { p -> listOfNotNull(p.title, p.sub ?: p.desc).joinToString(" · ") },
            providerName = stream.addonName,
            providerAddonId = stream.addonId,
            contentType = "tv",
            videoId = channel.id,
            parentMetaId = channel.id,
            parentMetaType = "tv",
            stream = stream,
            sourceAutoSelected = autoSelected,
        )
        if (!LiveTvPlayback.open(launch)) {
            NuvioToastController.show("Live TV can't open the player yet (the app shell hook is missing)")
            return false
        }
        LiveTvSession.start(surfList, channel)
        LiveTvStore.recordWatch(channel.id)
        return true
    }
}
