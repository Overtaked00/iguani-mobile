package com.nuvio.app.core.ui

import coil3.Image
import coil3.toBitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.math.max
import kotlin.math.min

internal actual fun sampleBackdropPixels(image: Image, targetWidth: Int): SampledPixels? {
    val source = image.toBitmap()
    val width = source.width
    val height = source.height
    if (width <= 0 || height <= 0) return null
    val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
    val bytes = source.readPixels(info, width * 4) ?: return null
    return downsampleRgbaBytes(bytes, width, height, targetWidth)
}

/**
 * Same area-average as [downsampleArgb], read straight from the RGBA bytes. The hero backdrop
 * is ~1.5 M pixels on a phone; building a full ARGB IntArray first doubled the memory churn
 * (~6 MB per hero image) and the per-pixel work, which is slow in a debug Kotlin/Native build
 * and keeps the hero image hidden (revealAlpha) until it finishes.
 */
private fun downsampleRgbaBytes(bytes: ByteArray, srcWidth: Int, srcHeight: Int, targetWidth: Int): SampledPixels {
    val width = min(targetWidth, srcWidth).coerceAtLeast(1)
    val height = max(1, (srcHeight.toLong() * width / srcWidth).toInt())
    val out = IntArray(width * height)
    for (ty in 0 until height) {
        val y0 = (ty.toLong() * srcHeight / height).toInt()
        val y1 = max(y0 + 1, ((ty + 1).toLong() * srcHeight / height).toInt())
        for (tx in 0 until width) {
            val x0 = (tx.toLong() * srcWidth / width).toInt()
            val x1 = max(x0 + 1, ((tx + 1).toLong() * srcWidth / width).toInt())
            var r = 0L
            var g = 0L
            var b = 0L
            for (y in y0 until y1) {
                var offset = (y * srcWidth + x0) * 4
                for (x in x0 until x1) {
                    r += bytes[offset].toInt() and 0xFF
                    g += bytes[offset + 1].toInt() and 0xFF
                    b += bytes[offset + 2].toInt() and 0xFF
                    offset += 4
                }
            }
            val n = (y1 - y0).toLong() * (x1 - x0)
            out[ty * width + tx] = (0xFF shl 24) or
                ((r / n).toInt() shl 16) or
                ((g / n).toInt() shl 8) or
                (b / n).toInt()
        }
    }
    return SampledPixels(out, width, height)
}
