package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.sqrt

/** The corners of [ZoomMath] that ZoomMathTest leaves out. */
class ZoomMathEdgesTest {
    private val frame = 16f / 9f
    private val scope = PictureRect.forAspect(2.39f, frame)
    private val scopeZoom = 2.39f / frame

    private fun assertRect(expected: PictureRect, actual: PictureRect, tolerance: Float = 0.002f) {
        assertTrue("expected $expected, got $actual", actual.closeTo(expected, tolerance))
    }

    @Test
    fun aPictureThatCannotBeGetsNoZoom() {
        val bad = listOf(
            PictureRect(0.5f, 0.5f, 0.52f, 0.52f),
            PictureRect(0.8f, 0f, 0.2f, 1f),
            PictureRect(-0.3f, 0f, 1.3f, 1f),
            PictureRect(0f, Float.NaN, 1f, 1f),
        )
        for (picture in bad) {
            assertEquals(ZoomSpec.IDENTITY, ZoomMath.zoomFor(picture, ZoomPrefs(extra = 1.5f), uniformOnly = false))
            assertEquals(ZoomSpec.IDENTITY, ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(extra = 1.5f), picture, frame, false))
        }
    }

    @Test
    fun extraZoomsFurtherButOnlyUpToItsLimit() {
        assertEquals(scopeZoom * 1.5f, ZoomMath.zoomFor(scope, ZoomPrefs(extra = 1.5f), false).sx, 0.003f)
        assertEquals(scopeZoom * ZoomPrefs.MAX_EXTRA, ZoomMath.zoomFor(scope, ZoomPrefs(extra = 5f), false).sx, 0.003f)
        // Less than 1 would show the bars again: it counts as none.
        assertEquals(scopeZoom * 0.9f, ZoomMath.zoomFor(scope, ZoomPrefs(extra = 0.9f), false).sx, 0.002f)
        // No smaller than the film came, where the zoom method cannot do that.
        assertEquals(ZoomSpec.IDENTITY, ZoomMath.zoomFor(scope, ZoomPrefs(extra = 0.5f), false))
        // Extra works on top of "nothing lost" as well.
        assertEquals(1.2f, ZoomMath.zoomFor(scope, ZoomPrefs(fill = 0f, extra = 1.2f), false).sx, 0.002f)
    }

    @Test
    fun theZoomNeverGoesPastTheLargestScale() {
        val small = PictureRect(0.4f, 0.4f, 0.6f, 0.6f)
        val z = ZoomMath.zoomFor(small, ZoomPrefs(), false)
        assertEquals(ZoomSpec.MAX_SCALE, z.sx, 0f)
        assertEquals(ZoomSpec.MAX_SCALE, z.sy, 0f)
        assertRect(PictureRect(0.375f, 0.375f, 0.625f, 0.625f), z.visible())
        assertEquals(ZoomSpec.MAX_SCALE, ZoomMath.zoomFor(small, ZoomPrefs(extra = 2f), true).sx, 0f)
        // Each direction is held on its own when the picture is stretched.
        val stretched = ZoomMath.zoomFor(PictureRect(0.4f, 0.3f, 0.6f, 0.7f), ZoomPrefs(Shape.STRETCH), false)
        assertEquals(ZoomSpec.MAX_SCALE, stretched.sx, 0f)
        assertEquals(2.5f, stretched.sy, 0.002f)
    }

    @Test
    fun fillGoesFromNothingLostToNoBarsLeft() {
        assertEquals(1f, ZoomMath.zoomFor(scope, ZoomPrefs(fill = 0f), false).sx, 0.001f)
        assertEquals(1f + (scopeZoom - 1f) * 0.5f, ZoomMath.zoomFor(scope, ZoomPrefs(fill = 0.5f), false).sx, 0.002f)
        assertEquals(scopeZoom, ZoomMath.zoomFor(scope, ZoomPrefs(fill = 1f), false).sx, 0.002f)
        // Outside 0 to 1 counts as the nearer end.
        assertEquals(1f, ZoomMath.zoomFor(scope, ZoomPrefs(fill = -3f), false).sx, 0.001f)
        assertEquals(scopeZoom, ZoomMath.zoomFor(scope, ZoomPrefs(fill = 3f), false).sx, 0.002f)
        // With stretch, fill only moves the direction that has bars.
        val half = ZoomMath.zoomFor(scope, ZoomPrefs(Shape.STRETCH, fill = 0.5f), false)
        assertEquals(1f, half.sx, 0.001f)
        assertEquals(1f + (scopeZoom - 1f) * 0.5f, half.sy, 0.002f)
    }

    @Test
    fun balancedSharesTheLossBetweenCuttingAndStretching() {
        // Letterbox: the height must grow by the full amount; the width grows by its square root.
        val letter = ZoomMath.zoomFor(scope, ZoomPrefs(Shape.BALANCED), false)
        assertEquals(sqrt(scopeZoom), letter.sx, 0.002f)
        assertEquals(scopeZoom, letter.sy, 0.002f)
        // Pillarbox: the other way round.
        val pillar = ZoomMath.zoomFor(PictureRect.forAspect(4f / 3f, frame), ZoomPrefs(Shape.BALANCED), false)
        assertEquals(4f / 3f, pillar.sx, 0.002f)
        assertEquals(sqrt(4f / 3f), pillar.sy, 0.002f)
    }

    @Test
    fun stretchShowsExactlyThePicture() {
        val window = PictureRect(0.1f, 0.2f, 0.9f, 0.8f)
        val z = ZoomMath.zoomFor(window, ZoomPrefs(Shape.STRETCH), false)
        assertEquals(1.25f, z.sx, 0.002f)
        assertEquals(1f / 0.6f, z.sy, 0.002f)
        assertRect(window, z.visible())
        // An engine that cannot stretch crops instead: the wider direction is cut.
        val cropped = ZoomMath.zoomFor(window, ZoomPrefs(Shape.STRETCH), uniformOnly = true)
        assertTrue(cropped.isUniform)
        assertEquals(1f / 0.6f, cropped.sx, 0.002f)
    }

    @Test
    fun cropShowsAnOffCentrePictureWhereItIs() {
        val lopsided = PictureRect(0f, 0.05f, 1f, 0.8f)
        val visible = ZoomMath.zoomFor(lopsided, ZoomPrefs(), false).visible()
        assertEquals(0.05f, visible.top, 0.002f)
        assertEquals(0.8f, visible.bottom, 0.002f)
        assertEquals(0.5f, visible.centerX, 0.002f)
        // A bar on one side only: the view goes as far to that side as the frame allows.
        val oneSide = ZoomMath.zoomFor(PictureRect(0f, 0f, 1f, 0.85f), ZoomPrefs(), false).visible()
        assertEquals(0f, oneSide.top, 0.002f)
        assertEquals(0.85f, oneSide.bottom, 0.002f)
        val corner = ZoomMath.zoomFor(PictureRect(0.2f, 0.2f, 1f, 1f), ZoomPrefs(), false).visible()
        assertRect(PictureRect(0.2f, 0.2f, 1f, 1f), corner)
    }

    @Test
    fun keepSubtitlesOnlyMattersWhenThePictureEndsAboveTheLine() {
        val low = PictureRect(0f, 0.05f, 1f, 0.97f)
        assertEquals(
            ZoomMath.zoomFor(low, ZoomPrefs(), false),
            ZoomMath.zoomFor(low, ZoomPrefs(keepSubtitles = true), false),
        )
        // For a letterbox it gives up some zoom for the strip.
        val with = ZoomMath.zoomFor(scope, ZoomPrefs(keepSubtitles = true), false)
        assertEquals(1f / (ZoomMath.SUBTITLE_LINE - scope.top), with.sy, 0.002f)
        assertTrue(with.sy < scopeZoom)
        // A pillarbox has no strip under it to keep.
        val pillar = PictureRect.forAspect(4f / 3f, frame)
        assertEquals(
            ZoomMath.zoomFor(pillar, ZoomPrefs(), false),
            ZoomMath.zoomFor(pillar, ZoomPrefs(keepSubtitles = true), false),
        )
    }

    @Test
    fun shiftMovesTheViewByAShareOfTheRoom() {
        val room = 0.5f - 0.5f / scopeZoom
        assertEquals(0.5f + room * 0.5f, ZoomMath.zoomFor(scope, ZoomPrefs(shiftY = 0.5f), false).cy, 0.001f)
        assertEquals(0.5f - room * 0.25f, ZoomMath.zoomFor(scope, ZoomPrefs(shiftY = -0.25f), false).cy, 0.001f)
        // More than all the way is all the way.
        assertEquals(0.5f + room, ZoomMath.zoomFor(scope, ZoomPrefs(shiftY = 4f), false).cy, 0.001f)
        // Sideways nothing moves.
        assertEquals(0.5f, ZoomMath.zoomFor(scope, ZoomPrefs(shiftY = 1f), false).cx, 0.001f)
        // No zoom, no room.
        assertEquals(0.5f, ZoomMath.zoomFor(scope, ZoomPrefs(fill = 0f, shiftY = 1f), false).cy, 0.001f)
    }

    @Test
    fun everyZoomIsSafeToShow() {
        val random = Random(21)
        repeat(3_000) {
            val left = random.nextFloat() * 0.6f
            val top = random.nextFloat() * 0.6f
            val picture = PictureRect(left, top, left + 0.06f + random.nextFloat() * (0.94f - left), top + 0.06f + random.nextFloat() * (0.94f - top))
            val prefs = ZoomPrefs(
                shape = Shape.values()[random.nextInt(3)],
                fill = random.nextFloat() * 1.4f - 0.2f,
                extra = random.nextFloat() * 3f,
                shiftY = random.nextFloat() * 3f - 1.5f,
                keepSubtitles = random.nextBoolean(),
            )
            val uniformOnly = random.nextBoolean()
            val z = ZoomMath.zoomFor(picture, prefs, uniformOnly)
            assertTrue("$picture $prefs gives $z", z.closeTo(z.clamped(), 1e-5f))
            assertTrue(z.sx >= 1f && z.sy >= 1f && z.sx <= ZoomSpec.MAX_SCALE && z.sy <= ZoomSpec.MAX_SCALE)
            if (uniformOnly) assertTrue("$z", z.isUniform)
            val v = z.visible()
            assertTrue(v.left >= -1e-5f && v.top >= -1e-5f && v.right <= 1f + 1e-5f && v.bottom <= 1f + 1e-5f)
        }
    }

    @Test
    fun cropAtFullFillLeavesNoBarOnScreen() {
        val random = Random(22)
        repeat(500) {
            val left = random.nextFloat() * 0.3f
            val top = random.nextFloat() * 0.3f
            val picture = PictureRect(left, top, 1f - random.nextFloat() * 0.3f, 1f - random.nextFloat() * 0.3f)
            val v = ZoomMath.zoomFor(picture, ZoomPrefs(), false).visible()
            assertTrue(
                "$picture shows $v",
                v.left >= picture.left - 0.001f && v.top >= picture.top - 0.001f &&
                    v.right <= picture.right + 0.001f && v.bottom <= picture.bottom + 0.001f,
            )
        }
    }

    @Test
    fun percentLabels() {
        assertEquals("100%", ZoomMath.percentLabel(ZoomSpec.IDENTITY))
        assertEquals("134%", ZoomMath.percentLabel(ZoomSpec(1.344f, 1.344f)))
        assertEquals("135%", ZoomMath.percentLabel(ZoomSpec(1.346f, 1.346f)))
        assertEquals("400%", ZoomMath.percentLabel(ZoomSpec(4f, 4f)))
        assertEquals("100% x 134%", ZoomMath.percentLabel(ZoomSpec(1f, 1.344f)))
        assertEquals("200% x 150%", ZoomMath.percentLabel(ZoomSpec(2f, 1.5f)))
        // Scales that differ by less than a percent read as one.
        assertEquals("134%", ZoomMath.percentLabel(ZoomSpec(1.3401f, 1.3449f)))
        // The centre is not part of the label.
        assertEquals("134%", ZoomMath.percentLabel(ZoomSpec(1.344f, 1.344f, 0.4f, 0.6f)))
    }

    @Test
    fun autoZoomsOnlyForBarsWorthRemoving() {
        val prefs = ZoomPrefs()
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Auto, prefs, PictureRect(0f, 0.01f, 1f, 0.99f), frame, false).isIdentity)
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Auto, prefs, PictureRect(0.01f, 0.005f, 0.995f, 1f), frame, false).isIdentity)
        assertEquals(1f / 0.96f, ZoomMath.zoomFor(ZoomChoice.Auto, prefs, PictureRect(0f, 0.02f, 1f, 0.98f), frame, false).sy, 0.002f)
        // No bars found: only a size of the viewer's own makes a difference.
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(), PictureRect.FULL, frame, false).isIdentity)
        assertEquals(1.5f, ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(extra = 1.5f), PictureRect.FULL, frame, false).sx, 0f)
        assertEquals(ZoomSpec(size = 0.9f), ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(extra = 0.9f), PictureRect.FULL, frame, false, true))
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Off, ZoomPrefs(extra = 0.9f), PictureRect.FULL, frame, false, true).isIdentity)
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(extra = 0.9f), null, frame, false, true).isIdentity)
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Auto, ZoomPrefs(extra = 1.5f), null, frame, false).isIdentity)
    }

    @Test
    fun aChosenShapeDoesNotLookAtWhatWasFound() {
        val pillar = PictureRect.forAspect(4f / 3f, frame)
        for (found in listOf(null, pillar, PictureRect.FULL, PictureRect(0.5f, 0.5f, 0.51f, 0.51f))) {
            val z = ZoomMath.zoomFor(ZoomChoice.Aspect(2.39f), ZoomPrefs(), found, frame, false)
            assertEquals(scopeZoom, z.sx, 0.002f)
            assertEquals(scopeZoom, z.sy, 0.002f)
        }
        // On a 4:3 screen a 16:9 picture is the letterbox.
        assertEquals(4f / 3f, ZoomMath.zoomFor(ZoomChoice.Aspect(frame), ZoomPrefs(), null, 4f / 3f, false).sx, 0.002f)
        // A narrower shape than the screen is zoomed the other way.
        assertEquals(4f / 3f, ZoomMath.zoomFor(ZoomChoice.Aspect(4f / 3f), ZoomPrefs(), null, frame, false).sy, 0.002f)
        // Stretch on an engine that cannot stretch.
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Aspect(2.39f), ZoomPrefs(Shape.STRETCH), null, frame, true).isUniform)
    }

    @Test
    fun aChosenShapeThatMakesNoSenseGivesNoZoom() {
        for (bad in listOf(0f, -2f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertTrue("$bad", ZoomMath.zoomFor(ZoomChoice.Aspect(bad), ZoomPrefs(), scope, frame, false).isIdentity)
        }
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Aspect(2.39f), ZoomPrefs(), scope, Float.NaN, false).isIdentity)
        assertTrue(ZoomMath.zoomFor(ZoomChoice.Aspect(2.39f), ZoomPrefs(), scope, 0f, false).isIdentity)
    }

    @Test
    fun offMeansOffWhateverElseIsSet() {
        val prefs = ZoomPrefs(Shape.STRETCH, fill = 1f, extra = 2f, shiftY = 1f, keepSubtitles = true)
        assertEquals(ZoomSpec.IDENTITY, ZoomMath.zoomFor(ZoomChoice.Off, prefs, scope, frame, false))
        assertEquals(ZoomSpec.IDENTITY, ZoomMath.zoomFor(ZoomChoice.Off, prefs, null, frame, true))
    }

    @Test
    fun belowItsOwnSizeAFilmGetsASmallerPlace() {
        // 0.6 of a full screen: 0.6 * 1.344 of the film's own size.
        val small = ZoomMath.zoomFor(scope, ZoomPrefs(extra = 0.6f), false, canShrink = true)
        assertEquals(1f, small.sx, 0.001f)
        assertEquals(scopeZoom * 0.6f, small.size, 0.002f)
        assertFalse(small.isIdentity)
        assertEquals("81%", ZoomMath.percentLabel(small))
        // Stretched, the bars stay away and the picture keeps the shape of the screen.
        val stretched = ZoomMath.zoomFor(scope, ZoomPrefs(Shape.STRETCH, extra = 0.9f), false, canShrink = true)
        assertEquals(0.9f, stretched.size, 0.001f)
        assertEquals(1f, stretched.sx, 0.001f)
        assertEquals(scopeZoom, stretched.sy, 0.002f)
        assertEquals(ZoomSpec.MIN_SIZE, ZoomMath.zoomFor(PictureRect.FULL, ZoomPrefs(extra = 0.1f), false, true).size, 0f)
    }

    @Test
    fun theSizesOfAFilm() {
        fun sizes(picture: PictureRect?, shrink: Boolean, shape: Shape = Shape.CROP) =
            ZoomMath.sizesFor(ZoomChoice.Auto, ZoomPrefs(shape), picture, frame, false, shrink)
        assertEquals(1f / scopeZoom, sizes(scope, true).whole, 0.002f)
        assertEquals(0.5f, sizes(scope, true).least, 0f)
        assertEquals(1f / scopeZoom, sizes(scope, false).least, 0.002f)
        assertEquals(SizeRange(1f, 0.5f), sizes(PictureRect.FULL, true))
        assertEquals(SizeRange(1f, 1f), sizes(PictureRect.FULL, false))
        assertEquals(SizeRange(1f, 0.5f), sizes(null, false))
        assertEquals(1f, sizes(scope, true, Shape.STRETCH).whole, 0f)
    }

    @Test
    fun aPointOfASmallerFilmLiesFurtherIn() {
        assertEquals(Spot(500, 9500), Spot(0, 10_000).onFilm(0.9f))
        assertEquals(Spot(5_000, 5_000), Spot(5_000, 5_000).onFilm(0.5f))
        assertEquals(Spot(30, 40), Spot(30, 40).onFilm(1f))
    }
}
