package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** [ZoomSpec] and [PictureRect] on their own. */
class ZoomTypesTest {
    private val wide = 16f / 9f
    private val centred = ZoomSpec(1f, 1f, 0.5f, 0.5f)

    private fun assertRect(expected: PictureRect, actual: PictureRect, tolerance: Float = 1e-5f) {
        assertTrue("expected $expected, got $actual", actual.closeTo(expected, tolerance))
    }

    // ZoomSpec

    @Test
    fun noZoomIsTheDefault() {
        assertEquals(centred, ZoomSpec())
        assertEquals(centred, ZoomSpec.IDENTITY)
        assertTrue(ZoomSpec.IDENTITY.isIdentity)
        assertTrue(ZoomSpec.IDENTITY.isUniform)
    }

    @Test
    fun isIdentityLooksAtBothScalesOnly() {
        assertTrue(ZoomSpec(1.0004f, 1.0004f).isIdentity)
        assertFalse(ZoomSpec(1.001f, 1f).isIdentity)
        assertFalse(ZoomSpec(1f, 1.001f).isIdentity)
        // The centre means nothing without a zoom, and a scale below 1 is no zoom either.
        assertTrue(ZoomSpec(1f, 1f, 0.2f, 0.9f).isIdentity)
        assertTrue(ZoomSpec(0.5f, 0.9f).isIdentity)
    }

    @Test
    fun isUniformComparesTheTwoScales() {
        assertTrue(ZoomSpec(1.3f, 1.3f).isUniform)
        assertTrue(ZoomSpec(1.3f, 1.3004f).isUniform)
        assertFalse(ZoomSpec(1.3f, 1.301f).isUniform)
        assertFalse(ZoomSpec(1f, 1.344f).isUniform)
    }

    @Test
    fun clampedHoldsScalesBetweenOneAndTheLimit() {
        val z = ZoomSpec(0.5f, 9f).clamped()
        assertEquals(1f, z.sx, 0f)
        assertEquals(ZoomSpec.MAX_SCALE, z.sy, 0f)
        val tighter = ZoomSpec(3f, 1.5f).clamped(2f)
        assertEquals(2f, tighter.sx, 0f)
        assertEquals(1.5f, tighter.sy, 0f)
        // A caller may also allow more than the usual limit.
        assertEquals(6f, ZoomSpec(6f, 6f).clamped(8f).sx, 0f)
    }

    @Test
    fun clampedKeepsTheFrameEdgesOffTheScreen() {
        val corner = ZoomSpec(2f, 2f, 0f, 1f).clamped()
        assertEquals(0.25f, corner.cx, 0f)
        assertEquals(0.75f, corner.cy, 0f)
        val otherCorner = ZoomSpec(4f, 4f, 0.99f, 0.01f).clamped()
        assertEquals(0.875f, otherCorner.cx, 0f)
        assertEquals(0.125f, otherCorner.cy, 0f)
        // Without zoom there is no room to move at all.
        assertEquals(centred, ZoomSpec(1f, 1f, 0.2f, 0.9f).clamped())
        // Each direction has its own room.
        val tall = ZoomSpec(1f, 2f, 0.3f, 0.1f).clamped()
        assertEquals(0.5f, tall.cx, 0f)
        assertEquals(0.25f, tall.cy, 0f)
        // A centre that is fine stays where it is.
        val fine = ZoomSpec(2f, 2f, 0.4f, 0.6f)
        assertEquals(fine, fine.clamped())
    }

    @Test
    fun clampedMakesNonsenseSafe() {
        assertEquals(centred, ZoomSpec(Float.NaN, Float.NaN, Float.NaN, Float.NaN).clamped())
        assertEquals(centred, ZoomSpec(-3f, 0f).clamped())
        val wild = ZoomSpec(
            Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
        ).clamped()
        assertEquals(ZoomSpec(4f, 1f, 0.875f, 0.5f), wild)
        // A centre that is no number goes to the middle, whatever the zoom.
        assertEquals(ZoomSpec(2f, 2f, 0.5f, 0.5f), ZoomSpec(2f, 2f, Float.NaN, Float.NaN).clamped())
    }

    @Test
    fun clampedWithALimitBelowOneAllowsNoZoom() {
        val zoom = ZoomSpec(2f, 3f, 0.2f, 0.8f)
        for (limit in listOf(1f, 0.5f, 0f, -2f, Float.NEGATIVE_INFINITY, Float.NaN)) {
            assertEquals("limit $limit", centred, zoom.clamped(limit))
        }
    }

