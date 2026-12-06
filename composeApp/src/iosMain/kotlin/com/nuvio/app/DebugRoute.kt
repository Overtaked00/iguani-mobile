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
 *        livetest:<url>|<url>…   a fake live channel whose links are these URLs, starting on the first: shows the
 *                                  Live TV auto-switch on a dead or stalling test link. Same sandbox as player:.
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
    if (raw.startsWith("search:", ignoreCase = true)) {
        com.nuvio.app.features.player.IguaniDebugLaunch.searchQuery = raw.substringAfter(':').trim().takeIf { it.isNotEmpty() }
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
    if (AuthStorage.loadAnonymousUserId() == null && !AuthStorage.loadFlag("had_account_session")) {
        AuthStorage.saveAnonymousUserId(Uuid.random().toString())
    }
    debugGuestSeed()
}

private const val DEBUG_GUEST_SEED_KEY = "IGUANI_DEBUG_GUEST_SEED"

/**
 * Debug screenshot loop only: give a guest (no account) simulator something to show. Installs the public
 * Cinemeta add-on and a local "Streaming Services" collection (TMDB network sources) into THIS device's
 * local storage, and only when every guard holds:
 *   - a Debug binary,
 *   - IGUANI_DEBUG_GUEST_SEED=1 in the launch environment (scripts/sim-shot.sh passes it for iPhone sims only),
 *   - the device is in guest mode (a local anonymous id) and has never had an account session,
 *   - the local lists are still empty (it never replaces anything).
 * Guest state never syncs (AddonRepository / CollectionSyncService push only for signed-in, non-anonymous users).
 */
@OptIn(ExperimentalNativeApi::class)
private fun debugGuestSeed() {
    if (!kotlin.native.Platform.isDebugBinary) return
    if ((NSProcessInfo.processInfo.environment[DEBUG_GUEST_SEED_KEY] as? String)?.trim() != "1") return
    if (AuthStorage.loadAnonymousUserId() == null) return
    if (AuthStorage.loadFlag("had_account_session")) return
    val profileId = 1
    if (com.nuvio.app.features.addons.AddonStorage.loadInstalledAddonUrls(profileId).isEmpty()) {
        com.nuvio.app.features.addons.AddonStorage.saveInstalledAddonUrls(
            profileId,
            listOf("https://v3-cinemeta.strem.io/manifest.json"),
        )
        println("IGUANI_DEBUG_GUEST_SEED: installed Cinemeta locally (guest)")
    }
    // Writes only into an empty list, or over an older copy of this same seed (every stored collection id
    // starts with DEBUG_SEED_COLLECTION_PREFIX); anything else stored on the device is left alone.
    val stored = com.nuvio.app.features.collection.CollectionStorage.loadPayload()
    val json = kotlinx.serialization.json.Json { encodeDefaults = true; ignoreUnknownKeys = true }
    val storedIds = stored?.takeIf { it.isNotBlank() }?.let { payload ->
        runCatching {
            json.decodeFromString<List<com.nuvio.app.features.collection.Collection>>(payload).map { it.id }
        }.getOrNull() ?: return
    }
    val replaceable = storedIds == null || storedIds.isEmpty() ||
        storedIds.all { it.startsWith(DEBUG_SEED_COLLECTION_PREFIX) && it != DEBUG_SEED_COLLECTION_ID }
    if (replaceable) {
        fun tmdb(title: String, type: String, media: String, filters: com.nuvio.app.features.collection.TmdbCollectionFilters? = null, id: Int? = null) =
            com.nuvio.app.features.collection.CollectionSource(
                provider = "tmdb",
                tmdbSourceType = type,
                title = title,
                tmdbId = id,
                mediaType = media,
                sortBy = "popularity.desc",
                filters = filters,
            )
        fun service(id: String, title: String, network: Int, provider: Int, logo: String): com.nuvio.app.features.collection.CollectionFolder {
            val net = network.toString()
            fun genre(name: String, genreId: String) = tmdb(
                "$title · $name", "DISCOVER", "tv",
                com.nuvio.app.features.collection.TmdbCollectionFilters(withNetworks = net, withGenres = genreId),
            )
            return com.nuvio.app.features.collection.CollectionFolder(
                id = "svc-$id",
                title = title,
                coverImageUrl = "https://image.tmdb.org/t/p/w500$logo",
                titleLogoUrl = "https://image.tmdb.org/t/p/w500$logo",
                tileShape = "landscape",
                // Like the user's real service folders: a Top 10, Originals, genre rows and movies, so the
                // service page shows its pills, big-number Top 10 rows and poster rows.
                sources = listOf(
                    tmdb(
                        "Top 10 Shows on $title Today", "DISCOVER", "tv",
                        com.nuvio.app.features.collection.TmdbCollectionFilters(withNetworks = net),
                    ),
                    tmdb("Originals", "NETWORK", "tv", id = network),
                    tmdb(
                        "Top 10 Movies on $title Today", "DISCOVER", "movie",
                        com.nuvio.app.features.collection.TmdbCollectionFilters(watchRegion = "US", withWatchProviders = provider.toString()),
                    ),
                    genre("Action", "10759"),
                    genre("Comedy", "35"),
                    genre("Drama", "18"),
                    genre("Sci-Fi & Fantasy", "10765"),
                    tmdb(
                        "$title · Movies", "DISCOVER", "movie",
                        com.nuvio.app.features.collection.TmdbCollectionFilters(watchRegion = "US", withWatchProviders = provider.toString()),
                    ),
                ),
            )
        }
        val collection = com.nuvio.app.features.collection.Collection(
            id = DEBUG_SEED_COLLECTION_ID,
            title = "Streaming Services",
            viewMode = "ROWS",
            showAllTab = false,
            folders = listOf(
                service("netflix", "Netflix", 213, 8, "/wwemzKWzjKYJFfCeiB57q3r4Bcm.png"),
                service("disney", "Disney+", 2739, 337, "/1edZOYAfoyZyZ3rklNSiUpXX30Q.png"),
                service("max", "Max", 3186, 1899, "/nmU0UMDJB3dRRQSTUqawzF2Od1a.png"),
                service("prime", "Prime Video", 1024, 9, "/w7HfLNm9CWwRmAMU58udl2L7We7.png"),
                service("apple", "Apple TV+", 2552, 350, "/bngHRFi794mnMq34gfVcm9nDxN1.png"),
                service("hulu", "Hulu", 453, 15, "/pqUTCleNUiTLAVlelGxUgWn1ELh.png"),
            ),
        )
        com.nuvio.app.features.collection.CollectionStorage.savePayload(json.encodeToString(listOf(collection)))
        println("IGUANI_DEBUG_GUEST_SEED: saved a local Streaming Services collection (guest)")
    }
}

