package com.isa.framextv.engine

import com.isa.framextv.core.ZoomSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MagnifierMathTest {

    private val w = 1920
    private val h = 1080

    private fun view(zoom: ZoomSpec): MagnifierMath.View = MagnifierMath.view(zoom, w, h)!!

    @Test
    fun noZoomIsNoView() {
        assertNull(MagnifierMath.view(ZoomSpec.IDENTITY, w, h))
        assertNull(MagnifierMath.view(ZoomSpec(1.0003f, 1.0001f, 0.2f, 0.9f), w, h))
        assertNull(MagnifierMath.view(ZoomSpec(0.5f, 0.5f), w, h))
        assertNull(MagnifierMath.view(ZoomSpec(Float.NaN, Float.NaN), w, h))
    }

    @Test
    fun aCentredZoomCentresOnTheMiddleOfTheRealScreen() {
        val v = view(ZoomSpec(1.3444f, 1.3444f, 0.5f, 0.5f))
        assertEquals(1.3444f, v.scale, 0.0001f)
        assertEquals(960f, v.centerX, 0.01f)
        assertEquals(540f, v.centerY, 0.01f)
        assertEquals(ZoomSpec(1.3444f, 1.3444f, 0.5f, 0.5f), v.zoom)
    }

    @Test
    fun theCentreIsAFractionOfTheScreenInPixels() {
        val v = view(ZoomSpec(2f, 2f, 0.3f, 0.6f))
        assertEquals(0.3f * 1920f, v.centerX, 0.01f)
        assertEquals(0.6f * 1080f, v.centerY, 0.01f)
        // The same zoom on a 4K screen lands on the same part of the picture.
        val big = MagnifierMath.view(ZoomSpec(2f, 2f, 0.3f, 0.6f), 3840, 2160)!!
        assertEquals(v.centerX * 2f, big.centerX, 0.01f)
        assertEquals(v.centerY * 2f, big.centerY, 0.01f)
    }

    @Test
    fun aStretchBecomesTheLargerScaleBothWays() {
        val tall = view(ZoomSpec(1f, 1.3444f))
        assertEquals(1.3444f, tall.scale, 0.0001f)
        assertTrue(tall.zoom.isUniform)
        assertEquals(1.3444f, tall.zoom.sx, 0.0001f)
        val wide = view(ZoomSpec(1.8f, 1.2f))
        assertEquals(1.8f, wide.scale, 0.0001f)
        assertEquals(1.8f, wide.zoom.sy, 0.0001f)
    }

    @Test
    fun theScaleStopsAtTheMostTheAppAllows() {
        val v = view(ZoomSpec(9f, 2f))
        assertEquals(ZoomSpec.MAX_SCALE, v.scale, 0.0001f)
        assertEquals(ZoomSpec.MAX_SCALE, v.zoom.sx, 0.0001f)
        assertEquals(ZoomSpec.MAX_SCALE, v.zoom.sy, 0.0001f)
    }

    @Test
    fun theCentreIsKeptFarEnoughFromTheEdges() {
        // At scale 2 the screen shows half the picture each way, so the centre can go no nearer
        // to an edge than a quarter.
        val corner = view(ZoomSpec(2f, 2f, 0f, 1f))
        assertEquals(0.25f * 1920f, corner.centerX, 0.01f)
        assertEquals(0.75f * 1080f, corner.centerY, 0.01f)
        assertEquals(0.25f, corner.zoom.cx, 0.0001f)
        assertEquals(0.75f, corner.zoom.cy, 0.0001f)
    }

    @Test
    fun aStretchIsCentredForTheScaleActuallyUsed() {
        // Asked for: no zoom across and 2 up and down. The magnifier uses 2 both ways.
        val v = view(ZoomSpec(1f, 2f, 0.5f, 0.3f))
        assertEquals(2f, v.scale, 0.0001f)
        assertEquals(0.5f * 1920f, v.centerX, 0.01f)
        assertEquals(0.3f * 1080f, v.centerY, 0.01f)
        // A centre near the left edge is fine without zoom across, but at scale 2 it would show
        // the edge of the picture, so it moves in to a quarter.
        val edge = view(ZoomSpec(1f, 2f, 0.1f, 0.3f))
        assertEquals(0.25f * 1920f, edge.centerX, 0.01f)
        assertEquals(0.25f, edge.zoom.cx, 0.0001f)
    }

    @Test
    fun aBrokenCentreFallsBackToTheMiddle() {
        val v = view(ZoomSpec(1.5f, 1.5f, Float.NaN, Float.NaN))
        assertEquals(960f, v.centerX, 0.01f)
        assertEquals(540f, v.centerY, 0.01f)
    }

    @Test
    fun theSameViewIsRecognisedWithinWhatTheEyeCanTell() {
        val v = view(ZoomSpec(1.3444f, 1.3444f))
        assertTrue(MagnifierMath.shows(1.3444f, 960f, 540f, v))
        // The system stores what it was given with tiny rounding differences.
        assertTrue(MagnifierMath.shows(1.3440f, 961.5f, 538.5f, v))
        assertTrue(MagnifierMath.shows(1.3444f, 960f + v.slackPx - 0.05f, 540f - v.slackPx + 0.05f, v))
    }

    @Test
    fun aViewTheSystemChangedIsNotOurs() {
        val v = view(ZoomSpec(1.3444f, 1.3444f))
        // Zoomed out by the system when the app in front changed.
        assertFalse(MagnifierMath.shows(1f, 960f, 540f, v))
        // Moved to follow something the app asked to bring into view.
        assertFalse(MagnifierMath.shows(1.3444f, 960f + 40f, 540f, v))
        assertFalse(MagnifierMath.shows(1.3444f, 960f, 540f - 40f, v))
        assertFalse(MagnifierMath.shows(1.36f, 960f, 540f, v))
        // Values that make no sense are never taken for ours.
        assertFalse(MagnifierMath.shows(Float.NaN, 960f, 540f, v))
        assertFalse(MagnifierMath.shows(1.3444f, Float.NaN, 540f, v))
    }

    @Test
    fun theSlackGrowsWithTheScreenButIsNeverBelowTwoPixels() {
        assertEquals(2f, MagnifierMath.view(ZoomSpec(2f, 2f), 640, 360)!!.slackPx, 0.0001f)
        assertEquals(3.84f, view(ZoomSpec(2f, 2f)).slackPx, 0.001f)
        assertEquals(7.68f, MagnifierMath.view(ZoomSpec(2f, 2f), 3840, 2160)!!.slackPx, 0.001f)
    }

    @Test
    fun aScreenOfNoSizeStillGivesAView() {
        // Should the size ever be unreadable, the scale is still right and the centre is the corner.
        val v = MagnifierMath.view(ZoomSpec(2f, 2f), 0, 0)
        assertNotNull(v)
        assertEquals(2f, v!!.scale, 0.0001f)
        assertEquals(0f, v.centerX, 0.0001f)
    }
}