    @Test
    fun clampingTwiceChangesNothingMore() {
        val random = Random(3)
        repeat(200) {
            val z = ZoomSpec(
                random.nextFloat() * 8f - 1f, random.nextFloat() * 8f - 1f,
                random.nextFloat() * 3f - 1f, random.nextFloat() * 3f - 1f,
            ).clamped()
            assertEquals(z, z.clamped())
            assertTrue(z.sx in 1f..ZoomSpec.MAX_SCALE && z.sy in 1f..ZoomSpec.MAX_SCALE)
        }
    }

    @Test
    fun visibleIsThePartThatStaysOnScreen() {
        assertEquals(PictureRect.FULL, ZoomSpec.IDENTITY.visible())
        assertEquals(PictureRect(0.25f, 0.25f, 0.75f, 0.75f), ZoomSpec(2f, 2f).visible())
        // Only the height is zoomed: the full width stays.
        assertRect(PictureRect(0f, 0.1f, 1f, 0.9f), ZoomSpec(1f, 1.25f).visible())
        // Off centre.
        assertRect(PictureRect(0.1f, 0.5f, 0.6f, 1f), ZoomSpec(2f, 2f, 0.35f, 0.75f).visible())
    }

    @Test
    fun visibleNeverLeavesTheFrame() {
        // A zoom that asks for too much is shown as its safe version.
        assertEquals(PictureRect(0f, 0f, 0.5f, 0.5f), ZoomSpec(2f, 2f, 0f, 0f).visible())
        assertEquals(0.25f, ZoomSpec(40f, 40f).visible().width, 1e-6f)
        assertEquals(PictureRect.FULL, ZoomSpec(0.5f, 0.5f, 0.9f, 0.1f).visible())
        val random = Random(4)
        repeat(300) {
            val z = ZoomSpec(
                random.nextFloat() * 6f, random.nextFloat() * 6f,
                random.nextFloat() * 2f - 0.5f, random.nextFloat() * 2f - 0.5f,
            )
            val v = z.visible()
            assertTrue("$z shows $v", v.left >= -1e-5f && v.top >= -1e-5f && v.right <= 1f + 1e-5f && v.bottom <= 1f + 1e-5f)
            val safe = z.clamped()
            assertEquals(1f / safe.sx, v.width, 1e-5f)
            assertEquals(1f / safe.sy, v.height, 1e-5f)
            assertEquals(safe.cx, v.centerX, 1e-5f)
            assertEquals(safe.cy, v.centerY, 1e-5f)
        }
    }

    @Test
    fun closeToIgnoresWhatCannotBeSeen() {
        val z = ZoomSpec(1.3f, 1.3f, 0.5f, 0.5f)
        assertTrue(z.closeTo(z))
        assertTrue(z.closeTo(ZoomSpec(1.301f, 1.299f, 0.501f, 0.499f)))
        assertFalse(z.closeTo(ZoomSpec(1.303f, 1.3f, 0.5f, 0.5f)))
        assertFalse(z.closeTo(ZoomSpec(1.3f, 1.297f, 0.5f, 0.5f)))
        assertFalse(z.closeTo(ZoomSpec(1.3f, 1.3f, 0.503f, 0.5f)))
        assertFalse(z.closeTo(ZoomSpec(1.3f, 1.3f, 0.5f, 0.497f)))
        assertTrue(z.closeTo(ZoomSpec(1.33f, 1.3f, 0.5f, 0.5f), tolerance = 0.05f))
        assertFalse(z.closeTo(ZoomSpec(1.33f, 1.3f, 0.5f, 0.5f), tolerance = 0.01f))
    }

    // PictureRect

    @Test
    fun sizeAndCentre() {
        val r = PictureRect(0.1f, 0.2f, 0.7f, 0.6f)
        assertEquals(0.6f, r.width, 1e-6f)
        assertEquals(0.4f, r.height, 1e-6f)
        assertEquals(0.4f, r.centerX, 1e-6f)
        assertEquals(0.4f, r.centerY, 1e-6f)
        assertEquals(1f, PictureRect.FULL.width, 0f)
        assertEquals(0.5f, PictureRect.FULL.centerY, 0f)
    }

