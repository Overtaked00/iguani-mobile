import AVFoundation
import AVKit
import GoogleCast
import UIKit

// "Play on TV": hands the current stream to a TV instead of playing it on the phone.
//
// - Google Cast (Chromecast built-in TVs such as VIZIO SmartCast, Google TV, Android TV): the Default Media
//   Receiver fetches the URL itself, so it gets no custom request headers and can't reach URLs served by
//   the phone (torrent / usenet engine on 127.0.0.1). The SDK's own device dialog and expanded controller
//   are used for picking a TV and as the remote (play/pause, seek, captions, stop, volume via the
//   phone's volume buttons and the device dialog).
// - AirPlay (Apple TV, AirPlay 2 TVs): the MPV player can't do AirPlay video, so the stream is opened in
//   an AVPlayer with external playback allowed; the user picks the TV from its AirPlay button. AVPlayer
//   only plays MP4/MOV/HLS; MKV etc. need Screen Mirroring from Control Center instead.
//
// This file does not depend on the Kotlin framework; TVCastKotlinBridge.swift adapts the Kotlin request.

struct TVCastSubtitle {
    let url: String
    let name: String
    let language: String
}

struct TVCastMedia {
    let url: String
    let headers: [String: String]
    let title: String
    let subtitle: String?
    let posterUrl: String?
    let resumePositionMs: Int64
    let durationMs: Int64
    let subtitles: [TVCastSubtitle]
    let servedFromPhone: Bool
    let hasSeparateAudio: Bool
    let isEncrypted: Bool
    let canPickAnotherStream: Bool
    var firstSubtitleActive: Bool = false
}

protocol TVCastEvents: AnyObject {
    func tvCastDidStart()
    func tvCastDidEnd(positionMs: Int64)
    func tvCastPickAnotherStream()
}

// MARK: - What the TV can play

struct TVCastCheck {
    enum Container {
        case hls, dash, mp4, webm, matroska, avi, transportStream, audio, unknown
    }

    /** Reasons no TV can play this URL at all. */
    let blockers: [String]
    /** Reasons the TV may refuse it (shown, but the user can try anyway). */
    let castWarnings: [String]
    let airPlayWarnings: [String]
    let container: Container

    init(_ media: TVCastMedia) {
        let url = URL(string: media.url)
        let scheme = url?.scheme?.lowercased() ?? ""
        let host = url?.host?.lowercased() ?? ""
        let container = TVCastCheck.container(of: url)
        self.container = container

        var blockers: [String] = []
        if media.servedFromPhone || TVCastCheck.isPhoneLocal(host: host) || scheme == "torrent" || scheme == "magnet" {
            blockers.append("This stream is served by iGuani on your phone (torrent, usenet or a local engine), so the TV can't reach it. Pick a debrid or direct link instead.")
        } else if scheme == "file" {
            blockers.append("This is a download saved on your phone, so the TV can't reach it.")
        } else if scheme != "http" && scheme != "https" {
            blockers.append("The TV can't open this kind of link.")
        }
        if media.hasSeparateAudio {
            blockers.append("This stream has its video and audio in separate files; a TV plays only one.")
        }
        if media.isEncrypted {
            blockers.append("This stream is encrypted with keys iGuani can't hand to the TV.")
        }
        self.blockers = blockers

        var common: [String] = []
        if !media.headers.isEmpty {
            common.append("This stream needs special request headers (\(media.headers.keys.sorted().joined(separator: ", "))) that the TV can't send, so it will probably refuse it.")
        }

        var cast = common
        switch container {
        case .matroska, .avi:
            cast.append("MKV/AVI files often don't play on Chromecast TVs (MP4 and HLS do).")
        case .dash, .hls:
            cast.append("Adaptive streams only play on Chromecast if their server allows it (CORS).")
        default:
            break
        }
        castWarnings = cast

        var airPlay = common
        switch container {
        case .matroska, .avi, .webm:
            airPlay.append("AirPlay can't send MKV/AVI/WebM files; use Screen Mirroring from Control Center instead.")
        case .dash:
            airPlay.append("AirPlay can't play DASH streams.")
        default:
            break
        }
        airPlayWarnings = airPlay
    }

    static func isPhoneLocal(host: String) -> Bool {
        host.isEmpty || host == "localhost" || host == "::1" || host == "[::1]" || host == "0.0.0.0" ||
            host.hasPrefix("127.") || host.hasSuffix(".localhost")
    }

