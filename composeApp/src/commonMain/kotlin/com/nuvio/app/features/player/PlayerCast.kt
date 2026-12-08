package com.nuvio.app.features.player

import kotlin.concurrent.Volatile

/**
 * "Play on TV" (Google Cast / AirPlay). The platform registers a [PlayerCastHandler] at startup
 * (iOS: iosApp/iosApp/Cast); where none is registered (Android, desktop) the player hides the cast button.
 *
 * The TV fetches the stream itself, so the request carries what the platform needs to decide whether that
 * can work: the URL, the request headers the stream needs, and whether it only exists on the phone.
 */
class PlayerCastSubtitle(
    val url: String,
    val name: String,
    val language: String,
)

class PlayerCastRequest(
    val sourceUrl: String,
    val sourceHeaders: Map<String, String>,
    val title: String,
    val subtitle: String?,
    val posterUrl: String?,
    val resumePositionMs: Long,
    /** 0 when unknown (live streams, not loaded yet). */
    val durationMs: Long,
    val subtitles: List<PlayerCastSubtitle>,
    /** Torrent / usenet / local-engine stream served from the phone itself (the TV can't reach it). */
    val servedFromPhone: Boolean,
    /** Video and audio come from two URLs; a TV receiver plays one URL. */
    val hasSeparateAudio: Boolean,
    /** ClearKey-encrypted; the keys can't be handed to the TV. */
    val isEncrypted: Boolean,
    /** The player can show its sources list, so "pick another stream" is offered. */
    val canPickAnotherStream: Boolean,
    /** iGuani: [subtitles]' first entry is the one showing here, so the TV turns it on too. */
    val firstSubtitleActive: Boolean = false,
)

/** Called on the main thread by the platform cast UI. */
interface PlayerCastCallback {
    /** Media was handed to a TV: the phone player should pause. */
    fun onCastStarted()

    /** Casting stopped; [positionMs] is the TV's last position (or -1 when unknown). */
    fun onCastEnded(positionMs: Long)

    /** The user wants a different stream (e.g. a debrid/direct link) because this one can't be cast. */
    fun onPickAnotherStream()
}

interface PlayerCastHandler {
    fun castStream(request: PlayerCastRequest, callback: PlayerCastCallback)
}

object PlayerCastRegistry {
    @Volatile
    internal var handler: PlayerCastHandler? = null
        private set

    fun register(handler: PlayerCastHandler) {
        this.handler = handler
    }
}