    @Test
    fun isValidWantsARealPictureInsideTheFrame() {
        assertTrue(PictureRect.FULL.isValid())
        assertTrue(PictureRect(0.1f, 0.2f, 0.9f, 0.8f).isValid())
        // A hair outside the frame is rounding; more is not.
        assertTrue(PictureRect(-0.0005f, -0.0005f, 1.0005f, 1.0005f).isValid())
        assertFalse(PictureRect(-0.01f, 0f, 1f, 1f).isValid())
        assertFalse(PictureRect(0f, 0f, 1f, 1.01f).isValid())
        // Too thin to be a picture, one way or the other.
        assertFalse(PictureRect(0.5f, 0f, 0.54f, 1f).isValid())
        assertFalse(PictureRect(0f, 0.5f, 1f, 0.54f).isValid())
        assertTrue(PictureRect(0.5f, 0.5f, 0.56f, 0.56f).isValid())
        // Inside out, or not numbers.
        assertFalse(PictureRect(0.8f, 0f, 0.2f, 1f).isValid())
        assertFalse(PictureRect(0f, 0.9f, 1f, 0.1f).isValid())
        assertFalse(PictureRect(Float.NaN, 0f, 1f, 1f).isValid())
        assertFalse(PictureRect(0f, 0f, 1f, Float.NaN).isValid())
    }

    @Test
    fun isFullAllowsBarsTooThinToMatter() {
        assertTrue(PictureRect.FULL.isFull())
        assertTrue(PictureRect(0.01f, 0.01f, 0.99f, 0.99f).isFull())
        assertFalse(PictureRect(0.02f, 0f, 1f, 1f).isFull())
        assertFalse(PictureRect(0f, 0.02f, 1f, 1f).isFull())
        assertFalse(PictureRect(0f, 0f, 0.98f, 1f).isFull())
        assertFalse(PictureRect(0f, 0f, 1f, 0.98f).isFull())
        assertTrue(PictureRect(0.02f, 0f, 1f, 0.98f).isFull(tolerance = 0.03f))
        assertFalse(PictureRect(0.01f, 0f, 1f, 1f).isFull(tolerance = 0.005f))
    }

    @Test
    fun aspectIsTheShapeOnScreen() {
        assertEquals(wide, PictureRect.FULL.aspect(wide), 1e-6f)
        assertEquals(2f * wide, PictureRect(0f, 0.25f, 1f, 0.75f).aspect(wide), 1e-5f)
        assertEquals(wide / 2f, PictureRect(0.25f, 0f, 0.75f, 1f).aspect(wide), 1e-5f)
        // The same rectangle is a different shape on a different screen.
        assertEquals(2f * 4f / 3f, PictureRect(0f, 0.25f, 1f, 0.75f).aspect(4f / 3f), 1e-5f)
        // No height: the question has no answer, so the frame's own shape is given.
        assertEquals(wide, PictureRect(0f, 0.5f, 1f, 0.5f).aspect(wide), 0f)
        assertEquals(wide, PictureRect(0f, 0.6f, 1f, 0.4f).aspect(wide), 0f)
    }

    @Test
    fun forAspectLetterboxesAWiderPicture() {
        val scope = PictureRect.forAspect(2.39f, wide)
        assertEquals(0f, scope.left, 0f)
        assertEquals(1f, scope.right, 0f)
        assertEquals((1f - wide / 2.39f) / 2f, scope.top, 1e-6f)
        assertEquals("the bars are equal", scope.top, 1f - scope.bottom, 1e-6f)
        assertEquals(2.39f, scope.aspect(wide), 1e-4f)
        // 16:9 on a 4:3 screen.
        assertRect(PictureRect(0f, 0.125f, 1f, 0.875f), PictureRect.forAspect(wide, 4f / 3f))
    }

    @Test
    fun forAspectPillarboxesANarrowerPicture() {
        assertRect(PictureRect(0.125f, 0f, 0.875f, 1f), PictureRect.forAspect(4f / 3f, wide))
        val upright = PictureRect.forAspect(9f / 16f, wide)
        assertEquals(0f, upright.top, 0f)
        assertEquals(1f, upright.bottom, 0f)
        assertEquals(81f / 256f, upright.width, 1e-5f)
        assertEquals(0.5f, upright.centerX, 1e-6f)
    }