    static func container(of url: URL?) -> Container {
        guard let url else { return .unknown }
        let candidates = [url.pathExtension.lowercased()] + (URLComponents(url: url, resolvingAgainstBaseURL: false)?
            .queryItems?
            .compactMap { $0.value.map { URL(fileURLWithPath: $0).pathExtension.lowercased() } } ?? [])
        for ext in candidates {
            switch ext {
            case "m3u8", "m3u": return .hls
            case "mpd": return .dash
            case "mp4", "m4v", "mov": return .mp4
            case "webm": return .webm
            case "mkv": return .matroska
            case "avi", "wmv", "flv": return .avi
            case "ts", "m2ts": return .transportStream
            case "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav": return .audio
            default: continue
            }
        }
        return .unknown
    }

    var castContentType: String {
        switch container {
        case .hls: return "application/x-mpegURL"
        case .dash: return "application/dash+xml"
        case .webm: return "video/webm"
        case .matroska: return "video/x-matroska"
        case .avi: return "video/x-msvideo"
        case .transportStream: return "video/mp2t"
        case .audio: return "audio/mpeg"
        case .mp4, .unknown: return "video/mp4"
        }
    }
}

// MARK: - Coordinator

final class TVCastCoordinator: NSObject {
    static let shared = TVCastCoordinator()

    private weak var events: TVCastEvents?
    private var pendingMedia: (media: TVCastMedia, requestedAt: Date)?
    private var castingMedia = false
    private var lastCastPositionMs: Int64 = -1
    private var listening = false

    private var castContext: GCKCastContext {
        if !GCKCastContext.isSharedInstanceInitialized() {
            let criteria = GCKDiscoveryCriteria(applicationID: kGCKDefaultMediaReceiverApplicationID)
            let options = GCKCastOptions(discoveryCriteria: criteria)
            options.physicalVolumeButtonsWillControlDeviceVolume = true
            options.stopReceiverApplicationWhenEndingSession = true
            // The context is created only when the user taps "Play on TV", so discover right away (this is
            // when iOS asks for local network access) instead of waiting for a tap on a GCKUICastButton.
            options.startDiscoveryAfterFirstTapOnCastButton = false
            GCKCastContext.setSharedInstanceWith(options)
            let context = GCKCastContext.sharedInstance()
            context.useDefaultExpandedMediaControls = true
            let expanded = context.defaultExpandedMediaControlsViewController
            expanded.setButtonType(.closedCaptions, at: 0)
            expanded.setButtonType(.rewind30Seconds, at: 1)
            expanded.setButtonType(.forward30Seconds, at: 2)
            // A Mac has no volume buttons, so the stock mute toggle left no way to change the TV's volume.
            // This button opens a slider (plus mute) bound to the cast device's volume.
            expanded.setButtonType(.custom, at: 3)
            expanded.setCustomButton(TVCastVolumeButton.make(), at: 3)
        }
        let context = GCKCastContext.sharedInstance()
        if !listening {
            listening = true
            context.sessionManager.add(self)
        }
        return context
    }

