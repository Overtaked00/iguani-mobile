package com.nuvio.app.features.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * iGuani: seek thumbnails like the TV (nuvio-arc SeekThumbnailPane + core/player/thumbnail). While the
 * seek bar is dragged, a picture of the target time shows above the bar. The platform decodes the
 * nearest keyframe from a second, independent connection to the stream (iOS: FFmpeg from MPVKit), so
 * playback is never touched. On by default, like the TV.
 */
internal data class SeekThumbnailSource(
    val url: String,
    val headers: Map<String, String>,
)

/** Set by the player around its controls; null = no thumbnails (e.g. local files the platform can't open). */
internal val LocalSeekThumbnailSource = staticCompositionLocalOf<SeekThumbnailSource?> { null }

/** One open connection to a stream that can decode a small picture at any time. Not thread-safe. */
internal interface SeekThumbnailDecoder {
    /** Blocking: a picture at (the keyframe at or before) [positionMs], or null. */
    fun frameAt(positionMs: Long, maxWidthPx: Int): ImageBitmap?

    /** Non-blocking: makes a running [frameAt] give up as soon as possible. */
    fun cancel()

    /** Blocking: frees the connection. Call only when no [frameAt] runs. */
    fun close()
}

/** Blocking (opens a network connection); null when this platform or stream has no thumbnails. */
internal expect fun openSeekThumbnailDecoder(source: SeekThumbnailSource): SeekThumbnailDecoder?

/** Pictures are taken on this grid (the TV's strip spacing); a drag inside one cell reuses the picture. */
private const val SeekThumbnailStepMs = 10_000L
private const val SeekThumbnailCacheSize = 90
private const val SeekThumbnailWidthPx = 384

/**
 * Keeps one decoder per stream, serialises calls on a background thread, caches pictures by grid
 * cell, and always works on the newest drag position only (older requests are dropped).
 */
internal class SeekThumbnailLoader(private val source: SeekThumbnailSource) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private var decoder: SeekThumbnailDecoder? = null
    private var openFailed = false
    private var released = false
    private val cache = LinkedHashMap<Long, ImageBitmap>()

    fun cellOf(positionMs: Long): Long = (positionMs / SeekThumbnailStepMs) * SeekThumbnailStepMs

    fun cached(cellMs: Long): ImageBitmap? = cache[cellMs]

    suspend fun load(cellMs: Long): ImageBitmap? {
        cache[cellMs]?.let { return it }
        val image = withContext(Dispatchers.Default) {
            mutex.withLock {
                if (released || openFailed) return@withLock null
                val active = decoder ?: openSeekThumbnailDecoder(source).also {
                    decoder = it
                    if (it == null) openFailed = true
                } ?: return@withLock null
                // Aim a little into the cell so the keyframe found lies inside it more often.
                active.frameAt(cellMs + SeekThumbnailStepMs / 2, SeekThumbnailWidthPx)
            }
        } ?: return null
        cache[cellMs] = image
        while (cache.size > SeekThumbnailCacheSize) cache.remove(cache.keys.first())
        return image
    }

    fun release() {
        released = true
        decoder?.cancel()
        scope.launch {
            mutex.withLock {
                decoder?.close()
                decoder = null
            }
        }
        cache.clear()
    }
}

@Composable
internal fun rememberSeekThumbnailLoader(): SeekThumbnailLoader? {
    val source = LocalSeekThumbnailSource.current ?: return null
    val loader = remember(source) { SeekThumbnailLoader(source) }
    DisposableEffect(loader) { onDispose { loader.release() } }
    return loader
}

/**
 * The picture above the seek bar while it is dragged. Takes no layout space: it is drawn
 * [gapDp] above the bar, centred on the drag position and kept inside the bar's width.
 */
@Composable
internal fun SeekThumbnailPreview(
    loader: SeekThumbnailLoader?,
    scrubPositionMs: Long?,
    durationMs: Long,
    modifier: Modifier = Modifier,
) {
    if (loader == null || durationMs <= 0L) return
    var image by remember(loader) { mutableStateOf<ImageBitmap?>(null) }
    var lastPosition by remember { mutableStateOf(0L) }
    if (scrubPositionMs != null) lastPosition = scrubPositionMs
    val latestPosition by rememberUpdatedState(scrubPositionMs)
    LaunchedEffect(loader) {
        snapshotFlow { latestPosition?.let(loader::cellOf) }
            .distinctUntilChanged()
            .collectLatest { cell ->
                if (cell == null) return@collectLatest
                loader.cached(cell)?.let { image = it; return@collectLatest }
                delay(60) // a fast drag passes many cells; decode where the finger rests
                loader.load(cell)?.let { image = it }
            }
    }
    val fraction = (lastPosition.toFloat() / durationMs).coerceIn(0f, 1f)
    val visible = scrubPositionMs != null && image != null
    Box(
        modifier = modifier.layout { measurable, constraints ->
            val barWidth = constraints.maxWidth
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Int.MAX_VALUE))
            layout(barWidth, 0) {
                val x = (barWidth * fraction - placeable.width / 2f).roundToInt()
                    .coerceIn(0, (barWidth - placeable.width).coerceAtLeast(0))
                placeable.place(x, -placeable.height - 6.dp.roundToPx())
            }
        },
    ) {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            val bitmap = image ?: return@AnimatedVisibility
            val shape = RoundedCornerShape(10.dp)
            // Like the TV's single-frame pane: the time above, the frame (about a fifth of the screen high) below.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = formatSeekThumbnailTime(lastPosition),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.85f))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .height(144.dp)
                        .aspectRatio((bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)).coerceIn(1.2f, 2.4f))
                        .clip(shape)
                        .background(Color.Black)
                        .border(2.dp, Color.White.copy(alpha = 0.9f), shape),
                )
            }
        }
    }
}

private fun formatSeekThumbnailTime(positionMs: Long): String {
    val totalSeconds = (positionMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    fun two(value: Long) = value.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${two(minutes)}:${two(seconds)}" else "$minutes:${two(seconds)}"
}
