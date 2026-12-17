package com.nuvio.app.features.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.concurrent.Volatile

/**
 * iGuani: the player is shown as the small mini player in a corner while other pages are used. It shows only the
 * video then: no controls, panels, prompts or keyboard focus (the page underneath keeps those).
 */
val LocalPlayerMiniMode = staticCompositionLocalOf { false }

/** iGuani: shrinks the player to the mini player; null where the app has no mini player (the button is hidden). */
val LocalPlayerMinimize = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * iGuani: system Picture-in-Picture, the floating video window that stays over other apps (on a Mac: over every
 * other window). The platform registers a handler at startup (iOS: MPVPlayerBridge.swift); without one the button
 * is hidden.
 */
interface PlayerPictureInPictureHandler {
    /** Whether the current video can go into the floating window right now. */
    fun isAvailable(): Boolean

    /** Starts the floating window; false when the system refused (no video frame yet, not supported). */
    fun start(): Boolean
}

object PlayerPictureInPictureRegistry {
    @Volatile
    internal var handler: PlayerPictureInPictureHandler? = null
        private set

    fun register(handler: PlayerPictureInPictureHandler) {
        this.handler = handler
    }
}

/** iGuani: the floating-window button's action, or null when this platform has no Picture-in-Picture. */
internal fun pictureInPictureClickHandler(): (() -> Unit)? {
    val handler = PlayerPictureInPictureRegistry.handler ?: return null
    return {
        if (!handler.start()) {
            com.nuvio.app.core.ui.NuvioToastController.show(
                "The floating window isn't available for this video yet. Try again once it's playing.",
            )
        }
    }
}

/**
 * iGuani: where the native app hosts the player above the pages (the Mac app), it tells the player here whether
 * it is currently the corner mini player, and registers what "Mini player" does. Elsewhere nothing registers and
 * the player stays full screen with no "Mini player" button.
 */
object PlayerHostBridge {
    var isMinimized by mutableStateOf(false)
        private set

    @Volatile
    var minimizeHandler: (() -> Unit)? = null
        private set

    fun updateMinimized(minimized: Boolean) {
        isMinimized = minimized
    }

    fun registerMinimizeHandler(handler: () -> Unit) {
        minimizeHandler = handler
    }
}
