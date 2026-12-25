package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** [AutoPilot] beyond the cases in ZoomMathTest, and the two app lists. */
class AutoPilotTest {
    private val zoom = ZoomSpec(1.3f, 1.3f)

    /** A film that has been playing for a long time, nothing pressed: the zoom is on. */
    private val playing = Situation(
        nowMs = 100_000, enabled = true, panelOpen = false, comparing = false, watching = true,
        watchingSinceMs = 0, lastKeyMs = 0, peek = true, peekMs = 5_000, settleMs = 1_200, wanted = zoom,
    )

    private val on = Decision.Zoom(zoom)

    // recheckIn

    @Test
    fun recheckWhileTheVideoSettles() {
        val justStarted = playing.copy(watchingSinceMs = 99_500)
        assertEquals(Decision.Rest, AutoPilot.decide(justStarted))
        assertEquals(720L, AutoPilot.recheckIn(justStarted))
        // The same with the peek switched off, and with a button pressed long ago.
        assertEquals(720L, AutoPilot.recheckIn(justStarted.copy(peek = false)))
        assertEquals(720L, AutoPilot.recheckIn(justStarted.copy(lastKeyMs = 10_000)))
    }

    @Test
    fun recheckWaitsForTheLaterOfTheTwoClocks() {
        // 700 ms of settling left, 3 s of peek left.
        assertEquals(3_020L, AutoPilot.recheckIn(playing.copy(watchingSinceMs = 99_500, lastKeyMs = 98_000)))
        // 700 ms of settling left, 300 ms of peek left.
        assertEquals(720L, AutoPilot.recheckIn(playing.copy(watchingSinceMs = 99_500, lastKeyMs = 95_300)))
    }

    @Test
    fun recheckIsNotNeededWhenOnlyAnEventCanChangeTheAnswer() {
        val busy = playing.copy(watchingSinceMs = 99_500, lastKeyMs = 99_900)
        assertEquals(4_920L, AutoPilot.recheckIn(busy))
        assertEquals(-1L, AutoPilot.recheckIn(busy.copy(enabled = false)))
        assertEquals(-1L, AutoPilot.recheckIn(busy.copy(wanted = ZoomSpec.IDENTITY)))
        assertEquals(-1L, AutoPilot.recheckIn(busy.copy(panelOpen = true)))
        assertEquals(-1L, AutoPilot.recheckIn(busy.copy(panelOpen = true, comparing = true)))
        assertEquals(-1L, AutoPilot.recheckIn(busy.copy(watching = false)))
        // The zoom is on and stays on.
        assertEquals(-1L, AutoPilot.recheckIn(playing))
        assertEquals(-1L, AutoPilot.recheckIn(playing.copy(lastKeyMs = 99_000, peek = false)))
        assertEquals(-1L, AutoPilot.recheckIn(playing.copy(lastKeyMs = 10_000)))
    }

    @Test
    fun settleEndsExactlyOnTime() {
        val lastMoment = playing.copy(watchingSinceMs = 100_000 - 1_199)
        assertEquals(Decision.Rest, AutoPilot.decide(lastMoment))
        assertEquals(21L, AutoPilot.recheckIn(lastMoment))
        val done = playing.copy(watchingSinceMs = 100_000 - 1_200)
        assertEquals(on, AutoPilot.decide(done))
        assertEquals(-1L, AutoPilot.recheckIn(done))
    }

    @Test
    fun peekEndsExactlyOnTime() {
        val lastMoment = playing.copy(lastKeyMs = 100_000 - 4_999)
        assertEquals(Decision.Rest, AutoPilot.decide(lastMoment))
        assertEquals(21L, AutoPilot.recheckIn(lastMoment))
        val done = playing.copy(lastKeyMs = 100_000 - 5_000)
        assertEquals(on, AutoPilot.decide(done))
        assertEquals(-1L, AutoPilot.recheckIn(done))
    }

    @Test
    fun noButtonYetMeansNoPeek() {
        // Right after start-up the clock itself is smaller than the peek time.
        val early = playing.copy(nowMs = 3_000, watchingSinceMs = 0, lastKeyMs = 0)
        assertEquals(on, AutoPilot.decide(early))
        assertEquals(-1L, AutoPilot.recheckIn(early))
    }

    @Test
    fun aSettleOrPeekTimeOfZeroNeverWaits() {
        val instant = playing.copy(watchingSinceMs = 100_000, lastKeyMs = 100_000, peekMs = 0, settleMs = 0)
        assertEquals(on, AutoPilot.decide(instant))
        assertEquals(-1L, AutoPilot.recheckIn(instant))
    }