    /** Entry point from the player's "Play on TV" button. */
    func present(_ media: TVCastMedia, events: TVCastEvents) {
        dispatchPrecondition(condition: .onQueue(.main))
        self.events = events
        pendingMedia = nil
        guard let presenter = Self.topViewController() else { return }
        let check = TVCastCheck(media)

        if !check.blockers.isEmpty {
            let alert = UIAlertController(
                title: "Can't play this on a TV",
                message: (check.blockers + ["Screen Mirroring from Control Center still works for any stream."])
                    .joined(separator: "\n\n"),
                preferredStyle: .alert
            )
            if media.canPickAnotherStream {
                alert.addAction(UIAlertAction(title: "Pick another stream", style: .default) { [weak self] _ in
                    self?.events?.tvCastPickAnotherStream()
                })
            }
            alert.addAction(UIAlertAction(title: "Cancel", style: .cancel))
            presenter.present(alert, animated: true)
            return
        }

        let context = castContext
        let session = context.sessionManager.currentCastSession
        let deviceName = session?.device.friendlyName ?? "TV"

        var message: [String] = []
        if !check.castWarnings.isEmpty {
            message.append("Chromecast: " + check.castWarnings.joined(separator: " "))
        }
        if !check.airPlayWarnings.isEmpty {
            message.append("AirPlay: " + check.airPlayWarnings.joined(separator: " "))
        }
        let sheet = UIAlertController(
            title: session != nil ? "Connected to \(deviceName)" : "Play on TV",
            message: message.isEmpty ? nil : message.joined(separator: "\n\n"),
            preferredStyle: .actionSheet
        )
        if session != nil {
            sheet.addAction(UIAlertAction(title: "Play on \(deviceName)", style: .default) { [weak self] _ in
                self?.loadOnCastDevice(media)
            })
            if session?.remoteMediaClient?.mediaStatus != nil {
                sheet.addAction(UIAlertAction(title: "Show TV remote", style: .default) { _ in
                    GCKCastContext.sharedInstance().presentDefaultExpandedMediaControls()
                })
            }
            sheet.addAction(UIAlertAction(title: "Stop casting", style: .destructive) { _ in
                GCKCastContext.sharedInstance().sessionManager.endSessionAndStopCasting(true)
            })
        } else {
            sheet.addAction(UIAlertAction(title: "Chromecast / Google Cast TV", style: .default) { [weak self] _ in
                guard let self else { return }
                self.pendingMedia = (media, Date())
                let context = self.castContext
                context.discoveryManager.startDiscovery()
                context.presentCastDialog()
            })
        }
        sheet.addAction(UIAlertAction(title: "AirPlay", style: .default) { [weak self] _ in
            self?.presentAirPlay(media)
        })
        if media.canPickAnotherStream && !(check.castWarnings.isEmpty && check.airPlayWarnings.isEmpty) {
            sheet.addAction(UIAlertAction(title: "Pick another stream", style: .default) { [weak self] _ in
                self?.events?.tvCastPickAnotherStream()
            })
        }
        sheet.addAction(UIAlertAction(title: "Cancel", style: .cancel))
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = presenter.view
            popover.sourceRect = CGRect(x: presenter.view.bounds.midX, y: presenter.view.bounds.midY, width: 1, height: 1)
            popover.permittedArrowDirections = []
        }
        presenter.present(sheet, animated: true)
    }

    // MARK: Google Cast

    private func loadOnCastDevice(_ media: TVCastMedia) {
        guard let session = castContext.sessionManager.currentCastSession,
              let client = session.remoteMediaClient,
              let url = URL(string: media.url) else {
            showError("Lost the connection to the TV. Try again.", media: media)
            return
        }
        let check = TVCastCheck(media)

        let metadata = GCKMediaMetadata(metadataType: .movie)
        metadata.setString(media.title, forKey: kGCKMetadataKeyTitle)
        if let subtitle = media.subtitle, !subtitle.isEmpty {
            metadata.setString(subtitle, forKey: kGCKMetadataKeySubtitle)
        }
        if let poster = media.posterUrl.flatMap(URL.init(string:)) {
            metadata.addImage(GCKImage(url: poster, width: 480, height: 720))
        }

        // The Default Media Receiver shows WebVTT/TTML text tracks only (served with CORS). Everything else (mostly
        // SRT from OpenSubtitles) goes through the iguani-subs worker, which rebuilds it as WebVTT with CORS.
        var tracks: [GCKMediaTrack] = []
        for (index, sub) in media.subtitles.enumerated() {
            let path = URL(string: sub.url)?.path.lowercased() ?? ""
            let contentType: String
            var trackUrl = sub.url
            if path.hasSuffix(".vtt") || path.hasSuffix(".webvtt") {
                contentType = "text/vtt"
            } else if path.hasSuffix(".ttml") || path.hasSuffix(".dfxp") {
                contentType = "application/ttml+xml"
            } else {
                guard let encoded = sub.url.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { continue }
                trackUrl = "https://iguani-subs.nuvio-cw.workers.dev/vtt?u=\(encoded)"
                contentType = "text/vtt"
            }
            if let track = GCKMediaTrack(
                identifier: index + 1,
                contentIdentifier: trackUrl,
                contentType: contentType,
                type: .text,
                textSubtype: .subtitles,
                name: sub.name,
                languageCode: sub.language.isEmpty ? nil : sub.language,
                customData: nil
            ) {
                tracks.append(track)
            }
        }

        let builder = GCKMediaInformationBuilder(contentURL: url)
        builder.contentID = media.url
        builder.contentType = check.castContentType
        builder.metadata = metadata
        if media.durationMs > 0 {
            builder.streamType = .buffered
            builder.streamDuration = TimeInterval(media.durationMs) / 1000
        } else {
            builder.streamType = check.container == .hls ? .live : .buffered
        }
        if !tracks.isEmpty {
            builder.mediaTracks = tracks
        }

        let request = GCKMediaLoadRequestDataBuilder()
        request.mediaInformation = builder.build()
        request.autoplay = NSNumber(value: true)
        // Turn on the subtitle that was showing on this device (it is sent first, as track 1).
        if media.firstSubtitleActive, tracks.first?.identifier == 1 {
            request.activeTrackIDs = [NSNumber(value: 1)]
        }
        if media.resumePositionMs > 0 && media.durationMs > 0 {
            request.startTime = TimeInterval(media.resumePositionMs) / 1000
        }

        castingMedia = true
        lastCastPositionMs = media.resumePositionMs
        activeMedia = media
        if listenedClient !== client {
            client.add(self)
            listenedClient = client
        }
        let loadRequest = client.loadMedia(with: request.build())
        loadRequest.delegate = self
        events?.tvCastDidStart()
    }

    private var activeMedia: TVCastMedia?
    private weak var listenedClient: GCKRemoteMediaClient?

    private func endCasting(positionMs: Int64) {
        guard castingMedia else { return }
        castingMedia = false
        activeMedia = nil
        events?.tvCastDidEnd(positionMs: positionMs)
    }

    // MARK: AirPlay

    private func presentAirPlay(_ media: TVCastMedia) {
        guard let url = URL(string: media.url), let presenter = Self.topViewController() else { return }
        let controller = AirPlayPlaybackViewController(url: url, media: media) { [weak self] positionMs in
            self?.events?.tvCastDidEnd(positionMs: positionMs)
        }
        controller.onFailure = { [weak self] message in
            self?.showError(message, media: media)
        }
        events?.tvCastDidStart()
        presenter.present(controller, animated: true)
    }

    // MARK: Helpers

    private func showError(_ message: String, media: TVCastMedia?) {
        // The Google Cast expanded controls close themselves when the TV goes idle with an error, and an alert
        // shown on top of them vanished with them. Close them first, then show the alert underneath.
        if let top = Self.topViewController(), top.presentingViewController != nil,
           String(describing: type(of: top)).hasPrefix("GCKUI") {
            top.dismiss(animated: true) { [weak self] in self?.presentError(message, media: media) }
        } else {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in self?.presentError(message, media: media) }
        }
    }

    private func presentError(_ message: String, media: TVCastMedia?) {
        guard let presenter = Self.topViewController(skippingCastControls: true) else { return }
        let alert = UIAlertController(title: "The TV couldn't play this", message: message, preferredStyle: .alert)
        if media?.canPickAnotherStream == true {
            alert.addAction(UIAlertAction(title: "Pick another stream", style: .default) { [weak self] _ in
                self?.events?.tvCastPickAnotherStream()
            })
        }
        alert.addAction(UIAlertAction(title: "OK", style: .cancel))
        presenter.present(alert, animated: true)
    }

    static func topViewController(skippingCastControls: Bool = false) -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let window = scenes.flatMap(\.windows).first(where: \.isKeyWindow)
            ?? scenes.flatMap(\.windows).first
        var top = window?.rootViewController
        while let presented = top?.presentedViewController, !presented.isBeingDismissed {
            if skippingCastControls && String(describing: type(of: presented)).hasPrefix("GCKUI") { break }
            top = presented
        }
        return top
    }
}

