package com.isa.framextv.hud

import com.isa.framextv.core.ZoomSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlacementTest {
    // The projector's screen as apps draw it, and a card about the size of the quick panel.
    private val frameW = 1920
    private val frameH = 1080
    private val cardW = 600
    private val cardH = 900

    private fun place(zoom: ZoomSpec, width: Int = cardW, height: Int = cardH) =
        OverlayPlacement.topRight(zoom, frameW, frameH, width, height)

    /** A rectangle on the wall, in wall pixels: what the viewer sees once the screen zoom has been applied. */
    private data class OnWall(val right: Float, val top: Float, val width: Float, val height: Float)

    private fun onWall(spot: Placement, zoom: ZoomSpec, width: Int = cardW, height: Int = cardH): OnWall {
        val z = zoom.clamped()
        val visible = z.visible()
        return OnWall(
            right = (spot.right / frameW - visible.left) * z.sx * frameW,
            top = (spot.top / frameH - visible.top) * z.sy * frameH,
            width = width * spot.scaleX * z.sx,
            height = height * spot.scaleY * z.sy,
        )
    }

    private fun assertSameOnWall(expected: OnWall, actual: OnWall) {
        assertEquals(expected.right, actual.right, 0.05f)
        assertEquals(expected.top, actual.top, 0.05f)
        assertEquals(expected.width, actual.width, 0.05f)
        assertEquals(expected.height, actual.height, 0.05f)
    }

    @Test
    fun noZoomPutsItInTheCornerWithAMarginAtFullSize() {
        val spot = place(ZoomSpec.IDENTITY)
        assertEquals(1824f, spot.right, 0.01f) // 5 % of 1920 in from the right edge
        assertEquals(54f, spot.top, 0.01f) // 5 % of 1080 down from the top
        assertEquals(1f, spot.scaleX, 0f)
        assertEquals(1f, spot.scaleY, 0f)
    }

    @Test
    fun cropZoomMovesItInwardAndShrinksItBothWays() {
        val zoom = ZoomSpec(1.34f, 1.34f)
        val spot = place(zoom)
        // The viewer sees the middle 74.6 % of the frame: from 12.7 % to 87.3 % each way.
        assertEquals(1604.78f, spot.right, 0.1f)
        assertEquals(177.31f, spot.top, 0.1f)
        assertEquals(1f / 1.34f, spot.scaleX, 0.0001f)
        assertEquals(1f / 1.34f, spot.scaleY, 0.0001f)
        assertSameOnWall(OnWall(1824f, 54f, 600f, 900f), onWall(spot, zoom))
    }

    @Test
    fun stretchZoomShrinksItOnlyTheWayTheScreenIsStretched() {
        val zoom = ZoomSpec(1f, 1.34f)
        val spot = place(zoom)
        assertEquals(1824f, spot.right, 0.01f)
        assertEquals(177.31f, spot.top, 0.1f)
        assertEquals(1f, spot.scaleX, 0f)
        assertEquals(1f / 1.34f, spot.scaleY, 0.0001f)
        assertSameOnWall(OnWall(1824f, 54f, 600f, 900f), onWall(spot, zoom))
    }

    @Test
    fun offCentreZoomFollowsTheVisiblePart() {
        // Half as big again, looking at a point right of and above the middle: the viewer sees
        // from 26.7 % to 93.3 % across and from 6.7 % to 73.3 % down.
        val zoom = ZoomSpec(1.5f, 1.5f, 0.6f, 0.4f)
        val spot = place(zoom)
        assertEquals(1728f, spot.right, 0.05f)
        assertEquals(108f, spot.top, 0.05f)
        assertEquals(1f / 1.5f, spot.scaleX, 0.0001f)
        assertSameOnWall(OnWall(1824f, 54f, 600f, 900f), onWall(spot, zoom))
    }

    @Test
    fun aCentreTooNearTheEdgeIsTreatedAsTheScreenTreatsIt() {
        // The screen cannot look past the frame's edge, so this zoom shows the top right quarter.
        val zoom = ZoomSpec(2f, 2f, 0.9f, 0.1f)
        val spot = place(zoom)
        assertEquals(1872f, spot.right, 0.05f)
        assertEquals(27f, spot.top, 0.05f)
        assertEquals(0.5f, spot.scaleX, 0.0001f)
        assertSameOnWall(OnWall(1824f, 54f, 600f, 900f), onWall(spot, zoom))
    }

    @Test
    fun onTheWallItNeverMovesWhateverTheZoom() {
        val still = onWall(place(ZoomSpec.IDENTITY), ZoomSpec.IDENTITY)
        for (sx in listOf(1f, 1.1f, 1.34f, 2f, 4f)) {
            for (sy in listOf(1f, 1.25f, 1.34f, 3f)) {
                for (cx in listOf(0f, 0.3f, 0.5f, 0.8f, 1f)) {
                    for (cy in listOf(0.1f, 0.5f, 0.95f)) {
                        val zoom = ZoomSpec(sx, sy, cx, cy)
                        assertSameOnWall(still, onWall(place(zoom), zoom))
                    }
                }
            }
        }
    }

    @Test
    fun itStaysInsideWhatTheViewerSees() {
        for (zoom in listOf(ZoomSpec.IDENTITY, ZoomSpec(1.34f, 1.34f), ZoomSpec(1f, 1.34f), ZoomSpec(3f, 2f, 0.2f, 0.9f))) {
            val spot = place(zoom)
            val visible = zoom.visible()
            assertTrue(spot.right < visible.right * frameW)
            assertTrue(spot.right - cardW * spot.scaleX > visible.left * frameW)
            assertTrue(spot.top > visible.top * frameH)
            assertTrue(spot.top + cardH * spot.scaleY < visible.bottom * frameH)
        }
    }

    @Test
    fun aViewTooTallIsShrunkToFitBetweenTheMargins() {
        // 1200 pixels do not fit in the 972 between the margins: shrink to 81 %, both ways alike.
        val spot = place(ZoomSpec.IDENTITY, height = 1200)
        assertEquals(0.81f, spot.scaleX, 0.0001f)
        assertEquals(0.81f, spot.scaleY, 0.0001f)

        val zoom = ZoomSpec(1.34f, 1.34f)
        val zoomed = onWall(place(zoom, height = 1200), zoom, height = 1200)
        assertEquals(972f, zoomed.height, 0.05f)
        assertEquals(486f, zoomed.width, 0.05f)
        assertEquals(1026f, zoomed.top + zoomed.height, 0.05f) // 5 % above the bottom edge
    }

    @Test
    fun aViewTooWideIsShrunkToFitBetweenTheMargins() {
        val spot = place(ZoomSpec.IDENTITY, width = 2160, height = 100)
        assertEquals(0.8f, spot.scaleX, 0.0001f)
        assertEquals(0.8f, spot.scaleY, 0.0001f)
    }

    @Test
    fun nonsenseIsHandledLikeNoZoom() {
        val spot = place(ZoomSpec(Float.NaN, 0.2f, Float.NaN, 7f))
        assertEquals(1824f, spot.right, 0.01f)
        assertEquals(54f, spot.top, 0.01f)
        assertEquals(1f, spot.scaleX, 0f)
        assertEquals(1f, spot.scaleY, 0f)
        // A view that has no size yet is not shrunk to nothing.
        assertEquals(1f, place(ZoomSpec.IDENTITY, width = 0, height = 0).scaleX, 0f)
    }
}

