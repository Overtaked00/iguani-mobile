package com.nuvio.app

import kotlinx.coroutines.launch

import com.nuvio.app.core.auth.AuthStorage
import com.nuvio.app.features.collection.CollectionRepository
import com.nuvio.app.navigation.AppRoute
import com.nuvio.app.navigation.DetailRoute
import com.nuvio.app.navigation.DownloadsRoute
import com.nuvio.app.navigation.FolderDetailRoute
import com.nuvio.app.navigation.PlayerRoute
import com.nuvio.app.features.player.DebugPlaybackSandbox
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.player.PlayerLaunchStore
import com.nuvio.app.navigation.SettingsPageRoute
import kotlin.experimental.ExperimentalNativeApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUserDefaults

/*
 * iGuani local screenshot loop (scripts/sim-shot.sh): open a screen on launch without taps.
 *
 *   IGUANI_DEBUG_ROUTE=<spec>   (environment, e.g. SIMCTL_CHILD_IGUANI_DEBUG_ROUTE) or
 *   -IGUANI_DEBUG_ROUTE <spec>  (launch argument)
 *
 * Specs: home | search | library | settings | downloads
 *        settings:<pageName>
 *        details:<movie|series>:<tmdbId | tt-imdb id | full id>
 *        folder:<folder title or id, e.g. netflix>  |  folder:<collectionId>:<folderId>
 *        player[:<http(s) url>]   plays a public test video (default Apple BipBop HLS) in the real
 *                                  player under DebugPlaybackSandbox: no watch progress, add-on events
 *                                  or scrobbles reach the signed-in account.
 *
 * Only Debug binaries read it (Platform.isDebugBinary here, #if DEBUG on the Swift side). With a spec set
 * and no account on the device, it does what "Continue Without Account" does (a local anonymous id).
 */

private const val DEBUG_ROUTE_KEY = "IGUANI_DEBUG_ROUTE"

@OptIn(ExperimentalNativeApi::class)
fun debugRouteSpec(): String? {
    if (!kotlin.native.Platform.isDebugBinary) return null
    val fromEnvironment = NSProcessInfo.processInfo.environment[DEBUG_ROUTE_KEY] as? String
    val fromArguments = NSUserDefaults.standardUserDefaults.stringForKey(DEBUG_ROUTE_KEY)
    val raw = (fromEnvironment ?: fromArguments)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    // "<spec>@<px>": scroll the details page down by px once it has loaded.
    DebugIguaniPage.detailsScrollPx = raw.substringAfterLast('@', "").toIntOrNull() ?: 0
    if (raw.startsWith("player", ignoreCase = true)) {
        com.nuvio.app.features.player.IguaniDebugLaunch.scrubPreviewMs =
            raw.substringAfterLast('@', "").toLongOrNull()
    }
    return raw.substringBeforeLast('@')
}

/** Call before the app gate starts: skips the sign-in screen the way "Continue Without Account" does. */
@OptIn(ExperimentalUuidApi::class)
fun debugRoutePrepare() {
    val spec = debugRouteSpec() ?: return
    com.nuvio.app.features.player.IguaniDebugLaunch.routeActive = true
    DebugIguaniPage.initial = when (spec.lowercase()) {
        "livetv" -> "LiveTv"
        "sports" -> "Sports"
        "calendar" -> "Calendar"
        else -> null
    }
    DebugIguaniPage.sidebarExpanded = spec.lowercase() == "sidebar"
    if (AuthStorage.loadAnonymousUserId() != null) return
    if (AuthStorage.loadFlag("had_account_session")) return
    AuthStorage.saveAnonymousUserId(Uuid.random().toString())
}

/**
 * Debug-only: a fresh guest has no add-ons, so Home would be empty. Install the same public catalog
 * add-ons a new TV guest sees (Cinemeta + iGuani Sports Live) a few seconds after launch.
 */
@OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
fun debugRouteSeedAddons() {
    debugRouteSpec() ?: return
    // Never touch a real account's add-ons: only seed the local guest.
    if (AuthStorage.loadAnonymousUserId() == null || AuthStorage.loadFlag("had_account_session")) return
    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
        kotlinx.coroutines.delay(2500)
        listOf(
            "https://v3-cinemeta.strem.io/manifest.json",
            "https://nuvio-sports.nuvio-cw.workers.dev/manifest.json",
        ).forEach { url ->
            runCatching { com.nuvio.app.features.addons.AddonRepository.addAddon(url) }
        }
    }
}

/** Kotlin tab name (Home/Search/Library/Settings) the spec lives in, or null when no spec is set. */
fun debugRouteTabName(): String? {
    val spec = debugRouteSpec() ?: return null
    return when (spec.substringBefore(':').lowercase()) {
        "search" -> "Search"
        "library", "downloads" -> "Library"
        "settings", "profile" -> "Settings"
        else -> "Home"
    }
}

/** Route to push on top of the tab, or null for a plain tab. */
fun debugRouteTarget(): AppRoute? {
    val spec = debugRouteSpec() ?: return null
    val parts = spec.split(':').map(String::trim)
    return when (parts.first().lowercase()) {
        "downloads" -> DownloadsRoute()
        "settings", "profile" -> parts.getOrNull(1)?.takeIf(String::isNotBlank)?.let { page ->
            SettingsPageRoute(pageName = page, title = page)
        }
        "details", "detail", "meta" -> {
            val type = parts.getOrNull(1)?.lowercase()?.let { if (it == "tv" || it == "show") "series" else it }
                ?: return null
            val rawId = parts.drop(2).joinToString(":").takeIf(String::isNotBlank) ?: return null
            val id = if (rawId.all(Char::isDigit)) "tmdb:$rawId" else rawId
            DetailRoute(type = type, id = id)
        }
        "folder", "service", "collection" -> debugFolderRoute(parts.drop(1))
        "player" -> debugPlayerRoute(spec.substringAfter(':', "").trim())
        else -> null
    }
}

private fun debugFolderRoute(args: List<String>): AppRoute? {
    val collections = CollectionRepository.collections.value
    if (args.size >= 2) {
        val collection = collections.firstOrNull { it.id == args[0] }
        val folder = collection?.folders?.firstOrNull { it.id == args[1] }
        return FolderDetailRoute(args[0], args[1], folder?.title.orEmpty())
    }
    val query = args.firstOrNull()?.lowercase() ?: return null
    for (collection in collections) {
        val folder = collection.folders.firstOrNull { it.id.lowercase() == query }
            ?: collection.folders.firstOrNull { it.title.lowercase() == query }
            ?: collection.folders.firstOrNull { query in it.title.lowercase() }
            ?: continue
        return FolderDetailRoute(collection.id, folder.id, folder.title)
    }
    println("IGUANI_DEBUG_ROUTE: no collection folder matches '$query' (${collections.size} collections)")
    return null
}

private const val DEBUG_PLAYER_DEFAULT_URL =
    "https://devstreaming-cdn.apple.com/videos/streaming/examples/img_bipbop_adv_example_fmp4/master.m3u8"

private fun debugPlayerRoute(url: String): AppRoute {
    val source = url.takeIf { it.startsWith("http") } ?: DEBUG_PLAYER_DEFAULT_URL
    val launchId = PlayerLaunchStore.put(
        PlayerLaunch(
            profileId = DebugPlaybackSandbox.ProfileId,
            title = "Apple BipBop",
            sourceUrl = source,
            streamTitle = "Debug test stream",
            providerName = "iGuani debug",
            contentType = "movie",
            videoId = null,
            parentMetaId = DebugPlaybackSandbox.ParentMetaId,
            parentMetaType = "movie",
        )
    )
    return PlayerRoute(launchId = launchId, title = "Apple BipBop")
}
