package com.isa.framextv.service

import com.isa.framextv.core.EdgeFinder
import com.isa.framextv.core.PictureRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceMovesTest {

    private val small = PictureRect(0f, 0.13f, 1f, 0.87f)
    private val moves = SurfaceMoves()

    private fun follow(rect: PictureRect?) = moves.follow(rect, tunneled = false)
    private fun isDue(rect: PictureRect?, nowMs: Long) = moves.isDue(rect, tunneled = false, nowMs = nowMs)

    @Test
    fun aVideoInAnotherPlaceIsMeasuredAnewOnce() {
        follow(small)
        assertFalse(isDue(small, 1_000))
        assertTrue(isDue(PictureRect.FULL, 2_000))
        assertFalse(isDue(PictureRect.FULL, 3_200))
        assertFalse("a hair's breadth", isDue(PictureRect(0f, 0.002f, 1f, 0.998f), 60_000))
    }

    @Test
    fun aTunneledVideoInTheSamePlaceIsAnotherOne() {
        follow(PictureRect.FULL)
        assertTrue(moves.isDue(PictureRect.FULL, tunneled = true, nowMs = 1_000))
        assertFalse(moves.isDue(PictureRect.FULL, tunneled = true, nowMs = 60_000))
    }

    @Test
    fun aPlaceThatIsNotKnownForAMomentIsNoMove() {
        follow(PictureRect.FULL)
        for (i in 1..50) assertFalse(isDue(if (i % 2 == 0) PictureRect.FULL else null, i * 1_200L))
        follow(null)
        assertFalse(isDue(PictureRect.FULL, 100_000))
    }

    @Test
    fun aVideoThatGoesBackAndForthIsMeasuredLessAndLessOften() {
        follow(PictureRect.FULL)
        val at = (1L..500L).map { it * 1_200 }.filter { isDue(if (it / 1_200 % 2 == 0L) PictureRect.FULL else small, it) }
        assertTrue("in ten minutes: $at", at.size in 6..11)
        val gaps = at.zipWithNext { a, b -> b - a }
        assertEquals("never sooner than before", gaps.take(5).sorted(), gaps.take(5))
        moves.reset()
        follow(small)
        assertTrue("another film is measured at once", isDue(PictureRect.FULL, 600_001))
    }

    @Test
    fun aMoveThatComesTooSoonIsNotForgotten() {
        follow(PictureRect.FULL)
        assertTrue(isDue(small, 1_000))
        assertFalse(isDue(PictureRect.FULL, 2_200))
        assertTrue(isDue(PictureRect.FULL, 1_000 + SurfaceMoves.PAUSE_MS))
    }

    @Test
    fun measuringIsNeverHeldUpByAVideoThatWobbles() {
        // The way the controller does it: each move throws the answer away, but not one that is still being looked for.
        val finder = EdgeFinder()
        var known = 0
        for (step in 1..500) {
            val now = step * 1_200L
            val rect = if (step % 2 == 0) PictureRect.FULL else small
            if (finder.found == null) follow(rect) else if (isDue(rect, now)) finder.doubt()
            var spots = finder.begin(now, zoomed = false)
            while (spots != null) spots = finder.offer(spots.map { 90 }, now)
            if (finder.found != null) known++
        }
        assertEquals(500, known)
    }

    @Test
    fun theFilmAfterManyTrailersIsNotPutOff() {
        follow(PictureRect.FULL)
        var now = 0L
        for (i in 1..6) {
            now += 100_000
            assertTrue(isDue(if (i % 2 == 0) PictureRect.FULL else small, now))
        }
        assertFalse(isDue(small, now + 10_000))
        moves.playbackStarted()
        assertTrue("another film may be on", isDue(small, now + 11_200))
        assertFalse("its place is known", isDue(small, now + 60_000))
    }
}