class ZoomGlideTest {
    private val wide = ZoomSpec(1.34f, 1.34f)

    @Test
    fun startsWithNoZoomAndNotMoving() {
        val glide = ZoomGlide()
        assertEquals(ZoomSpec.IDENTITY, glide.at(0))
        assertTrue(glide.headsFor(ZoomSpec.IDENTITY))
        assertFalse(glide.isMoving(0))
    }

    @Test
    fun jumpIsThereAtOnce() {
        val glide = ZoomGlide()
        glide.jumpTo(wide)
        assertEquals(wide, glide.at(1_000))
        assertFalse(glide.isMoving(1_000))
    }

    @Test
    fun glidesAlongTheSameCurveAsTheZoomEngine() {
        val glide = ZoomGlide()
        assertTrue(glide.glideTo(wide, nowMs = 1_000, overMs = 300))
        assertTrue(glide.headsFor(wide))
        assertFalse(glide.headsFor(ZoomSpec.IDENTITY))
        assertTrue(glide.isMoving(1_000))
        assertEquals(1f, glide.at(1_000).sx, 0.0001f)
        // Ease in, ease out: a quarter of the time is 15.6 % of the way, half the time is half way.
        assertEquals(1f + 0.34f * 0.15625f, glide.at(1_075).sx, 0.0001f)
        assertEquals(1.17f, glide.at(1_150).sx, 0.0001f)
        assertEquals(1.17f, glide.at(1_150).sy, 0.0001f)
        assertTrue(glide.isMoving(1_299))
        assertFalse(glide.isMoving(1_300))
        assertEquals(wide, glide.at(1_300))
        assertEquals(wide, glide.at(9_000))
    }