    @Test
    fun recheckIsWhenTheAnswerChangesAndNotBefore() {
        val random = Random(8)
        repeat(2_000) {
            val now = 10_000L + random.nextInt(1_000_000)
            val s = Situation(
                nowMs = now,
                enabled = random.nextInt(8) != 0,
                panelOpen = random.nextInt(8) == 0,
                comparing = random.nextBoolean(),
                watching = random.nextInt(8) != 0,
                watchingSinceMs = now - random.nextInt(3_000),
                lastKeyMs = if (random.nextInt(4) == 0) 0L else now - random.nextInt(8_000),
                peek = random.nextBoolean(),
                peekMs = listOf(0L, 1_000L, 5_000L)[random.nextInt(3)],
                settleMs = listOf(0L, 500L, 1_200L)[random.nextInt(3)],
                wanted = if (random.nextInt(8) == 0) ZoomSpec.IDENTITY else zoom,
            )
            val wait = AutoPilot.recheckIn(s)
            if (wait > 0) {
                assertEquals("$s", Decision.Rest, AutoPilot.decide(s))
                // One millisecond before the wait is over nothing has changed; the wait itself adds 20 to be safe.
                assertEquals("$s", Decision.Rest, AutoPilot.decide(s.copy(nowMs = now + wait - 21)))
                assertEquals("$s", on, AutoPilot.decide(s.copy(nowMs = now + wait - 20)))
                assertEquals("$s", on, AutoPilot.decide(s.copy(nowMs = now + wait)))
                assertEquals("$s", -1L, AutoPilot.recheckIn(s.copy(nowMs = now + wait)))
            } else {
                assertEquals("$s", -1L, wait)
                val answer = AutoPilot.decide(s)
                for (later in listOf(1L, 500L, 5_000L, 3_600_000L)) {
                    assertEquals("$s", answer, AutoPilot.decide(s.copy(nowMs = now + later)))
                }
            }
        }
    }

    // decide

    @Test
    fun comparingOnlyCountsWhileThePanelIsOpen() {
        assertEquals(on, AutoPilot.decide(playing.copy(comparing = true)))
        assertEquals(Decision.Rest, AutoPilot.decide(playing.copy(panelOpen = true, comparing = true)))
    }

    @Test
    fun thePanelShowsTheChosenZoomAtOnce() {
        // No waiting for the video to settle or for the buttons to rest: the viewer is choosing.
        val choosing = playing.copy(panelOpen = true, watchingSinceMs = 99_900, lastKeyMs = 99_950)
        assertEquals(on, AutoPilot.decide(choosing))
        assertEquals(on, AutoPilot.decide(choosing.copy(watching = false)))
    }

    @Test
    fun nothingToZoomMeansRestEverywhere() {
        for (none in listOf(ZoomSpec.IDENTITY, ZoomSpec(1.0004f, 1.0004f), ZoomSpec(1f, 1f, 0.3f, 0.7f))) {
            assertEquals(Decision.Rest, AutoPilot.decide(playing.copy(wanted = none)))
            assertEquals(Decision.Rest, AutoPilot.decide(playing.copy(wanted = none, panelOpen = true)))
        }
    }

    @Test
    fun theMasterSwitchWinsOverEverything() {
        assertEquals(Decision.Rest, AutoPilot.decide(playing.copy(enabled = false)))
        assertEquals(Decision.Rest, AutoPilot.decide(playing.copy(enabled = false, panelOpen = true)))
    }

    @Test
    fun aStretchIsPassedOnAsItIs() {
        val stretch = ZoomSpec(1f, 1.344f, 0.5f, 0.55f)
        assertEquals(Decision.Zoom(stretch), AutoPilot.decide(playing.copy(wanted = stretch)))
        assertEquals(stretch, (AutoPilot.decide(playing.copy(wanted = stretch)) as Decision.Zoom).zoom)
        assertEquals("Rest", Decision.Rest.toString())
    }

    // VideoApps

    @Test
    fun knownVideoApps() {
        assertTrue(VideoApps.isKnown("com.netflix.ninja"))
        assertTrue(VideoApps.isKnown("com.google.android.youtube.tv"))
        assertTrue("the app's own test film counts", VideoApps.isKnown("com.isa.framextv"))
        assertFalse(VideoApps.isKnown("com.example.notes"))
        assertFalse(VideoApps.isKnown("COM.NETFLIX.NINJA"))
        assertFalse(VideoApps.isKnown(""))
        assertFalse(VideoApps.isKnown(null))
    }

    @Test
    fun screensThatAreNeverZoomed() {
        assertTrue(VideoApps.isNever("com.android.systemui"))
        assertTrue(VideoApps.isNever("com.google.android.tvlauncher"))
        assertTrue("no app in front: nothing to zoom", VideoApps.isNever(null))
        assertFalse(VideoApps.isNever("com.netflix.ninja"))
        assertFalse(VideoApps.isNever("com.example.notes"))
    }

    @Test
    fun noAppIsOnBothLists() {
        assertTrue(VideoApps.KNOWN.intersect(VideoApps.NEVER).isEmpty())
        for (name in VideoApps.KNOWN + VideoApps.NEVER) {
            assertTrue("\"$name\" is not a package name", Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+").matches(name))
        }
    }
}
