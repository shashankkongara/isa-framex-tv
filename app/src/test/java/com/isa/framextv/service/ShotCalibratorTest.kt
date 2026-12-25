package com.isa.framextv.service

import com.isa.framextv.core.FrameReading
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.ZoomMath
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.core.ZoomSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotCalibratorTest {
    private val frame = 16f / 9f
    private val scope = PictureRect.forAspect(2.39f, frame)
    private val zoom = ZoomMath.zoomFor(scope, ZoomPrefs(), uniformOnly = false)

    private fun seen(rect: PictureRect?, dark: Boolean = false) = FrameReading(rect, 0.9f, dark)

    @Test
    fun theSameBarsMeanScreenshotsStayWhole() {
        assertEquals(ShotCalibrator.Verdict.WHOLE, ShotCalibrator.judge(scope, zoom, seen(scope)))
    }

    @Test
    fun barsGoneMeanScreenshotsShowTheZoom() {
        assertEquals(ShotCalibrator.Verdict.ZOOMED, ShotCalibrator.judge(scope, zoom, seen(PictureRect.FULL)))
    }

    @Test
    fun barsScaledAsTheZoomPredictsMeanScreenshotsShowTheZoom() {
        // Half way in: bars are still there, but thinner, and the sides are cut.
        val half = ZoomSpec(1.17f, 1.17f)
        val predicted = ShotCalibrator.predicted(scope, half)
        assertTrue(predicted.top > 0.05f && predicted.top < scope.top)
        assertEquals(ShotCalibrator.Verdict.ZOOMED, ShotCalibrator.judge(scope, half, seen(predicted)))
        assertEquals(ShotCalibrator.Verdict.WHOLE, ShotCalibrator.judge(scope, half, seen(scope)))
    }

    @Test
    fun aDarkOrEmptyLookSaysNothing() {
        assertEquals(ShotCalibrator.Verdict.UNSURE, ShotCalibrator.judge(scope, zoom, seen(null)))
        assertEquals(ShotCalibrator.Verdict.UNSURE, ShotCalibrator.judge(scope, zoom, seen(scope, dark = true)))
    }

    @Test
    fun aLookThatFitsNeitherSaysNothing() {
        val odd = PictureRect(0.2f, 0.3f, 0.8f, 0.7f)
        assertEquals(ShotCalibrator.Verdict.UNSURE, ShotCalibrator.judge(scope, zoom, seen(odd)))
    }

    @Test
    fun aSmallZoomOrAFullPictureCannotBeJudged() {
        assertFalse(ShotCalibrator.canJudge(scope, ZoomSpec(1.05f, 1.05f)))
        assertFalse(ShotCalibrator.canJudge(PictureRect.FULL, zoom))
        assertFalse(ShotCalibrator.canJudge(null, zoom))
        assertTrue(ShotCalibrator.canJudge(scope, zoom))
        assertEquals(
            ShotCalibrator.Verdict.UNSURE,
            ShotCalibrator.judge(scope, ZoomSpec(1.05f, 1.05f), seen(scope)),
        )
    }

    @Test
    fun twoLooksMustAgree() {
        val c = ShotCalibrator()
        assertNull(c.offer(scope, zoom, seen(scope)))
        assertEquals(true, c.offer(scope, zoom, seen(scope)))

        val d = ShotCalibrator()
        assertNull(d.offer(scope, zoom, seen(scope)))
        assertNull(d.offer(scope, zoom, seen(null)))
        assertEquals(true, d.offer(scope, zoom, seen(scope)))
    }

    @Test
    fun barsGoneCountOnlyWhenTheyAreBackWithoutTheZoom() {
        val c = ShotCalibrator()
        assertNull(c.offer(scope, zoom, seen(PictureRect.FULL)))
        assertNull(c.offer(scope, zoom, seen(PictureRect.FULL)))
        // The film may just as well have opened up. More looks under this zoom, or another one, prove nothing.
        assertFalse(c.canTry)
        c.newZoom()
        assertFalse(c.canTry)
        c.barsSeenAgain()
        c.newZoom()
        assertTrue(c.canTry)
        assertNull(c.offer(scope, zoom, seen(PictureRect.FULL)))
        assertEquals(false, c.offer(scope, zoom, seen(PictureRect.FULL)))
    }

    @Test
    fun aLookThatDisagreesStartsTheCountAgain() {
        val c = ShotCalibrator()
        assertNull(c.offer(scope, zoom, seen(scope)))
        assertNull(c.offer(scope, zoom, seen(PictureRect.FULL)))
        assertNull(c.offer(scope, zoom, seen(scope)))
        assertEquals(true, c.offer(scope, zoom, seen(scope)))
    }

    @Test
    fun triesRunOutUntilTheZoomChanges() {
        val c = ShotCalibrator()
        repeat(6) { assertNull(c.offer(scope, zoom, seen(null))) }
        assertFalse(c.canTry)
        c.newZoom()
        assertTrue(c.canTry)
    }
}