    @Test
    fun theCentreGlidesToo() {
        val glide = ZoomGlide()
        glide.jumpTo(ZoomSpec(2f, 2f, 0.3f, 0.3f))
        glide.glideTo(ZoomSpec(2f, 2f, 0.7f, 0.5f), nowMs = 0, overMs = 200)
        val half = glide.at(100)
        assertEquals(0.5f, half.cx, 0.0001f)
        assertEquals(0.4f, half.cy, 0.0001f)
        assertEquals(2f, half.sx, 0.0001f)
    }

    @Test
    fun aNewTargetOnTheWayStartsFromWhereItIs() {
        val glide = ZoomGlide()
        glide.glideTo(wide, nowMs = 0, overMs = 300)
        val midway = glide.at(150)
        assertTrue(glide.glideTo(ZoomSpec.IDENTITY, nowMs = 150, overMs = 300))
        assertEquals(midway.sx, glide.at(150).sx, 0.0001f)
        assertTrue(glide.at(300).sx < midway.sx)
        assertTrue(glide.isMoving(449))
        assertEquals(ZoomSpec.IDENTITY, glide.at(450))
    }

    @Test
    fun theSameTargetAgainChangesNothing() {
        val glide = ZoomGlide()
        glide.glideTo(wide, nowMs = 0, overMs = 300)
        // Told again half way through, as happens when both the service and the host's state say it.
        assertFalse(glide.glideTo(ZoomSpec(1.3401f, 1.34f), nowMs = 150, overMs = 300))
        assertEquals(wide, glide.at(300))
        assertFalse(glide.isMoving(300))
    }

    @Test
    fun noGlideTimeMeansAJump() {
        val glide = ZoomGlide()
        assertTrue(glide.glideTo(wide, nowMs = 50, overMs = 0))
        assertFalse(glide.isMoving(50))
        assertEquals(wide, glide.at(50))
    }

    @Test
    fun zoomsAreMadeSafeFirst() {
        val glide = ZoomGlide()
        glide.jumpTo(ZoomSpec(9f, 0.5f, 2f, -1f))
        assertEquals(ZoomSpec(9f, 0.5f, 2f, -1f).clamped(), glide.at(0))
    }
}

class ScreenZoomTest {
    private var nowMs = 1_000L
    private val screen = ScreenZoom { nowMs }
    private val wide = ZoomSpec(1.34f, 1.34f)

    @Test
    fun startsWithNoZoom() {
        assertEquals(ZoomSpec.IDENTITY, screen.now())
        assertFalse(screen.isMoving())
    }

    @Test
    fun aGlideTheServiceAnnouncesIsFollowedOnTheClock() {
        screen.glidesTo(wide, overMs = 300)
        assertTrue(screen.isMoving())
        assertEquals(ZoomSpec.IDENTITY, screen.now())
        nowMs += 150
        assertEquals(1.17f, screen.now().sx, 0.0001f)
        nowMs += 150
        assertFalse(screen.isMoving())
        assertEquals(wide, screen.now())
    }

    @Test
    fun aNoteDoesNotCutASlowGlideShort() {
        // The service says how long the screen takes; the note that follows only knows the settings.
        screen.glidesTo(wide, overMs = 900)
        screen.glidesTo(wide, overMs = 300)
        nowMs += 450
        assertTrue(screen.isMoving())
        assertEquals(1.17f, screen.now().sx, 0.0001f)
        nowMs += 450
        assertEquals(wide, screen.now())
    }