// MARK: - Cast session / media callbacks

extension TVCastCoordinator: GCKSessionManagerListener {
    func sessionManager(_ sessionManager: GCKSessionManager, didStart session: GCKCastSession) {
        guard let pending = pendingMedia else { return }
        pendingMedia = nil
        // Ignore a picker the user walked away from long ago.
        guard Date().timeIntervalSince(pending.requestedAt) < 300 else { return }
        loadOnCastDevice(pending.media)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didFailToStart session: GCKCastSession, withError error: Error) {
        let media = pendingMedia?.media
        pendingMedia = nil
        showError("Couldn't connect to \(session.device.friendlyName ?? "the TV"): \(error.localizedDescription)", media: media)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, willEnd session: GCKCastSession) {
        if let position = session.remoteMediaClient?.approximateStreamPosition(), position.isFinite, position > 0 {
            lastCastPositionMs = Int64(position * 1000)
        }
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didEnd session: GCKCastSession, withError error: Error?) {
        endCasting(positionMs: lastCastPositionMs)
    }
}

extension TVCastCoordinator: GCKRemoteMediaClientListener {
    func remoteMediaClient(_ client: GCKRemoteMediaClient, didUpdate mediaStatus: GCKMediaStatus?) {
        guard castingMedia, let status = mediaStatus else { return }
        // Ignore status left over from an earlier item in the same session.
        if let contentID = status.mediaInformation?.contentID, contentID != activeMedia?.url { return }
        if status.streamPosition.isFinite, status.streamPosition > 0 {
            lastCastPositionMs = Int64(status.streamPosition * 1000)
        }
        if status.playerState == .idle && status.idleReason == .error {
            let media = activeMedia
            endCasting(positionMs: lastCastPositionMs)
            showError("The TV stopped with a playback error. The format may not be supported there, or the link needs headers the TV can't send. Try a different (debrid / MP4) stream.", media: media)
        }
    }
}