    @Test
    fun forAspectOfTheFramesOwnShapeIsTheWholeFrame() {
        assertEquals(PictureRect.FULL, PictureRect.forAspect(wide, wide))
        assertEquals(PictureRect.FULL, PictureRect.forAspect(1f, 1f))
    }

    @Test
    fun forAspectGivesBackEveryShape() {
        for (frame in listOf(wide, 4f / 3f, 16f / 10f, 1f)) {
            for (aspect in Presets.ASPECTS + listOf(0.5625f, 1f, 3.5f)) {
                val rect = PictureRect.forAspect(aspect, frame)
                assertTrue(rect.isValid())
                assertEquals("$aspect on $frame", aspect, rect.aspect(frame), aspect * 1e-4f)
                assertEquals(0.5f, rect.centerX, 1e-6f)
                assertEquals(0.5f, rect.centerY, 1e-6f)
                assertTrue("one way it fills the frame", rect.width == 1f || rect.height == 1f)
            }
        }
    }

    @Test
    fun forAspectOfNonsenseIsTheWholeFrame() {
        for (bad in listOf(0f, -2.39f, Float.NaN, Float.NEGATIVE_INFINITY)) {
            assertEquals(PictureRect.FULL, PictureRect.forAspect(bad, wide))
            assertEquals(PictureRect.FULL, PictureRect.forAspect(2.39f, bad))
        }
        // An endless strip has no height left: not a picture, so it is never zoomed to.
        val strip = PictureRect.forAspect(Float.POSITIVE_INFINITY, wide)
        assertFalse(strip.isValid())
        assertTrue(ZoomMath.zoomFor(strip, ZoomPrefs(), uniformOnly = false).isIdentity)
    }

    @Test
    fun closeToComparesEveryEdge() {
        val r = PictureRect(0f, 0.1f, 1f, 0.9f)
        assertTrue(r.closeTo(r, 0f))
        assertTrue(r.closeTo(PictureRect(0.015f, 0.115f, 0.985f, 0.885f), 0.02f))
        assertFalse(r.closeTo(PictureRect(0.03f, 0.1f, 1f, 0.9f), 0.02f))
        assertFalse(r.closeTo(PictureRect(0f, 0.13f, 1f, 0.9f), 0.02f))
        assertFalse(r.closeTo(PictureRect(0f, 0.1f, 0.97f, 0.9f), 0.02f))
        assertFalse(r.closeTo(PictureRect(0f, 0.1f, 1f, 0.87f), 0.02f))
    }

    @Test
    fun withinTurnsWindowFractionsIntoFrameFractions() {
        val window = PictureRect(0.1f, 0.2f, 0.9f, 0.8f)
        // The whole window is the window; anything measured in the whole frame stays as it is.
        assertRect(window, PictureRect.FULL.within(window))
        assertEquals(window, window.within(PictureRect.FULL))
        assertRect(PictureRect(0.3f, 0.5f, 0.7f, 0.8f), PictureRect(0.25f, 0.5f, 0.75f, 1f).within(window))
    }

    @Test
    fun withinUndoesAZoomedScreenshot() {
        // The screen is zoomed 2x; the screenshot of it shows bars above and below.
        val shown = ZoomSpec(2f, 2f).visible()
        val seen = PictureRect(0f, 0.1f, 1f, 0.9f)
        assertRect(PictureRect(0.25f, 0.3f, 0.75f, 0.7f), seen.within(shown))
        // A film found in a zoomed and shifted view is where it really is on the frame.
        val scope = PictureRect.forAspect(2.39f, wide)
        val zoom = ZoomSpec(1.2f, 1.2f, 0.5f, 0.45f)
        val view = zoom.visible()
        val inView = PictureRect(
            (scope.left - view.left) / view.width, (scope.top - view.top) / view.height,
            (scope.right - view.left) / view.width, (scope.bottom - view.top) / view.height,
        )
        assertRect(scope, inView.within(view))
    }

    @Test
    fun withinCanBeChained() {
        val a = PictureRect(0.2f, 0.1f, 0.9f, 0.7f)
        val b = PictureRect(0.25f, 0.25f, 0.75f, 0.75f)
        val c = PictureRect(0.1f, 0f, 0.6f, 0.5f)
        assertRect(a.within(b.within(c)), a.within(b).within(c))
    }
}