    @Test
    fun watchersHearWhenTheZoomStartsToChange() {
        var told = 0
        val watcher: () -> Unit = { told++ }
        screen.watch(watcher)
        screen.glidesTo(wide, overMs = 300)
        assertEquals(1, told)
        // The same zoom again is no news.
        screen.glidesTo(wide, overMs = 300)
        assertEquals(1, told)
        screen.unwatch(watcher)
        screen.glidesTo(ZoomSpec.IDENTITY, overMs = 300)
        assertEquals(1, told)
    }

    @Test
    fun aWatcherMayLeaveWhileBeingTold() {
        var told = 0
        lateinit var leaver: () -> Unit
        leaver = { screen.unwatch(leaver) }
        screen.watch(leaver)
        screen.watch { told++ }
        screen.glidesTo(wide, overMs = 300)
        assertEquals(1, told)
    }

    @Test
    fun aZoomNobodyAnnouncedIsTakenAsReachedWhileNothingIsOnScreen() {
        screen.isAt(wide, overMs = 300)
        assertFalse(screen.isMoving())
        assertEquals(wide, screen.now())
    }

    @Test
    fun aZoomNobodyAnnouncedIsGlidedToWhileSomethingIsOnScreen() {
        var told = 0
        screen.watch { told++ }
        screen.isAt(wide, overMs = 300)
        assertEquals(1, told)
        assertTrue(screen.isMoving())
        assertEquals(ZoomSpec.IDENTITY, screen.now())
        nowMs += 300
        assertEquals(wide, screen.now())
    }

    @Test
    fun whatIsKnownAlreadyIsNoNews() {
        screen.glidesTo(wide, overMs = 300)
        nowMs += 100
        val onTheWay = screen.now()
        var told = 0
        screen.watch { told++ }
        screen.isAt(wide, overMs = 300)
        assertEquals(0, told)
        assertEquals(onTheWay, screen.now())
        assertTrue(screen.isMoving())
        nowMs += 200
        assertEquals(wide, screen.now())
    }

    @Test
    fun aNoteThatAppearsDuringAGlideKnowsWhereTheGlideBegan() {
        // The service tells the panel, which is hidden, that the zoom is going on. A moment later
        // it shows a note with the same zoom. The note must start where the screen really is.
        screen.glidesTo(wide, overMs = 300)
        nowMs += 20
        val onTheWay = screen.now()
        screen.glidesTo(wide, overMs = 300)
        assertEquals(onTheWay, screen.now())
        assertTrue(screen.now().sx < 1.01f)
        nowMs += 280
        assertEquals(wide, screen.now())
    }

    @Test
    fun aStateThatHasNotCaughtUpWithAnAnnouncedGlideIsLeftAside() {
        var told = 0
        screen.watch { told++ }
        screen.glidesTo(wide, overMs = 300)
        nowMs += 100
        val onTheWay = screen.now()
        // The host's state still names the zoom from before the change.
        screen.isAt(ZoomSpec.IDENTITY, overMs = 300)
        assertEquals(1, told)
        assertEquals(onTheWay, screen.now())
        nowMs += 200
        assertEquals(wide, screen.now())
    }

    @Test
    fun onceAnAnnouncedGlideIsOverTheStateCountsAgain() {
        screen.glidesTo(wide, overMs = 300)
        nowMs += 300
        // Much later the zoom went off with nobody saying so; the state is the only word on it.
        screen.isAt(ZoomSpec.IDENTITY, overMs = 300)
        assertEquals(ZoomSpec.IDENTITY, screen.now())
        assertFalse(screen.isMoving())
    }

    @Test
    fun aGlideWorkedOutFromAStateGivesWayToTheNextState() {
        // A host that never announces, with the viewer holding a button: every state has a new zoom.
        val wider = ZoomSpec(1.5f, 1.5f)
        screen.watch { }
        screen.isAt(wide, overMs = 300)
        nowMs += 100
        val onTheWay = screen.now()
        screen.isAt(wider, overMs = 300)
        assertEquals(onTheWay.sx, screen.now().sx, 0.0001f)
        nowMs += 299
        assertTrue(screen.isMoving())
        nowMs += 1
        assertEquals(wider, screen.now())
    }