extension TVCastCoordinator: GCKRequestDelegate {
    func requestDidComplete(_ request: GCKRequest) {
        GCKCastContext.sharedInstance().presentDefaultExpandedMediaControls()
    }

    func request(_ request: GCKRequest, didFailWithError error: GCKError) {
        let media = activeMedia
        endCasting(positionMs: lastCastPositionMs)
        showError("The TV refused this stream (\(error.localizedDescription)). It may need headers the TV can't send or be in a format the TV can't play.", media: media)
    }
}

// MARK: - AirPlay player

/// Full-screen AVPlayer used only to send a stream to an AirPlay TV. The user taps the AirPlay button
/// (in the bar or in the player controls) and picks the TV; Done returns to the phone player.
final class AirPlayPlaybackViewController: UIViewController {
    private let player: AVPlayer
    private let playerController = AVPlayerViewController()
    private let onDone: (Int64) -> Void
    var onFailure: ((String) -> Void)?
    private var statusObservation: NSKeyValueObservation?
    private var finished = false

    init(url: URL, media: TVCastMedia, onDone: @escaping (Int64) -> Void) {
        var options: [String: Any] = [:]
        if !media.headers.isEmpty {
            // Widely used but undocumented AVURLAsset option; only affects requests made by this phone.
            options["AVURLAssetHTTPHeaderFieldsKey"] = media.headers
        }
        let asset = AVURLAsset(url: url, options: options)
        let item = AVPlayerItem(asset: asset)
        player = AVPlayer(playerItem: item)
        player.allowsExternalPlayback = true
        player.usesExternalPlaybackWhileExternalScreenIsActive = true
        if media.resumePositionMs > 0 {
            player.seek(to: CMTime(value: media.resumePositionMs, timescale: 1000), toleranceBefore: .zero, toleranceAfter: .positiveInfinity)
        }
        self.onDone = onDone
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
        statusObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            guard item.status == .failed else { return }
            DispatchQueue.main.async {
                guard let self, !self.finished else { return }
                let reason = item.error?.localizedDescription ?? "unknown error"
                self.finish {
                    self.onFailure?("AirPlay couldn't open this stream (\(reason)). MKV files and links that need headers don't work over AirPlay; use Screen Mirroring or another stream.")
                }
            }
        }
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .all }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        playerController.player = player
        playerController.allowsPictureInPicturePlayback = false
        playerController.updatesNowPlayingInfoCenter = true
        addChild(playerController)
        playerController.view.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(playerController.view)
        playerController.didMove(toParent: self)

        let done = UIButton(type: .system)
        done.setTitle("Done", for: .normal)
        done.titleLabel?.font = .preferredFont(forTextStyle: .headline)
        done.tintColor = .white
        done.addTarget(self, action: #selector(doneTapped), for: .touchUpInside)

        let hint = UILabel()
        hint.text = "Tap AirPlay and choose your TV"
        hint.textColor = .white
        hint.font = .preferredFont(forTextStyle: .subheadline)
        hint.adjustsFontSizeToFitWidth = true
        hint.minimumScaleFactor = 0.7

        let routePicker = AVRoutePickerView()
        routePicker.prioritizesVideoDevices = true
        routePicker.tintColor = .white
        routePicker.activeTintColor = .systemBlue

        let bar = UIStackView(arrangedSubviews: [done, hint, routePicker])
        bar.axis = .horizontal
        bar.alignment = .center
        bar.spacing = 12
        bar.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(bar)

        NSLayoutConstraint.activate([
            bar.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 4),
            bar.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 16),
            bar.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -16),
            bar.heightAnchor.constraint(equalToConstant: 44),
            routePicker.widthAnchor.constraint(equalToConstant: 44),
            routePicker.heightAnchor.constraint(equalToConstant: 44),
            playerController.view.topAnchor.constraint(equalTo: bar.bottomAnchor, constant: 4),
            playerController.view.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            playerController.view.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            playerController.view.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])

        player.play()
    }

    @objc private func doneTapped() {
        finish(then: nil)
    }

    private func finish(then: (() -> Void)?) {
        guard !finished else { return }
        finished = true
        let seconds = player.currentTime().seconds
        let positionMs: Int64 = seconds.isFinite && seconds > 0 ? Int64(seconds * 1000) : -1
        player.pause()
        player.replaceCurrentItem(with: nil)
        statusObservation = nil
        dismiss(animated: true) { [onDone] in
            onDone(positionMs)
            then?()
        }
    }
}