private const val DEBUG_SEED_COLLECTION_PREFIX = "debug-streaming-services"
/** Bump the suffix when the seed changes; an older seed copy is then replaced on the next launch. */
private const val DEBUG_SEED_COLLECTION_ID = "debug-streaming-services-v2"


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
        "livetest" -> debugLiveTestRoute(spec.substringAfter(':', "").trim())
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
    val title = debugPlayerTitle(source)
    val launchId = PlayerLaunchStore.put(
        PlayerLaunch(
            profileId = DebugPlaybackSandbox.ProfileId,
            title = title,
            sourceUrl = source,
            streamTitle = "Debug test stream",
            providerName = "iGuani debug",
            contentType = "movie",
            videoId = null,
            parentMetaId = DebugPlaybackSandbox.ParentMetaId,
            parentMetaType = "movie",
        )
    )
    return PlayerRoute(launchId = launchId, title = title)
}

/** "Apple BipBop" for the default stream, otherwise "Test stream · <host>" from the URL. */
private fun debugPlayerTitle(url: String): String {
    if (url == DEBUG_PLAYER_DEFAULT_URL) return "Apple BipBop"
    val host = url.substringAfter("://").substringBefore('/').substringBefore(':').removePrefix("www.")
    return if (host.isBlank()) "Test stream" else "Test stream · $host"
}

/** Debug only: a live channel (auto-switch on) whose links are [urls] split on '|'; nothing reaches the account. */
private fun debugLiveTestRoute(urls: String): AppRoute? {
    val links = urls.split('|').map(String::trim).filter { it.startsWith("http") }
    if (links.isEmpty()) return null
    com.nuvio.app.features.player.IguaniDebugLaunch.liveLinks = links
    val first = com.nuvio.app.features.streams.StreamItem(
        name = "Test link 1",
        url = links.first(),
        addonName = "iGuani debug",
        addonId = "iguani-debug",
    )
    val launchId = PlayerLaunchStore.put(
        PlayerLaunch(
            profileId = DebugPlaybackSandbox.ProfileId,
            title = "Live auto-switch test",
            sourceUrl = links.first(),
            streamTitle = "Test link 1",
            providerName = "iGuani debug",
            contentType = "tv",
            videoId = DebugPlaybackSandbox.LiveVideoId,
            parentMetaId = DebugPlaybackSandbox.ParentMetaId,
            parentMetaType = "tv",
            stream = first,
        )
    )
    return PlayerRoute(launchId = launchId, title = "Live auto-switch test")
}