    @Test
    fun anAnnouncementAlwaysCounts() {
        val wider = ZoomSpec(1.5f, 1.5f)
        var told = 0
        screen.watch { told++ }
        // Over a glide worked out from a state.
        screen.isAt(wide, overMs = 300)
        nowMs += 100
        screen.glidesTo(wider, overMs = 300)
        assertEquals(2, told)
        // And over an announced one, which the state then cannot undo.
        nowMs += 100
        screen.glidesTo(ZoomSpec.IDENTITY, overMs = 300)
        assertEquals(3, told)
        screen.isAt(wider, overMs = 300)
        assertEquals(3, told)
        nowMs += 300
        assertEquals(ZoomSpec.IDENTITY, screen.now())
    }
}

class PillTimelineTest {

    @Test
    fun aNewNoteFadesInStaysAndFadesOut() {
        val line = PillTimeline(startMs = 1_000, durationMs = 2_200, startAlpha = 0f)
        assertEquals(0f, line.alphaAt(1_000), 0f)
        assertEquals(0.5f, line.alphaAt(1_075), 0.01f)
        assertEquals(1f, line.alphaAt(1_150), 0f)
        assertEquals(1f, line.alphaAt(2_000), 0f)
        assertEquals(3_050L, line.fadeOutStartMs)
        assertEquals(1f, line.alphaAt(3_049), 0f)
        assertEquals(0.5f, line.alphaAt(3_125), 0.01f)
        assertEquals(0f, line.alphaAt(3_200), 0f)
        assertEquals(0f, line.alphaAt(9_999), 0f)
    }

    @Test
    fun knowsWhenItIsChangingAndWhenItIsOver() {
        val line = PillTimeline(startMs = 1_000, durationMs = 2_200, startAlpha = 0f)
        assertTrue(line.isFading(1_000))
        assertTrue(line.isFading(1_149))
        assertFalse(line.isFading(1_150))
        assertFalse(line.isFading(3_049))
        assertTrue(line.isFading(3_050))
        assertFalse(line.isOver(3_199))
        assertTrue(line.isOver(3_200))
    }

    @Test
    fun aNoteThatReplacesOneCarriesOnFromHowVisibleItWas() {
        val solid = PillTimeline(startMs = 0, durationMs = 2_200, startAlpha = 1f)
        assertEquals(1f, solid.alphaAt(0), 0f)
        assertFalse(solid.isFading(0))

        // Caught while fading out at 40 %: back to solid in the remaining 60 % of a fade.
        val caught = PillTimeline(startMs = 0, durationMs = 2_200, startAlpha = 0.4f)
        assertEquals(0.4f, caught.alphaAt(0), 0.001f)
        assertEquals(0.7f, caught.alphaAt(45), 0.01f)
        assertEquals(1f, caught.alphaAt(90), 0f)
        var before = 0f
        for (ms in 0L..200L) {
            val now = caught.alphaAt(ms)
            assertTrue("never dimmer than a moment ago at $ms", now >= before)
            before = now
        }
    }

    @Test
    fun aVeryShortNoteStillFadesBothWays() {
        val line = PillTimeline(startMs = 0, durationMs = 100, startAlpha = 0f)
        assertEquals(0f, line.alphaAt(0), 0f)
        assertEquals(1f, line.alphaAt(50), 0f)
        assertEquals(0.5f, line.alphaAt(75), 0.01f)
        assertTrue(line.isOver(100))
    }

    @Test
    fun alphaIsAlwaysAProperNumber() {
        for (duration in listOf(-5L, 0L, 1L, 2L, 3L, 299L, 300L, 5_000L)) {
            for (start in listOf(-1f, 0f, 0.3f, 1f, 2f, Float.NaN)) {
                val line = PillTimeline(startMs = 100, durationMs = duration, startAlpha = start)
                for (ms in 90L..(110L + maxOf(duration, 0L))) {
                    val alpha = line.alphaAt(ms)
                    assertTrue("alpha $alpha at $ms for duration $duration", alpha in 0f..1f)
                }
            }
        }
    }
}