class ReapplyBudgetTest {

    @Test
    fun threePutBacksInTenSecondsAreAllowed() {
        val budget = ReapplyBudget()
        assertTrue(budget.take(1_000))
        assertTrue(budget.take(1_400))
        assertTrue(budget.take(1_800))
    }

    @Test
    fun theFourthHasToWait() {
        val budget = ReapplyBudget()
        assertTrue(budget.take(1_000))
        assertTrue(budget.take(2_000))
        assertTrue(budget.take(3_000))
        assertFalse(budget.take(3_400))
        assertFalse(budget.take(10_999))
    }

    @Test
    fun roomComesBackAsOldPutBacksLeaveTheWindow() {
        val budget = ReapplyBudget()
        budget.take(1_000)
        budget.take(2_000)
        budget.take(3_000)
        // Ten seconds after the first one, one is free again; the refusals in between cost nothing.
        assertFalse(budget.take(10_999))
        assertTrue(budget.take(11_000))
        assertFalse(budget.take(11_500))
        assertTrue(budget.take(12_000))
    }

    @Test
    fun aQuietStretchGivesTheFullBudgetBack() {
        val budget = ReapplyBudget()
        budget.take(0)
        budget.take(1)
        budget.take(2)
        assertTrue(budget.take(60_000))
        assertTrue(budget.take(60_001))
        assertTrue(budget.take(60_002))
        assertFalse(budget.take(60_003))
    }

    @Test
    fun clearingForgetsWhatWasCounted() {
        val budget = ReapplyBudget()
        budget.take(0)
        budget.take(1)
        budget.take(2)
        budget.clear()
        assertTrue(budget.take(3))
    }

    @Test
    fun theLimitsCanBeChosen() {
        val budget = ReapplyBudget(max = 1, windowMs = 100)
        assertTrue(budget.take(0))
        assertFalse(budget.take(99))
        assertTrue(budget.take(100))
    }
}
