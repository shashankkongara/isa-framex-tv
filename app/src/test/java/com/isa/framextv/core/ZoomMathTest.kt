package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomMathTest {
    private val frame = 16f / 9f
    private val scope = PictureRect.forAspect(2.39f, frame)

    @Test
    fun scopeFilmCropFillsTheScreen() {
        val z = ZoomMath.zoomFor(scope, ZoomPrefs(), uniformOnly = false)
        assertEquals(2.39f / frame, z.sx, 0.002f)
        assertEquals(z.sx, z.sy, 0.0001f)
        assertEquals(0.5f, z.cx, 0.001f)
        assertEquals(0.5f, z.cy, 0.001f)
    }

    @Test
    fun stretchKeepsTheWholeWidth() {
        val z = ZoomMath.zoomFor(scope, ZoomPrefs(shape = Shape.STRETCH), uniformOnly = false)
        assertEquals(1f, z.sx, 0.001f)
        assertEquals(2.39f / frame, z.sy, 0.002f)
    }

    @Test
    fun uniformOnlyTurnsStretchIntoCrop() {
        val z = ZoomMath.zoomFor(scope, ZoomPrefs(shape = Shape.STRETCH), uniformOnly = true)
        assertTrue(z.isUniform)
        assertEquals(2.39f / frame, z.sx, 0.002f)
    }

    @Test
    fun balancedSitsBetween() {
        val z = ZoomMath.zoomFor(scope, ZoomPrefs(shape = Shape.BALANCED), uniformOnly = false)
        assertTrue(z.sx > 1.05f && z.sx < z.sy)
        assertEquals(2.39f / frame, z.sy, 0.002f)
    }

    @Test
    fun fillZeroLeavesLetterboxAlone() {
        val z = ZoomMath.zoomFor(scope, ZoomPrefs(fill = 0f), uniformOnly = false)
        assertTrue(z.isIdentity)
    }

    @Test
    fun windowboxIsZoomedEvenWithFillZero() {
        val box = PictureRect(0.1f, 0.1f, 0.9f, 0.9f)
        val z = ZoomMath.zoomFor(box, ZoomPrefs(fill = 0f), uniformOnly = false)
        assertEquals(1.25f, z.sx, 0.002f)
        assertEquals(1.25f, z.sy, 0.002f)
    }

    @Test
    fun keepSubtitlesShowsTheStripUnderThePicture() {
        val z = ZoomMath.zoomFor(scope, ZoomPrefs(keepSubtitles = true), uniformOnly = false)
        val visible = z.visible()
        assertEquals(scope.top, visible.top, 0.003f)
        assertEquals(ZoomMath.SUBTITLE_LINE, visible.bottom, 0.003f)
    }

    @Test
    fun shiftMovesTheViewButNeverPastTheFrame() {
        val down = ZoomMath.zoomFor(scope, ZoomPrefs(shiftY = 1f), uniformOnly = false).visible()
        assertEquals(1f, down.bottom, 0.002f)
        val up = ZoomMath.zoomFor(scope, ZoomPrefs(shiftY = -1f), uniformOnly = false).visible()
        assertEquals(0f, up.top, 0.002f)
    }

    @Test
    fun pillarboxCropsTopAndBottom() {
        val z = ZoomMath.zoomFor(PictureRect.forAspect(4f / 3f, frame), ZoomPrefs(), uniformOnly = false)
        assertEquals(frame / (4f / 3f), z.sx, 0.002f)
    }

    @Test
    fun choices() {
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Off, ZoomPrefs(), scope, frame, false).isIdentity)
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(), null, frame, false).isIdentity)
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(), PictureRect.FULL, frame, false).isIdentity)
        assertEquals(2.39f / frame, ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(), scope, frame, false).sx, 0.002f)
        assertEquals(2f / frame, ZoomMath.zoomFor(ZoomChoice.Aspect(2f), ZoomPrefs(), null, frame, false).sx, 0.002f)
        assertEquals(1.1f, ZoomMath.zoomFor(ZoomChoice.Aspect(frame), ZoomPrefs(extra = 1.1f), null, frame, false).sx, 0.002f)
    }

    @Test
    fun profileRoundTrip() {
        val p = Profile(ZoomChoice.Aspect(2.39f), ZoomPrefs(Shape.BALANCED, 0.8f, 1.05f, -0.25f, true))
        assertEquals(p, Profile.decode(p.encode()))
        assertEquals(Profile(ZoomChoice.Off), Profile.decode(Profile(ZoomChoice.Off).encode()))
        assertEquals(Profile(), Profile.decode(Profile().encode()))
        assertNull(Profile.decode("nonsense"))
        assertNull(Profile.decode(null))
    }

    @Test
    fun autoPilot() {
        val z = ZoomSpec(1.3f, 1.3f)
        val base = Situation(
            nowMs = 100_000, enabled = true, panelOpen = false, comparing = false, watching = true,
            watchingSinceMs = 0, lastKeyMs = 0, peek = true, peekMs = 5_000, settleMs = 1_200, wanted = z,
        )
        assertEquals(Decision.Zoom(z), AutoPilot.decide(base))
        assertEquals(Decision.Rest, AutoPilot.decide(base.copy(enabled = false)))
        assertEquals(Decision.Rest, AutoPilot.decide(base.copy(watching = false)))
        assertEquals(Decision.Rest, AutoPilot.decide(base.copy(lastKeyMs = 98_000)))
        assertEquals(Decision.Zoom(z), AutoPilot.decide(base.copy(lastKeyMs = 98_000, peek = false)))
        assertEquals(Decision.Rest, AutoPilot.decide(base.copy(watchingSinceMs = 99_500)))
        assertEquals(Decision.Zoom(z), AutoPilot.decide(base.copy(watching = false, panelOpen = true)))
        assertEquals(Decision.Rest, AutoPilot.decide(base.copy(panelOpen = true, comparing = true)))
        assertEquals(3_020L, AutoPilot.recheckIn(base.copy(lastKeyMs = 98_000)))
        assertEquals(-1L, AutoPilot.recheckIn(base))
    }

    @Test
    fun aSizeUnderFullLeavesBarsOnPurpose() {
        val wide = PictureRect(0f, 0.1289f, 1f, 0.8711f)
        for (percent in 10..90 step 10) {
            assertTrue("$percent %", ZoomMath.leavesBars(ZoomMath.zoomFor(wide, ZoomPrefs(fill = percent / 100f), false), wide))
        }
        assertFalse("bars under a full zoom are news", ZoomMath.leavesBars(ZoomMath.zoomFor(wide, ZoomPrefs(), false), wide))
        assertFalse(ZoomMath.leavesBars(ZoomMath.zoomFor(wide, ZoomPrefs(extra = 1.1f), false), wide))
        assertFalse("no zoom is on", ZoomMath.leavesBars(ZoomSpec.IDENTITY, wide))
        assertFalse(ZoomMath.leavesBars(ZoomSpec(1.3f, 1.3f), null))
    }
}
