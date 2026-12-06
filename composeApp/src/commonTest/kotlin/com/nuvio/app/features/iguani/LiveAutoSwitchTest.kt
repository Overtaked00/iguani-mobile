package com.nuvio.app.features.iguani

import com.nuvio.app.features.iguani.livetv.LiveAutoSwitch
import com.nuvio.app.features.iguani.livetv.LiveStallWatchdog
import com.nuvio.app.features.iguani.livetv.pickNextLiveLink
import com.nuvio.app.features.streams.StreamItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Live TV auto-switch watchdog and link pick (the TV's LiveStallGuard thresholds). */
class LiveAutoSwitchTest {
    private fun playing(w: LiveStallWatchdog, at: Long, pos: Long = at) =
        w.onSnapshot(isLoading = false, isPlaying = true, wantsPlay = true, positionMs = pos, nowMs = at)

    private fun buffering(w: LiveStallWatchdog, at: Long) =
        w.onSnapshot(isLoading = true, isPlaying = false, wantsPlay = true, positionMs = 0, nowMs = at)

    @Test
    fun threeRebuffersWithin90sSwitch() {
        val w = LiveStallWatchdog().apply { track("sports:ch:espn", "u1") }
        assertNull(playing(w, 0))
        assertNull(buffering(w, 1_000)); assertNull(playing(w, 2_000))
        assertNull(buffering(w, 30_000)); assertNull(playing(w, 31_000))
        assertEquals("3 rebuffers in 90 s", buffering(w, 60_000))
    }

    @Test
    fun rebuffersOutside90sDoNot() {
        val w = LiveStallWatchdog().apply { track("sports:ch:espn", "u1") }
        playing(w, 0)
        buffering(w, 1_000); playing(w, 2_000)
        buffering(w, 50_000); playing(w, 51_000)
        assertNull(buffering(w, 95_000))
    }

    @Test
    fun oneStallOver8sSwitches() {
        val w = LiveStallWatchdog().apply { track("sports:ch:espn", "u1") }
        playing(w, 0)
        assertNull(buffering(w, 10_000))
        assertNull(buffering(w, 17_900))
        assertEquals("stalled over 8 s", buffering(w, 18_000))
        assertNull(buffering(w, 30_000)) // once per stall
    }

    @Test
    fun bufferingBeforeFirstPlayOrWhilePausedIsNotAStall() {
        val w = LiveStallWatchdog().apply { track("sports:ch:espn", "u1") }
        assertNull(buffering(w, 0))
        assertNull(buffering(w, 20_000))
        playing(w, 21_000)
        assertNull(w.onSnapshot(isLoading = true, isPlaying = false, wantsPlay = false, positionMs = 0, nowMs = 22_000))
        assertNull(w.onSnapshot(isLoading = true, isPlaying = false, wantsPlay = false, positionMs = 0, nowMs = 40_000))
    }

    @Test
    fun frozenClockSwitches() {
        val w = LiveStallWatchdog().apply { track("sports:ch:espn", "u1") }
        playing(w, 0, pos = 100)
        assertNull(playing(w, 5_000, pos = 100))
        assertEquals("frozen over 8 s", playing(w, 8_000, pos = 100))
    }

    @Test
    fun budgetsAreFourPerTune() {
        val w = LiveStallWatchdog().apply { track("sports:ch:espn", "u1") }
        repeat(LiveAutoSwitch.MAX_STALL_SWITCHES) { assertTrue(w.takeStallSwitch()) }
        assertFalse(w.takeStallSwitch())
        repeat(LiveAutoSwitch.MAX_ERROR_SWITCHES) { assertTrue(w.takeErrorSwitch()) }
        assertFalse(w.takeErrorSwitch())
        w.track("sports:ch:espn", "u2") // another link, same tune: budget stays used
        assertFalse(w.takeStallSwitch())
        w.track("sports:ch:tnt", "u3") // a new channel: fresh budget
        assertTrue(w.takeStallSwitch())
        assertTrue(w.takeErrorSwitch())
    }

    private fun link(url: String, name: String = "Link") =
        StreamItem(name = name, url = url, addonName = "t", addonId = "t")

    @Test
    fun pickSkipsCurrentDeadAndManualLinksAndStopsWhenNoneLeft() {
        val links = listOf(
            link("https://a/1.m3u8"),
            link("https://a/2.m3u8", name = "Channel feed · may show another event"),
            link("https://a/3.m3u8"),
            link("https://a/4.m3u8"),
        )
        assertEquals(2, pickNextLiveLink("sports:test-pick", links, "https://a/1.m3u8", dead = emptySet()))
        assertEquals(3, pickNextLiveLink("sports:test-pick", links, "https://a/1.m3u8", dead = setOf("https://a/3.m3u8")))
        assertNull(pickNextLiveLink("sports:test-pick", links, "https://a/1.m3u8", dead = setOf("https://a/3.m3u8", "https://a/4.m3u8")))
        assertNull(pickNextLiveLink("sports:test-pick", listOf(links[0]), "https://a/1.m3u8", dead = emptySet()))
    }
}
