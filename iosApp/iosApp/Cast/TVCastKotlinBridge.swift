import ComposeApp
import Foundation

// Connects the shared player's "Play on TV" button (PlayerCast.kt) to TVCastCoordinator.

enum PlayerCastRegistration {
    static func register() {
        PlayerCastRegistry.shared.register(handler: PlayerCastHandlerImpl())
    }
}

final class PlayerCastHandlerImpl: NSObject, PlayerCastHandler {
    func castStream(request: PlayerCastRequest, callback: PlayerCastCallback) {
        let media = TVCastMedia(
            url: request.sourceUrl,
            headers: request.sourceHeaders,
            title: request.title,
            subtitle: request.subtitle,
            posterUrl: request.posterUrl,
            resumePositionMs: request.resumePositionMs,
            durationMs: request.durationMs,
            subtitles: request.subtitles.map {
                TVCastSubtitle(url: $0.url, name: $0.name, language: $0.language)
            },
            servedFromPhone: request.servedFromPhone,
            hasSeparateAudio: request.hasSeparateAudio,
            isEncrypted: request.isEncrypted,
            canPickAnotherStream: request.canPickAnotherStream,
            firstSubtitleActive: request.firstSubtitleActive
        )
        let events = PlayerCastEventsAdapter(callback: callback)
        let present = {
            // The coordinator holds events weakly; keep the adapter alive for the cast session.
            PlayerCastEventsAdapter.current = events
            TVCastCoordinator.shared.present(media, events: events)
        }
        if Thread.isMainThread { present() } else { DispatchQueue.main.async(execute: present) }
    }
}

private final class PlayerCastEventsAdapter: TVCastEvents {
    static var current: PlayerCastEventsAdapter?

    private let callback: PlayerCastCallback

    init(callback: PlayerCastCallback) {
        self.callback = callback
    }

    func tvCastDidStart() { callback.onCastStarted() }
    func tvCastDidEnd(positionMs: Int64) { callback.onCastEnded(positionMs: positionMs) }
    func tvCastPickAnotherStream() { callback.onPickAnotherStream() }
}
