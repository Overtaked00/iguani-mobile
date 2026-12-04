package com.nuvio.app.features.plugins

internal fun pluginContentId(
    videoId: String,
    season: Int?,
    episode: Int?,
): String {
    val trimmed = videoId.trim()
    if (trimmed.isBlank()) return videoId

    val withoutPrefix = when {
        trimmed.startsWith("tmdb:") -> trimmed.removePrefix("tmdb:")
        trimmed.startsWith("tmdb/") -> trimmed.removePrefix("tmdb/")
        else -> trimmed
    }

    val withoutEpisodeSuffix = if (season != null && episode != null) {
        withoutPrefix.removeSuffix(":$season:$episode")
    } else {
        withoutPrefix
    }

    return withoutEpisodeSuffix.substringBefore('/').ifBlank { trimmed }
}

/**
 * iGuani: live sports games and channels from the Sports addon ("sports:<game>" / "sports:ch:<channel>") run
 * plugins of their own type, "live" (as on the TV app), so a live-links plugin such as iGuani Live runs for them
 * and never for films or shows. The addon itself lists these items as type "tv", which no live plugin declares.
 */
internal const val IGUANI_LIVE_PLUGIN_TYPE = "live"

internal fun isIguaniLiveId(videoId: String): Boolean = videoId.trim().startsWith("sports:", ignoreCase = true)

/** The plugin type to look up and pass to plugins for [videoId]: "live" for live games/channels, else [type]. */
internal fun pluginTypeFor(type: String, videoId: String): String =
    if (isIguaniLiveId(videoId)) IGUANI_LIVE_PLUGIN_TYPE else type
