import ComposeApp
import Foundation
import Libavcodec
import Libavformat
import Libavutil
import Libswscale
import UIKit

/// iGuani: seek thumbnails like the TV app. A second, independent FFmpeg connection to the stream
/// (the same FFmpeg MPVKit plays with) seeks to the keyframe at or before the target time, decodes only
/// that keyframe, scales it to a small picture and returns it as JPEG. Playback is never touched.
enum SeekThumbnailNativeRegistration {
    static func register() {
        SeekThumbnailNativeRegistry.shared.register(bridge: SeekThumbnailNativeBridgeImpl())
    }
}

final class SeekThumbnailNativeBridgeImpl: NSObject, SeekThumbnailNativeBridge {
    func openSession(url: String, headers: [String: String]) -> (any SeekThumbnailNativeSession)? {
        SeekThumbnailSession.open(url: url, headers: headers)
    }
}

private let seekThumbNoTimestamp = Int64.min
/// One picture may read at most this many packets of the video track after the seek.
private let seekThumbMaxPackets = 400
/// Give up on one picture after this long (slow server, huge GOP).
private let seekThumbDeadline: TimeInterval = 8
/// A keyframe further than this from the target is the wrong picture (the stream could not seek).
private let seekThumbMaxMissUs: Int64 = 180_000_000

final class SeekThumbnailSession: NSObject, SeekThumbnailNativeSession {
    private var formatContext: UnsafeMutablePointer<AVFormatContext>?
    private var codecContext: UnsafeMutablePointer<AVCodecContext>?
    private var scaler: UnsafeMutablePointer<SwsContext>?
    private var packet: UnsafeMutablePointer<AVPacket>?
    private var frame: UnsafeMutablePointer<AVFrame>?
    private let streamIndex: Int32
    private let timeBase: AVRational
    private let startTimeUs: Int64
    private let microseconds = AVRational(num: 1, den: 1_000_000)

    private init(
        formatContext: UnsafeMutablePointer<AVFormatContext>,
        codecContext: UnsafeMutablePointer<AVCodecContext>,
        streamIndex: Int32
    ) {
        self.formatContext = formatContext
        self.codecContext = codecContext
        self.streamIndex = streamIndex
        let stream = formatContext.pointee.streams[Int(streamIndex)]!
        self.timeBase = stream.pointee.time_base
        self.startTimeUs = formatContext.pointee.start_time != seekThumbNoTimestamp ? formatContext.pointee.start_time : 0
        self.packet = av_packet_alloc()
        self.frame = av_frame_alloc()
        self.scaler = sws_alloc_context()
        super.init()
    }

    static func open(url: String, headers: [String: String]) -> SeekThumbnailSession? {
        guard var context = avformat_alloc_context() else { return nil }
        // The interrupt flag lives in a box the callback can reach before the session exists.
        let gate = SeekThumbnailGate()
        gate.deadline = Date().addingTimeInterval(20)
        let gateRef = Unmanaged.passRetained(gate)
        context.pointee.interrupt_callback = AVIOInterruptCB(
            callback: { opaque in
                guard let opaque else { return 0 }
                let gate = Unmanaged<SeekThumbnailGate>.fromOpaque(opaque).takeUnretainedValue()
                return gate.shouldStop() ? 1 : 0
            },
            opaque: gateRef.toOpaque()
        )
        var options: OpaquePointer?
        let userAgent = headers.first { $0.key.caseInsensitiveCompare("User-Agent") == .orderedSame }?.value
        let headerText = headers
            .filter { $0.key.caseInsensitiveCompare("User-Agent") != .orderedSame }
            .map { "\($0.key): \($0.value)\r\n" }
            .joined()
        if !headerText.isEmpty { av_dict_set(&options, "headers", headerText, 0) }
        if let userAgent { av_dict_set(&options, "user_agent", userAgent, 0) }
        av_dict_set(&options, "rw_timeout", "15000000", 0)
        av_dict_set(&options, "reconnect", "1", 0)
        var contextPointer: UnsafeMutablePointer<AVFormatContext>? = context
        let opened = avformat_open_input(&contextPointer, url, nil, &options)
        av_dict_free(&options)
        guard opened >= 0, let opened = contextPointer else {
            gateRef.release()
            return nil
        }
        context = opened
        // Only probe a little: the stream's headers are enough to find the video track.
        context.pointee.probesize = 2_000_000
        context.pointee.max_analyze_duration = 2_000_000
        guard avformat_find_stream_info(context, nil) >= 0 else {
            closeInput(context, gateRef: gateRef)
            return nil
        }
        let index = av_find_best_stream(context, AVMEDIA_TYPE_VIDEO, -1, -1, nil, 0)
        guard index >= 0,
              let stream = context.pointee.streams[Int(index)],
              let parameters = stream.pointee.codecpar,
              let codec = avcodec_find_decoder(parameters.pointee.codec_id),
              let decoder = avcodec_alloc_context3(codec) else {
            closeInput(context, gateRef: gateRef)
            return nil
        }
        for other in 0..<Int(context.pointee.nb_streams) where other != Int(index) {
            context.pointee.streams[other]?.pointee.discard = AVDISCARD_ALL
        }
        guard avcodec_parameters_to_context(decoder, parameters) >= 0 else {
            var toFree: UnsafeMutablePointer<AVCodecContext>? = decoder
            avcodec_free_context(&toFree)
            closeInput(context, gateRef: gateRef)
            return nil
        }
        // Only keyframes are ever wanted: everything else is skipped without decoding.
        decoder.pointee.skip_frame = AVDISCARD_NONKEY
        decoder.pointee.skip_loop_filter = AVDISCARD_ALL
        decoder.pointee.thread_count = 2
        guard avcodec_open2(decoder, codec, nil) >= 0 else {
            var toFree: UnsafeMutablePointer<AVCodecContext>? = decoder
            avcodec_free_context(&toFree)
            closeInput(context, gateRef: gateRef)
            return nil
        }
        let session = SeekThumbnailSession(formatContext: context, codecContext: decoder, streamIndex: index)
        session.gate = gate
        session.gateRef = gateRef
        gate.deadline = .distantFuture
        return session
    }

