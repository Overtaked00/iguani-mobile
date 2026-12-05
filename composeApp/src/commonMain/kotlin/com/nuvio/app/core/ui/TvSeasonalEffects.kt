package com.nuvio.app.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.time.Clock

/**
 * iGuani: the TV app's seasonal theme (com.nuvio.tv.iguani.IguaniThemeEffects), "Auto" mode:
 * Winter snow Dec 1-25, New Year's fireworks Dec 26 - Jan 2, nothing the rest of the year.
 */
internal enum class TvSeason { None, Winter, NewYear }

internal fun tvSeasonFor(epochMs: Long): TvSeason {
    val (month, day) = civilMonthDay(epochMs)
    val md = month * 100 + day
    return when {
        md >= 1226 || md <= 102 -> TvSeason.NewYear
        md >= 1201 -> TvSeason.Winter
        else -> TvSeason.None
    }
}

/** Month (1-12) and day of the UTC date of [epochMs] (Howard Hinnant's civil_from_days). */
private fun civilMonthDay(epochMs: Long): Pair<Int, Int> {
    val z = epochMs.floorDiv(86_400_000L) + 719_468L
    val era = z.floorDiv(146_097L)
    val doe = z - era * 146_097L
    val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val month = (if (mp < 10) mp + 3 else mp - 9).toInt()
    return month to day
}

private class Flake(var x: Float, var y: Float, val r: Float, val vy: Float, val vx: Float, val w: Float)
private class Spark(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, val color: Color)

/**
 * Snow / fireworks over Home, like the TV. Starts [startDelayMs] after [ready] (the TV waits for
 * Home's rows so it never snows on loading tiles), fades in over 1.5 s, and only animates while
 * [active]. Draw-only: the frame clock invalidates the Canvas, never recomposition.
 */
@Composable
internal fun TvSeasonalEffects(
    ready: Boolean,
    active: Boolean,
    modifier: Modifier = Modifier,
    startDelayMs: Long = 2_500L,
) {
    val season = remember { tvSeasonFor(Clock.System.now().toEpochMilliseconds()) }
    if (season == TvSeason.None) return

    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(ready) {
        if (ready && !settled) {
            delay(startDelayMs)
            settled = true
        }
    }
    if (!settled) return

    var frameNanos by remember { mutableLongStateOf(0L) }
    var fireworksDone by remember { mutableStateOf(false) }
    val flakes = remember { mutableListOf<Flake>() }
    val sparks = remember { mutableListOf<Spark>() }
    val rnd = remember { Random(Clock.System.now().toEpochMilliseconds()) }
    val state = remember { FrameState() }

    LaunchedEffect(active, season) {
        if (!active) return@LaunchedEffect
        state.last = 0L
        while (season == TvSeason.Winter || !fireworksDone) {
            withFrameNanos { frameNanos = it }
        }
    }

    Canvas(modifier) {
        val now = frameNanos
        if (now == 0L) return@Canvas
        if (state.start == 0L) state.start = now
        // Seconds since the last drawn frame, so 60 Hz and 120 Hz screens fall at the same speed.
        val dt = if (state.last == 0L) 0f else ((now - state.last) / 1e9f).coerceIn(0f, 0.05f)
        state.last = now
        val t = (now - state.start) / 1e9f
        val w = size.width
        val h = size.height
        val unit = 1.dp.toPx() * TvLook.Scale
        when (season) {
            TvSeason.Winter -> {
                if (flakes.isEmpty()) {
                    // 110 flakes on the TV's 960x540 dp screen; keep the same density here.
                    val area = (w / unit) * (h / unit) / (960f * 540f)
                    val count = (110 * area).toInt().coerceIn(60, 180)
                    repeat(count) {
                        flakes += Flake(
                            x = rnd.nextFloat() * w,
                            y = rnd.nextFloat() * 2 * h - h,
                            r = (0.75f + rnd.nextFloat() * 2f) * unit,
                            vy = (0.6f + rnd.nextFloat() * 1.4f),
                            vx = (-0.4f + rnd.nextFloat() * 0.8f),
                            w = rnd.nextFloat() * 6f,
                        )
                    }
                }
                val fade = (t / 1.5f).coerceIn(0f, 1f)
                val color = Color.White.copy(alpha = 0.85f * fade)
                // TV: 1.6 px per 60 Hz frame at density 2 -> 48 dp/s per unit of vy.
                val fall = 48f * unit * dt
                flakes.forEach { f ->
                    f.y += f.vy * fall
                    f.x += f.vx * 30f * unit * dt + sin(t + f.w * 50f / 60f) * 12f * unit * dt
                    if (f.y > h + 6f) {
                        f.y = -6f
                        f.x = rnd.nextFloat() * w
                    }
                    drawCircle(color, f.r, Offset(f.x, f.y))
                }
            }

            TvSeason.NewYear -> {
                val palette = listOf(Color(0xFFFFD76A), Color(0xFFFFF3C4), Color(0xFFFF9DF5), Color(0xFF8AE9FF))
                val steps = dt * 60f
                if (t < 6f && rnd.nextFloat() < 0.06f * steps) {
                    val cx = w * (0.15f + rnd.nextFloat() * 0.7f)
                    val cy = h * (0.12f + rnd.nextFloat() * 0.35f)
                    val c = palette[rnd.nextInt(palette.size)]
                    repeat(60) { i ->
                        val a = (i / 60f) * 2 * PI.toFloat()
                        val sp = (2.5f + rnd.nextFloat() * 3.5f) * unit / 2f
                        sparks += Spark(cx, cy, cos(a) * sp, sin(a) * sp, 1f, c)
                    }
                }
                val it = sparks.iterator()
                while (it.hasNext()) {
                    val s = it.next()
                    s.x += s.vx * steps
                    s.y += s.vy * steps
                    s.vy += 0.025f * unit * steps
                    s.vx *= 1f - 0.015f * steps
                    s.life -= 0.012f * steps
                    if (s.life <= 0f) it.remove() else drawCircle(s.color.copy(alpha = s.life), 1.3f * unit, Offset(s.x, s.y))
                }
                if (t >= 6f && sparks.isEmpty()) fireworksDone = true
            }

            TvSeason.None -> Unit
        }
    }
}

private class FrameState {
    var start = 0L
    var last = 0L
}
