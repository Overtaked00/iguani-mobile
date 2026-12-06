package com.nuvio.app.features.player

/**
 * iGuani local simulator loop: the debug-only `player:` route (iosMain DebugRoute.kt) plays a public
 * test stream under this fake profile and parent id. Nothing played under it may reach the signed-in
 * account: watch progress, add-on player events and tracker scrobbles all skip it.
 */
object DebugPlaybackSandbox {
    const val ProfileId: Int = -7341
    const val ParentMetaId: String = "iguani-debug-player"

    /** Video id of the debug-only `livetest:` route: a live channel whose links are [IguaniDebugLaunch.liveLinks]. */
    const val LiveVideoId: String = "iguani-debug-player:live"

    fun isSandboxed(profileId: Int?, parentMetaId: String?): Boolean =
        profileId == ProfileId || parentMetaId == ParentMetaId
}

/**
 * Set by the iOS debug route hook (Debug binaries only). With a signed-in account the app gate then
 * re-enters the last active profile, as "remember last profile" would, instead of stopping at the
 * profile picker. It never picks a different profile.
 */
object IguaniDebugLaunch {
    var routeActive: Boolean = false

    /** Debug route "player@<ms>": hold a seek-bar drag at this position so the thumbnail can be captured. */
    var scrubPreviewMs: Long? = null

    /** Debug route "search:<query>": Search opens with this query typed (nothing is saved to history). */
    var searchQuery: String? = null

    /**
     * Debug route "livetest:<url>|<url>…": the links of a fake live channel, so the Live TV auto-switch can be
     * watched on dead / stalling test URLs. Played under [DebugPlaybackSandbox]; nothing reaches the account.
     */
    var liveLinks: List<String>? = null
}