// MARK: - Volume

/** The speaker button on the cast screen: opens [TVCastVolumeSheet]. */
enum TVCastVolumeButton {
    static func make() -> UIButton {
        let button = UIButton(type: .system)
        button.setImage(UIImage(systemName: "speaker.wave.2.fill"), for: .normal)
        button.tintColor = .white
        button.accessibilityLabel = "TV volume"
        button.addAction(UIAction { _ in
            guard let presenter = TVCastCoordinator.topViewController() else { return }
            let sheet = TVCastVolumeSheet()
            sheet.modalPresentationStyle = .formSheet
            if #available(iOS 15.0, *), let controller = sheet.sheetPresentationController {
                controller.detents = [.medium()]
            }
            presenter.present(sheet, animated: true)
        }, for: .touchUpInside)
        return button
    }
}

/** A slider and mute switch for the TV's volume, kept in step with the TV by GCKUIDeviceVolumeController. */
final class TVCastVolumeSheet: UIViewController {
    private let volume = GCKUIDeviceVolumeController()
    private let slider = UISlider()
    private let down = UIButton(type: .system)
    private let up = UIButton(type: .system)
    private let mute = UISwitch()

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor(white: 0.1, alpha: 1)

        let title = UILabel()
        title.text = "TV volume"
        title.textColor = .white
        title.font = .boldSystemFont(ofSize: 18)

        slider.minimumValue = 0
        slider.maximumValue = 1
        slider.minimumValueImage = UIImage(systemName: "speaker.fill")
        slider.maximumValueImage = UIImage(systemName: "speaker.wave.3.fill")
        slider.tintColor = .white
        volume.volumeSlider = slider

        down.setTitle("  −  ", for: .normal)
        up.setTitle("  +  ", for: .normal)
        for b in [down, up] {
            b.titleLabel?.font = .boldSystemFont(ofSize: 28)
            b.tintColor = .white
        }
        down.addAction(UIAction { [weak self] _ in self?.volume.volumeDown() }, for: .touchUpInside)
        up.addAction(UIAction { [weak self] _ in self?.volume.volumeUp() }, for: .touchUpInside)

        volume.muteSwitch = mute
        let muteLabel = UILabel()
        muteLabel.text = "Mute"
        muteLabel.textColor = .white
        let muteRow = UIStackView(arrangedSubviews: [muteLabel, UIView(), mute])
        muteRow.axis = .horizontal

        let row = UIStackView(arrangedSubviews: [down, slider, up])
        row.axis = .horizontal
        row.spacing = 12
        row.alignment = .center

        let done = UIButton(type: .system)
        done.setTitle("Done", for: .normal)
        done.tintColor = .white
        done.addAction(UIAction { [weak self] _ in self?.dismiss(animated: true) }, for: .touchUpInside)

        let stack = UIStackView(arrangedSubviews: [title, row, muteRow, done])
        stack.axis = .vertical
        stack.spacing = 24
        stack.alignment = .fill
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 28),
            stack.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -28),
            stack.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 28),
        ])
    }
}