    private var gate: SeekThumbnailGate?
    private var gateRef: Unmanaged<SeekThumbnailGate>?

    private static func closeInput(_ context: UnsafeMutablePointer<AVFormatContext>, gateRef: Unmanaged<SeekThumbnailGate>) {
        var pointer: UnsafeMutablePointer<AVFormatContext>? = context
        avformat_close_input(&pointer)
        gateRef.release()
    }

    func frameAt(positionMs: Int64, maxWidth: Int32) -> Data? {
        guard let context = formatContext, let decoder = codecContext, let packet, let frame, let gate else { return nil }
        if gate.cancelled { return nil }
        gate.deadline = Date().addingTimeInterval(seekThumbDeadline)
        defer { gate.deadline = .distantFuture }

        let targetUs = positionMs * 1_000
        let targetTs = av_rescale_q(targetUs + startTimeUs, microseconds, timeBase)
        guard avformat_seek_file(context, streamIndex, Int64.min, targetTs, targetTs, 0) >= 0
            || av_seek_frame(context, streamIndex, targetTs, AVSEEK_FLAG_BACKWARD) >= 0 else {
            return nil
        }
        avcodec_flush_buffers(decoder)

        var packets = 0
        var decoded = false
        while !decoded && packets < seekThumbMaxPackets && !gate.shouldStop() {
            let read = av_read_frame(context, packet)
            if read < 0 {
                // End of stream: drain what the decoder holds.
                avcodec_send_packet(decoder, nil)
                decoded = avcodec_receive_frame(decoder, frame) >= 0
                break
            }
            defer { av_packet_unref(packet) }
            guard packet.pointee.stream_index == streamIndex else { continue }
            packets += 1
            guard avcodec_send_packet(decoder, packet) >= 0 else { continue }
            if avcodec_receive_frame(decoder, frame) >= 0 { decoded = true }
        }
        guard decoded else { return nil }
        defer { av_frame_unref(frame) }

        let pts = frame.pointee.best_effort_timestamp != seekThumbNoTimestamp
            ? frame.pointee.best_effort_timestamp
            : frame.pointee.pts
        if pts != seekThumbNoTimestamp {
            let frameUs = av_rescale_q(pts, timeBase, microseconds) - startTimeUs
            if abs(frameUs - targetUs) > seekThumbMaxMissUs { return nil }
        }
        return encode(frame: frame, maxWidth: maxWidth)
    }

    private func encode(frame: UnsafeMutablePointer<AVFrame>, maxWidth: Int32) -> Data? {
        let sourceWidth = frame.pointee.width
        let sourceHeight = frame.pointee.height
        guard sourceWidth > 0, sourceHeight > 0, let scaler else { return nil }
        var aspect = Double(sourceWidth) / Double(sourceHeight)
        let sar = frame.pointee.sample_aspect_ratio
        if sar.num > 0 && sar.den > 0 { aspect *= Double(sar.num) / Double(sar.den) }
        let width = min(maxWidth, sourceWidth) & ~1
        let height = max(2, Int32((Double(width) / aspect).rounded())) & ~1
        guard width > 0 else { return nil }

        var outputFrame = av_frame_alloc()
        defer { av_frame_free(&outputFrame) }
        guard let output = outputFrame else { return nil }
        output.pointee.width = width
        output.pointee.height = height
        output.pointee.format = AV_PIX_FMT_RGBA.rawValue
        guard av_frame_get_buffer(output, 0) >= 0,
              sws_scale_frame(scaler, output, frame) >= 0,
              let pixels = output.pointee.data.0 else {
            return nil
        }
        let bytesPerRow = Int(output.pointee.linesize.0)
        let data = Data(bytes: pixels, count: bytesPerRow * Int(height))
        guard let provider = CGDataProvider(data: data as CFData),
              let image = CGImage(
                width: Int(width),
                height: Int(height),
                bitsPerComponent: 8,
                bitsPerPixel: 32,
                bytesPerRow: bytesPerRow,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
                provider: provider,
                decode: nil,
                shouldInterpolate: true,
                intent: .defaultIntent
              ) else {
            return nil
        }
        return UIImage(cgImage: image).jpegData(compressionQuality: 0.72)
    }

    func cancel() {
        gate?.cancelled = true
    }

    func close() {
        gate?.cancelled = true
        if scaler != nil { sws_free_context(&scaler) }
        if packet != nil { av_packet_free(&packet) }
        if frame != nil { av_frame_free(&frame) }
        if codecContext != nil { avcodec_free_context(&codecContext) }
        if formatContext != nil { avformat_close_input(&formatContext) }
        gateRef?.release()
        gateRef = nil
    }
}

/// The flag FFmpeg's interrupt callback reads: cancelled by the app, or past the current deadline.
private final class SeekThumbnailGate {
    private let lock = NSLock()
    private var _cancelled = false
    private var _deadline = Date.distantFuture

    var cancelled: Bool {
        get { lock.lock(); defer { lock.unlock() }; return _cancelled }
        set { lock.lock(); _cancelled = newValue; lock.unlock() }
    }

    var deadline: Date {
        get { lock.lock(); defer { lock.unlock() }; return _deadline }
        set { lock.lock(); _deadline = newValue; lock.unlock() }
    }

    func shouldStop() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return _cancelled || Date() > _deadline
    }
}
