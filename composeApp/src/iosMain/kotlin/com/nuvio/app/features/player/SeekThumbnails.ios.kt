package com.nuvio.app.features.player

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.posix.memcpy

/** One FFmpeg connection to a stream (Swift: SeekThumbnailNativeBridge.swift). */
interface SeekThumbnailNativeSession {
    /** JPEG of the keyframe at or before [positionMs], at most [maxWidth] px wide; null on failure. */
    fun frameAt(positionMs: Long, maxWidth: Int): NSData?
    fun cancel()
    fun close()
}

interface SeekThumbnailNativeBridge {
    fun openSession(url: String, headers: Map<String, String>): SeekThumbnailNativeSession?
}

object SeekThumbnailNativeRegistry {
    @kotlin.concurrent.Volatile
    internal var bridge: SeekThumbnailNativeBridge? = null
        private set

    fun register(bridge: SeekThumbnailNativeBridge) {
        this.bridge = bridge
    }
}

private val thumbnailSchemes = listOf("http://", "https://")

internal actual fun openSeekThumbnailDecoder(source: SeekThumbnailSource): SeekThumbnailDecoder? {
    if (thumbnailSchemes.none { source.url.startsWith(it, ignoreCase = true) }) return null
    val bridge = SeekThumbnailNativeRegistry.bridge ?: return null
    val session = bridge.openSession(source.url, source.headers) ?: return null
    return IosSeekThumbnailDecoder(session)
}

private class IosSeekThumbnailDecoder(private val session: SeekThumbnailNativeSession) : SeekThumbnailDecoder {
    override fun frameAt(positionMs: Long, maxWidthPx: Int): ImageBitmap? {
        val data = session.frameAt(positionMs, maxWidthPx) ?: return null
        val bytes = data.toByteArray()
        if (bytes.isEmpty()) return null
        return runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
    }

    override fun cancel() = session.cancel()

    override fun close() = session.close()
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    val result = ByteArray(size)
    result.usePinned { pinned -> memcpy(pinned.addressOf(0), bytes, length) }
    return result
}
