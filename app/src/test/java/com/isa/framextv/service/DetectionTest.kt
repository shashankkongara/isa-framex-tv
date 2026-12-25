package com.isa.framextv.service

import com.isa.framextv.core.FrameReading
import com.isa.framextv.core.PictureRect
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.engine.EngineId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectionTest {
    private val scope = PictureRect.forAspect(2.39f, 16f / 9f)
    private val zoom = ZoomSpec(1.344f, 1.344f)

    /** Stands in for the pixel detector: the test says what is steady. */
    private class FakePixels : PixelMemory {
        override var steady: PictureRect? = null
        override var blind = false
        val offered = ArrayList<FrameReading>()
        var resets = 0

        override fun offer(reading: FrameReading, nowMs: Long): Boolean {
            offered.add(reading)
            val changed = steady != reading.picture
            steady = reading.picture
            return changed
        }

        override fun reset() {
            steady = null
            blind = false
            resets++
        }
    }

    private fun seen(rect: PictureRect?) = FrameReading(rect, 0.9f, dark = false)

    // ---- combining the two kinds of evidence ----

    @Test
    fun pixelsWinOverGeometryEvenWhenTheySayFull() {
        val d = PictureRule.combine(PictureRect.FULL, blind = false, geometry = scope)
        assertEquals(Detected(PictureRect.FULL, Detected.Source.PIXELS), d)
    }

    @Test
    fun geometryIsUsedWhenThePixelsAreBlackOrUndecided() {
        assertEquals(Detected(scope, Detected.Source.GEOMETRY), PictureRule.combine(null, blind = true, geometry = scope))
        assertEquals(Detected(scope, Detected.Source.GEOMETRY), PictureRule.combine(null, blind = false, geometry = scope))
        assertEquals(
            Detected(scope, Detected.Source.GEOMETRY),
            PictureRule.combine(PictureRect.FULL, blind = true, geometry = scope),
        )
    }

    @Test
    fun whatTheProjectorMeasuredWinsOverEverything() {
        val measured = PictureRect(0f, 0.05f, 1f, 0.95f)
        assertEquals(
            Detected(measured, Detected.Source.MEASURED),
            PictureRule.combine(PictureRect.FULL, blind = false, geometry = scope, measured = measured),
        )
    }

    @Test
    fun aProjectorThatCanBeAskedIsNeverBlind() {
        val detection = Detection(TrackerMemory())
        val black = FrameReading(null, 0f, dark = true)
        repeat(12) { detection.onPixels(black, 1_000L + it * 1_200L, Look.CLEAN, ZoomSpec.IDENTITY, null) }
        assertTrue(detection.isUnseen && detection.cannotBeSeen)
        detection.canMeasure = true
        assertFalse(detection.isUnseen || detection.cannotBeSeen)
        assertTrue("until it has an answer", detection.isMeasuring)
        var spots = detection.edges.begin(20_000L, zoomed = false)
        while (spots != null) spots = detection.edges.offer(spots.map { if (it.y in 1_281..8_719) 90 else 0 }, 20_000L)
        assertFalse(detection.isMeasuring)
        assertEquals(Detected.Source.MEASURED, detection.detected()?.source)
        assertEquals(2.39f, detection.detected()!!.rect.aspect(16f / 9f), 0.01f)
        detection.filmGone()
        assertTrue("the next film has its own bars", detection.isMeasuring)
    }

    @Test
    fun nothingKnownMeansNothingDetected() {
        assertNull(PictureRule.combine(null, blind = false, geometry = null))
        assertNull(PictureRule.combine(null, blind = true, geometry = null))
    }

    @Test
    fun aSmallVideoSurfaceIsAPreview() {
        assertTrue(PictureRule.isPreview(PictureRect(0.05f, 0.1f, 0.45f, 0.5f)))
        assertTrue(PictureRule.isPreview(PictureRect(0f, 0.3f, 1f, 0.7f)))
        assertFalse(PictureRule.isPreview(scope))
        assertFalse(PictureRule.isPreview(PictureRect.FULL))
        assertFalse(PictureRule.isPreview(null))
    }

    @Test
    fun aLargeSurfaceThatIsNotPlacedLikeAFilmIsAPreviewToo() {
        // A trailer over two thirds of the screen, in the top right corner of a menu.
        assertTrue(PictureRule.isPreview(PictureRect(1f / 3f, 0f, 1f, 2f / 3f)))
        // The same against one side, or in the middle with room all round.
        assertTrue(PictureRule.isPreview(PictureRect(0f, 0f, 1f, 0.7f)))
        assertTrue(PictureRule.isPreview(PictureRect(0.25f, 0f, 1f, 1f)))
        assertTrue(PictureRule.isPreview(PictureRect(0.1f, 0.1f, 0.9f, 0.9f)))
        // Films: narrow, wide, and a hair off.
        assertFalse(PictureRule.isPreview(PictureRect.forAspect(4f / 3f, 16f / 9f)))
        assertFalse(PictureRule.isPreview(PictureRect.forAspect(2.76f, 16f / 9f)))
        assertFalse(PictureRule.isPreview(PictureRect(0.01f, 0.12f, 1f, 0.86f)))
    }

    // ---- which zoom method ----

    private fun prefer(
        chosen: String = "auto",
        now: String? = "auto",
        sideband: Boolean = false,
        videoReady: Boolean = false,
        onChip: Boolean = false,
        fillsScreen: Boolean = true,
        followsPixels: Boolean? = true,
        cropWhole: Boolean? = false,
        oversizeWhole: Boolean? = null,
    ) = MethodRule.prefer(chosen, now, sideband, videoReady, onChip, fillsScreen, followsPixels, cropWhole, oversizeWhole)

    @Test
    fun aFilmThatRunsThroughTheVideoChipIsEnlargedThere() {
        assertEquals("video", prefer(sideband = true, videoReady = true))
        assertEquals("video", prefer(sideband = true, videoReady = true, followsPixels = null, now = "crop"))
        // The next best where the chip cannot be asked.
        assertEquals("oversize", prefer(sideband = true, videoReady = false))
        // Prime Video on the projector: an ordinary layer, and still the chip shows it.
        assertEquals("video", prefer(onChip = true, videoReady = true))
        assertEquals("video", prefer(onChip = true, videoReady = true, followsPixels = false))
        // Bars that are empty screen around the film's surface: the surface itself has to grow.
        assertEquals("crop", prefer(onChip = true, videoReady = true, fillsScreen = false, followsPixels = false))
        // Never larger than the panel where a chip shows the film: it would refuse.
        assertEquals("crop", prefer(onChip = true, videoReady = true, fillsScreen = false, followsPixels = true))
        // A chip that could be asked is of no use to a film that does not run through it.
        assertEquals(prefer(videoReady = false), prefer(videoReady = true))
        assertEquals("magnify", prefer(chosen = "magnify", sideband = true, videoReady = true))
    }

    @Test
    fun barsSeenOnScreenAreFollowedWithAMethodThatCanKeepLooking() {
        // Android 12: a crop zoom hides from screenshots that a film has opened up.
        assertEquals("oversize", prefer())
        assertEquals("oversize", prefer(cropWhole = null))
        assertEquals("oversize", prefer(oversizeWhole = true))
        // Nothing to gain where crop can keep looking, or where oversize cannot either.
        assertEquals("auto", prefer(cropWhole = true))
        assertEquals("auto", prefer(oversizeWhole = false))
        // A shape the viewer picked, or the video view's place, does not rest on screenshots.
        assertEquals("auto", prefer(followsPixels = false))
        assertEquals("auto", prefer(followsPixels = false, now = "oversize"))
    }

    @Test
    fun theChipIsStillCountedOnWhileTheLinkIsDown() {
        assertTrue(MethodRule.isChipThere(ready = true, linked = true, displayInfo = "display=1 video=1"))
        assertTrue(MethodRule.isChipThere(ready = false, linked = false, displayInfo = "display=1 video=1"))
        // No helper was ever heard, or it has no chip to ask.
        assertFalse(MethodRule.isChipThere(ready = false, linked = false, displayInfo = null))
        assertFalse(MethodRule.isChipThere(ready = false, linked = false, displayInfo = "display=1 video=0"))
        // With the link up only what the engine says counts.
        assertFalse(MethodRule.isChipThere(ready = false, linked = true, displayInfo = "display=1 video=1"))
    }

    @Test
    fun theFilmsZoomComesOffBeforeAnotherMethodTakesOver() {
        assertTrue(MethodRule.isOffFirst(EngineId.VIDEO, "auto"))
        assertTrue(MethodRule.isOffFirst(EngineId.VIDEO, "crop"))
        assertFalse(MethodRule.isOffFirst(EngineId.VIDEO, "video"))
        // Between the others the picture stays enlarged, without a blink.
        assertFalse(MethodRule.isOffFirst(EngineId.DISPLAY_CROP, "oversize"))
        assertFalse(MethodRule.isOffFirst(EngineId.DISPLAY_CROP, "video"))
        assertFalse(MethodRule.isOffFirst(null, "auto"))
    }

    @Test
    fun theChipDoesNotCutAFilmForBarsAroundItsSurface() {
        assertFalse(MethodRule.canRemoveBars(zoomsEverything = false, fillsScreen = false))
        // Bars inside the film are what it is good for, and the other methods enlarge the surface too.
        assertTrue(MethodRule.canRemoveBars(zoomsEverything = false, fillsScreen = true))
        assertTrue(MethodRule.canRemoveBars(zoomsEverything = true, fillsScreen = false))
    }

    @Test
    fun theMethodStaysWhileNothingIsKnown() {
        assertEquals("oversize", prefer(followsPixels = null, now = "oversize"))
        assertEquals("auto", prefer(followsPixels = null, now = "auto"))
        assertEquals("auto", prefer(followsPixels = null, now = null))
    }

    @Test
    fun tunneledVideoIsZoomedWithTheOversizeForm() {
        assertEquals("oversize", prefer(sideband = true, followsPixels = false, cropWhole = true))
        assertEquals("oversize", prefer(sideband = true, followsPixels = null, oversizeWhole = false))
    }

    @Test
    fun aMethodTheViewerChoseIsFinal() {
        assertEquals("crop", prefer(chosen = "crop", sideband = true))
        assertEquals("magnify", prefer(chosen = "magnify", now = "oversize"))
    }

    @Test
    fun aFilmThatOpensUpIsNoticedUnderTheOversizeZoom() {
        val d = Detection(TrackerMemory())
        for (t in listOf(0L, 1_200L, 2_400L)) d.onPixels(seen(scope), t, Look.CLEAN, ZoomSpec.IDENTITY, true)
        assertTrue(d.steady!!.closeTo(scope, 0.001f))
        assertTrue(d.wantsPixels(Look.ZOOMED, zoom, shotsWhole = true))
        d.onPixels(seen(PictureRect.FULL), 5_000, Look.ZOOMED, zoom, true)
        assertTrue(d.onPixels(seen(PictureRect.FULL), 6_200, Look.ZOOMED, zoom, true).changed)
        assertEquals(PictureRect.FULL, d.detected()!!.rect)
    }

    // ---- how often to take a screenshot ----

    @Test
    fun screenshotsGetRarerOnceNothingNewIsSeen() {
        val p = ShotPacer()
        var t = 0L
        repeat(ShotPacer.QUIET_SHOTS) {
            assertTrue(p.due(t, zoomed = false))
            p.taken(t)
            p.result(t, news = false)
            t += 1_200
        }
        val last = t - 1_200
        assertFalse(p.due(last + 1_200, zoomed = false))
        assertTrue(p.due(last + ShotPacer.SLOW_MS, zoomed = false))
        // After some minutes rarer still, but not under a zoom, where a wrong answer cuts the film.
        val late = ShotPacer.LONG_QUIET_MS + 1_000
        p.taken(late)
        p.result(late, news = false)
        assertFalse(p.due(late + ShotPacer.SLOW_MS, zoomed = false))
        assertTrue(p.due(late + ShotPacer.SLOW_MS, zoomed = true))
        assertTrue(p.due(late + ShotPacer.SLOWEST_MS, zoomed = false))
        // News, or something happening, brings the quick pace back.
        p.result(late, news = true)
        assertTrue(p.due(late + 1_200, zoomed = false))
        repeat(20) { p.result(late, news = false) }
        assertFalse(p.due(late + 1_200, zoomed = false))
        p.event()
        assertTrue(p.due(late + 1, zoomed = false))
    }

    @Test
    fun onlyALookThatSaysSomethingElseIsNews() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        assertTrue(d.isNews(seen(null)))
        pixels.steady = scope
        assertFalse(d.isNews(seen(scope)))
        assertFalse(d.isNews(seen(null)))
        assertTrue(d.isNews(seen(PictureRect.FULL)))
        pixels.steady = null
        pixels.blind = true
        assertFalse(d.isNews(FrameReading(null, 0f, dark = true)))
    }

    @Test
    fun readsOfTheLayerTableGetRarerToo() {
        val p = ProbePacer(ProbePacer.intervalFor(31))
        p.started(0)
        p.finished()
        repeat(10) { p.result(quiet = true) }
        assertFalse(p.due(6_000))
        assertTrue(p.due(15_000))
        // Under a zoom they do not, and an event is answered at once.
        p.result(quiet = false)
        assertTrue(p.due(6_000))
        repeat(10) { p.result(quiet = true) }
        p.event()
        assertTrue(p.due(1_200))
    }

    // ---- what a look is worth ----

    @Test
    fun aLookIsCleanOnlyAfterTheZoomHasBeenOffForAMoment() {
        val s = ScreenWatch()
        assertEquals(Look.CLEAN, s.look(0))
        assertTrue(s.observe(zoom, 1_000, glideMs = 300))
        assertFalse(s.observe(zoom, 1_100, glideMs = 300))
        assertEquals(Look.MOVING, s.look(1_600))
        assertEquals(Look.ZOOMED, s.look(1_700))
        assertEquals(1_700, s.quietAtMs)
        s.observe(ZoomSpec.IDENTITY, 5_000, glideMs = 300)
        assertEquals(Look.MOVING, s.look(5_699))
        assertEquals(Look.CLEAN, s.look(5_700))
    }

    @Test
    fun theLayerTableIsReadOnEventsAndOtherwiseSeldom() {
        val p = ProbePacer(ProbePacer.intervalFor(31))
        assertTrue(p.due(0))
        p.started(0)
        assertFalse(p.due(500))
        p.finished()
        assertFalse(p.due(5_000))
        assertTrue(p.due(6_000))
        p.event()
        // Even an event waits a second after the last read.
        assertFalse(p.due(900))
        assertTrue(p.due(1_200))
        p.started(1_200)
        // Not again while one is on its way, unless it got lost.
        p.event()
        assertFalse(p.due(4_000))
        assertTrue(p.due(1_200 + ProbePacer.LOST_MS))
        assertEquals(2_000, ProbePacer.intervalFor(34))
    }

    // ---- the video surface's place ----

    @Test
    fun aCleanLayerLookGivesTheRectangleDirectly() {
        val g = GeometryMemory()
        assertEquals(Outcome.CHANGED, g.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY))
        assertEquals(scope, g.rect)
        assertEquals(Outcome.SAME, g.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY))
    }

    @Test
    fun theLayerWinsOverTheTree() {
        val g = GeometryMemory()
        assertEquals(Outcome.CHANGED, g.onTree(PictureRect.FULL, Look.CLEAN, null))
        assertEquals(PictureRect.FULL, g.rect)
        g.onLayer(scope, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(scope, g.rect)
        // The tree still reports its own changes, so the caller can read the layers again.
        assertEquals(Outcome.SAME, g.onTree(PictureRect.FULL, Look.CLEAN, null))
        assertEquals(Outcome.CHANGED, g.onTree(null, Look.CLEAN, null))
        assertEquals(scope, g.rect)
    }

    @Test
    fun underOversizeTheLayerFrameMapsBackExactly() {
        val g = GeometryMemory()
        // A full-screen video under a 1.344 oversize zoom: -330 -186 2250 1266 on a 1920x1080 panel.
        val frame = PictureRect(-330f / 1920f, -186f / 1080f, 2250f / 1920f, 1266f / 1080f)
        assertEquals(Outcome.CHANGED, g.onLayer(frame, 1920f, 1080f, Look.ZOOMED, EngineId.DISPLAY_OVERSIZE, zoom))
        assertTrue(g.rect!!.closeTo(PictureRect.FULL, 0.002f))
    }

    @Test
    fun underCropAZoomedLayerLookOnlyNoticesChange() {
        val g = GeometryMemory()
        g.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        val full = PictureRect.FULL
        assertEquals(Outcome.SAME, g.onLayer(full, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
        assertEquals(scope, g.rect)
        assertEquals(Outcome.SAME, g.onLayer(full, 1440f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
        assertEquals(Outcome.FORGET, g.onLayer(full, 1428f, 1080f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
        g.reset()
        assertNull(g.rect)
        g.onLayer(full, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom)
        val moved = PictureRect(0f, 0.1f, 1f, 0.9f)
        assertEquals(Outcome.FORGET, g.onLayer(moved, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
    }

    @Test
    fun underCropAStreamThatSwitchesResolutionIsNotAChange() {
        val g = GeometryMemory()
        g.onLayer(PictureRect.FULL, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom)
        // 1080p to 720p: both sides shrink by the same factor.
        assertEquals(Outcome.SAME, g.onLayer(PictureRect.FULL, 952f, 536f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
        // The size no longer being printed at all is a change.
        assertEquals(Outcome.FORGET, g.onLayer(PictureRect.FULL, 0f, 0f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
    }

    @Test
    fun aNewZoomStartsTheCropComparisonAgain() {
        val g = GeometryMemory()
        g.onLayer(PictureRect.FULL, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom)
        g.zoomMoved()
        assertEquals(Outcome.SAME, g.onLayer(PictureRect.FULL, 1600f, 900f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
    }

    @Test
    fun oneFailedReadIsNotTheVideoGoingAway() {
        val g = GeometryMemory()
        g.onLayer(scope, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(Outcome.SAME, g.onLayer(null, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY))
        assertEquals(scope, g.rect)
        assertEquals(Outcome.CHANGED, g.onLayer(null, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY))
        assertNull(g.rect)
    }

    @Test
    fun underCropAVideoLayerThatGoesAwayMeansMeasureAgain() {
        val g = GeometryMemory()
        g.onLayer(PictureRect.FULL, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom)
        assertEquals(Outcome.SAME, g.onLayer(null, 0f, 0f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
        assertEquals(Outcome.FORGET, g.onLayer(null, 0f, 0f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
    }

    @Test
    fun underTheMagnifierAVideoThatShrinksIsNoticed() {
        val corner = PictureRect(0.65f, 0.65f, 0.95f, 0.95f)
        val g = GeometryMemory()
        g.onLayer(PictureRect.FULL, 1920f, 1080f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(Outcome.SAME, g.onLayer(PictureRect.FULL, 1428f, 804f, Look.ZOOMED, EngineId.MAGNIFY, zoom))
        assertEquals(PictureRect.FULL, g.rect)
        assertEquals(Outcome.FORGET, g.onLayer(corner, 1920f, 1080f, Look.ZOOMED, EngineId.MAGNIFY, zoom))
        // The tree notices as well: at once on its own, after two looks against a layer rectangle.
        val treeOnly = GeometryMemory()
        treeOnly.onTree(PictureRect.FULL, Look.CLEAN, null)
        assertEquals(Outcome.CHANGED, treeOnly.onTree(corner, Look.ZOOMED, EngineId.MAGNIFY))
        assertTrue(PictureRule.isPreview(treeOnly.rect))
        val both = GeometryMemory()
        both.onTree(PictureRect.FULL, Look.CLEAN, null)
        both.onLayer(PictureRect.FULL, 1920f, 1080f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(Outcome.SAME, both.onTree(corner, Look.ZOOMED, EngineId.MAGNIFY))
        assertEquals(Outcome.FORGET, both.onTree(corner, Look.ZOOMED, EngineId.MAGNIFY))
    }

    // ---- tunneled video, and no video at all ----

    @Test
    fun tunneledVideoIsRememberedUntilTheNextLayerSaysOtherwise() {
        val g = GeometryMemory()
        val full = PictureRect.FULL
        assertFalse(g.isSideband)
        g.onLayer(full, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY, sideband = true)
        assertTrue(g.isSideband)
        // A new film in the same app: the method must not change to and fro meanwhile.
        g.reset()
        assertTrue(g.isSideband)
        g.onLayer(full, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY, sideband = true)
        assertEquals(Outcome.CHANGED, g.onLayer(full, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY, sideband = false))
        assertFalse(g.isSideband)
        g.onLayer(full, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY, sideband = true)
        g.appChanged()
        assertFalse(g.isSideband)
    }

    private fun GeometryMemory.noLayer(look: Look = Look.CLEAN, engine: EngineId? = null) =
        onLayer(null, 0f, 0f, look, engine, if (look == Look.ZOOMED) zoom else ZoomSpec.IDENTITY)

    @Test
    fun aVideoLayerThatIsGoneMeansTheMenu() {
        val g = GeometryMemory()
        g.onLayer(PictureRect.FULL, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertTrue(g.isLayerSettled)
        // Back to the menu under a zoom that came on before anything could be compared.
        assertEquals(Outcome.SAME, g.noLayer(Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertTrue(g.isLayerInDoubt)
        assertEquals(Outcome.FORGET, g.noLayer(Look.ZOOMED, EngineId.DISPLAY_CROP))
        g.reset()
        assertFalse(g.noVideo)
        // One un-zoomed look without a video settles nothing yet, two do.
        assertEquals(Outcome.SAME, g.noLayer())
        assertFalse(g.isLayerSettled)
        assertEquals(Outcome.CHANGED, g.noLayer())
        assertTrue(g.isLayerSettled)
        assertTrue(g.noVideo)
        assertEquals(Outcome.SAME, g.noLayer())
        // The next film brings its layer back.
        assertEquals(Outcome.CHANGED, g.onLayer(PictureRect.FULL, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY))
        assertFalse(g.noVideo)
    }

    @Test
    fun anAppThatNeverShowedAVideoLayerIsNotTakenForAMenu() {
        val g = GeometryMemory()
        repeat(5) { assertEquals(Outcome.SAME, g.noLayer()) }
        assertFalse(g.noVideo)
        repeat(5) { assertEquals(Outcome.SAME, g.noLayer(Look.ZOOMED, EngineId.DISPLAY_CROP)) }
        // What one app showed says nothing about the next.
        g.onLayer(PictureRect.FULL, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        g.appChanged()
        repeat(2) { g.noLayer() }
        assertFalse(g.noVideo)
    }

    @Test
    fun aVideoKnownFromTheTreeAloneIsNotMeasuredOverAndOver() {
        val g = GeometryMemory()
        // A trailer had a layer; the film is drawn some other way and only the tree shows it.
        g.onLayer(PictureRect.FULL, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        g.onTree(scope, Look.CLEAN, null)
        repeat(2) { g.noLayer() }
        assertFalse(g.noVideo)
        assertEquals(scope, g.rect)
        repeat(5) { assertEquals(Outcome.SAME, g.noLayer(Look.ZOOMED, EngineId.DISPLAY_CROP)) }
    }

    @Test
    fun underCropATreeThatMovesShowsTheLayerRectangleIsStale() {
        val g = GeometryMemory()
        // A film in a letterboxed video view, measured with no zoom on.
        g.onTree(scope, Look.CLEAN, null)
        g.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(Outcome.SAME, g.onTree(scope, Look.ZOOMED, EngineId.DISPLAY_CROP))
        // The next film fills the screen. The layer table shows the same under this zoom...
        assertEquals(Outcome.SAME, g.onLayer(PictureRect.FULL, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
        assertEquals(Outcome.SAME, g.onLayer(PictureRect.FULL, 1428f, 804f, Look.ZOOMED, EngineId.DISPLAY_CROP, zoom))
        // ...but the tree does not: one odd look is waited out, the second means measure again.
        assertEquals(Outcome.SAME, g.onTree(PictureRect.FULL, Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertEquals(scope, g.rect)
        assertEquals(Outcome.FORGET, g.onTree(PictureRect.FULL, Look.ZOOMED, EngineId.DISPLAY_CROP))
    }

    @Test
    fun aSingleOddLookAtTheTreeUnderCropIsForgiven() {
        val g = GeometryMemory()
        g.onTree(scope, Look.CLEAN, null)
        g.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(Outcome.SAME, g.onTree(PictureRect.FULL, Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertEquals(Outcome.SAME, g.onTree(scope, Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertEquals(Outcome.SAME, g.onTree(PictureRect.FULL, Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertEquals(scope, g.rect)
    }

    @Test
    fun aMovingTreeOnlyMeansMeasureAgainWhereTheLayersCannotBeRead() {
        // Under oversize the layer table is read exactly, so the tree moving is just news.
        val oversize = GeometryMemory()
        oversize.onTree(scope, Look.CLEAN, null)
        oversize.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(Outcome.CHANGED, oversize.onTree(PictureRect.FULL, Look.ZOOMED, EngineId.DISPLAY_OVERSIZE))
        // With no layer rectangle the tree's own answer is the one in use, and it simply changes.
        val treeOnly = GeometryMemory()
        treeOnly.onTree(scope, Look.CLEAN, null)
        assertEquals(Outcome.CHANGED, treeOnly.onTree(PictureRect.FULL, Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertEquals(PictureRect.FULL, treeOnly.rect)
        // The tree losing sight of the video is not the video moving.
        val lost = GeometryMemory()
        lost.onTree(scope, Look.CLEAN, null)
        lost.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(Outcome.CHANGED, lost.onTree(null, Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertEquals(Outcome.CHANGED, lost.onTree(scope, Look.ZOOMED, EngineId.DISPLAY_CROP))
        assertEquals(scope, lost.rect)
    }

    // ---- measuring again after the video moved under a zoom ----

    @Test
    fun theZoomWaitsForACleanMeasurementButNotForEver() {
        val r = Remeasure()
        assertFalse(r.waiting(0))
        assertEquals(0, r.leftMs(0))
        r.begin(10_000)
        assertTrue(r.waiting(10_000))
        assertEquals(Remeasure.MAX_WAIT_MS, r.leftMs(10_000))
        assertTrue(r.waiting(10_000 + Remeasure.MAX_WAIT_MS - 1))
        assertFalse(r.waiting(10_000 + Remeasure.MAX_WAIT_MS))
        assertEquals(0, r.leftMs(99_000))
        r.begin(20_000)
        r.done()
        assertFalse(r.waiting(20_001))
    }

    @Test
    fun thePanelWaitsForALookWhenTheFilmWasNotLookedAtYet() {
        val r = Remeasure()
        assertTrue(r.beginForPanel(10_000, zoomed = false, canLook = true, settled = false))
        assertTrue(r.waiting(10_001))
        r.done()
        // Known already, no way to look, or a zoom that would blink: the choice shows at once.
        assertFalse(r.beginForPanel(20_000, zoomed = false, canLook = true, settled = true))
        assertFalse(r.beginForPanel(20_000, zoomed = false, canLook = false, settled = false))
        assertFalse(r.beginForPanel(20_000, zoomed = true, canLook = true, settled = false))
        assertFalse(r.waiting(20_000))
    }

    @Test
    fun looksTakenWhileTheZoomMovesAreDropped() {
        val g = GeometryMemory()
        assertEquals(Outcome.SAME, g.onTree(scope, Look.MOVING, EngineId.DISPLAY_CROP))
        assertEquals(Outcome.SAME, g.onLayer(scope, 0f, 0f, Look.MOVING, EngineId.DISPLAY_CROP, zoom))
        assertNull(g.rect)
    }

    @Test
    fun aRectangleThatIsNoPictureIsDropped() {
        val g = GeometryMemory()
        g.onLayer(PictureRect(-0.5f, 0f, 1.5f, 1f), 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertNull(g.rect)
        // A hair outside the screen is rounding, not a different picture.
        g.onLayer(PictureRect(-0.004f, 0f, 1.003f, 1f), 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        assertEquals(PictureRect.FULL, g.rect)
    }

    // ---- screenshots ----

    @Test
    fun cleanLooksAlwaysCount() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        assertTrue(d.wantsPixels(Look.CLEAN, ZoomSpec.IDENTITY, null))
        val out = d.onPixels(seen(scope), 0, Look.CLEAN, ZoomSpec.IDENTITY, null)
        assertTrue(out.changed)
        assertNull(out.learnedWhole)
        assertEquals(Detected(scope, Detected.Source.PIXELS), d.detected())
    }

    @Test
    fun zoomedLooksCountOnlyWhenScreenshotsAreKnownToStayWhole() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        pixels.steady = scope
        assertTrue(d.wantsPixels(Look.ZOOMED, zoom, true))
        assertTrue(d.onPixels(seen(PictureRect.FULL), 0, Look.ZOOMED, zoom, true).changed)
        assertEquals(PictureRect.FULL, pixels.steady)

        pixels.steady = scope
        assertFalse(d.wantsPixels(Look.ZOOMED, zoom, false))
        assertFalse(d.onPixels(seen(PictureRect.FULL), 0, Look.ZOOMED, zoom, false).changed)
        assertEquals(scope, pixels.steady)
        assertFalse(d.wantsPixels(Look.MOVING, zoom, true))
    }

    @Test
    fun whileUnknownAZoomedLookTeachesButNeverChangesTheMeasurement() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        pixels.steady = scope
        assertTrue(d.wantsPixels(Look.ZOOMED, zoom, null))
        assertNull(d.onPixels(seen(PictureRect.FULL), 0, Look.ZOOMED, zoom, null).learnedWhole)
        assertNull(d.onPixels(seen(PictureRect.FULL), 1_200, Look.ZOOMED, zoom, null).learnedWhole)
        assertTrue(pixels.offered.isEmpty())
        // The bars are still there without the zoom, and gone again with it: that settles it.
        d.onPixels(seen(scope), 5_000, Look.CLEAN, ZoomSpec.IDENTITY, null)
        d.zoomMoved()
        assertNull(d.onPixels(seen(PictureRect.FULL), 9_000, Look.ZOOMED, zoom, null).learnedWhole)
        val out = d.onPixels(seen(PictureRect.FULL), 10_200, Look.ZOOMED, zoom, null)
        assertEquals(false, out.learnedWhole)
        assertFalse(out.changed)
        assertEquals(scope, pixels.steady)
        assertEquals(1, pixels.offered.size)
    }

    @Test
    fun aFilmThatOpensUpWhileLearningTeachesNothingWrong() {
        val d = Detection(TrackerMemory())
        for (t in listOf(0L, 1_200L, 2_400L)) d.onPixels(seen(scope), t, Look.CLEAN, ZoomSpec.IDENTITY, null)
        assertNull(d.onPixels(seen(PictureRect.FULL), 4_000, Look.ZOOMED, zoom, null).learnedWhole)
        assertNull(d.onPixels(seen(PictureRect.FULL), 5_200, Look.ZOOMED, zoom, null).learnedWhole)
        // One un-zoomed look that shows no bars is no proof that the zoom had hidden them.
        d.onPixels(seen(PictureRect.FULL), 6_400, Look.CLEAN, ZoomSpec.IDENTITY, null)
        d.zoomMoved()
        assertFalse(d.wantsPixels(Look.ZOOMED, zoom, null))
        assertNull(d.onPixels(seen(PictureRect.FULL), 8_000, Look.ZOOMED, zoom, null).learnedWhole)
    }

    @Test
    fun blackScreenshotsAfterALoadingPictureLeaveTheAnswerToTheVideoLayer() {
        val d = Detection(TrackerMemory())
        for (t in listOf(0L, 1_200L)) d.onPixels(seen(PictureRect.FULL), t, Look.CLEAN, ZoomSpec.IDENTITY, null)
        d.geometry.onLayer(scope, 1920f, 804f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        val black = FrameReading(null, 0f, dark = true)
        for (n in 2L..12L) d.onPixels(black, n * 1_200L, Look.CLEAN, ZoomSpec.IDENTITY, null)
        assertTrue(d.blind)
        assertEquals(Detected(scope, Detected.Source.GEOMETRY), d.detected())
    }

    @Test
    fun whileUnknownLooksThatShowTheSameBarsTeachThatScreenshotsStayWhole() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        pixels.steady = scope
        d.onPixels(seen(scope), 0, Look.ZOOMED, zoom, null)
        assertEquals(true, d.onPixels(seen(scope), 1_200, Look.ZOOMED, zoom, null).learnedWhole)
    }

    @Test
    fun nothingToLearnWithoutAMeasuredPictureOrWithASmallZoom() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        assertFalse(d.wantsPixels(Look.ZOOMED, zoom, null))
        pixels.steady = PictureRect.FULL
        assertFalse(d.wantsPixels(Look.ZOOMED, zoom, null))
        pixels.steady = scope
        assertFalse(d.wantsPixels(Look.ZOOMED, ZoomSpec(1.05f, 1.05f), null))
        assertNull(d.onPixels(seen(scope), 0, Look.ZOOMED, ZoomSpec(1.05f, 1.05f), null).learnedWhole)
    }

    @Test
    fun learningStopsAfterAFewUselessLooksUntilTheZoomChanges() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        pixels.steady = scope
        repeat(6) { d.onPixels(seen(null), it * 1_200L, Look.ZOOMED, zoom, null) }
        assertFalse(d.wantsPixels(Look.ZOOMED, zoom, null))
        d.zoomMoved()
        assertTrue(d.wantsPixels(Look.ZOOMED, zoom, null))
    }

    @Test
    fun blindPixelsFallBackOnTheVideoSurface() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        pixels.blind = true
        assertNull(d.detected())
        d.geometry.onTree(scope, Look.CLEAN, null)
        assertEquals(Detected(scope, Detected.Source.GEOMETRY), d.detected())
        assertFalse(d.isPreview)
    }

    @Test
    fun barsCannotBeSeenWhenTheScreenIsBlackAndTheVideoFillsItOrIsNowhere() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        assertFalse(d.isUnseen)
        pixels.blind = true
        assertTrue(d.isUnseen)
        assertTrue(d.cannotBeSeen)
        d.geometry.onTree(PictureRect.FULL, Look.CLEAN, null)
        assertTrue(d.isUnseen)
        // A video surface of the film's own shape says where the bars are.
        d.geometry.onTree(scope, Look.CLEAN, null)
        assertFalse(d.isUnseen)
        assertFalse(d.cannotBeSeen)
    }

    @Test
    fun tunneledVideoIsKnownToStayUnseenBeforeTheScreenshotsSaySo() {
        val d = Detection(FakePixels())
        d.geometry.onLayer(PictureRect.FULL, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY, sideband = true)
        assertTrue(d.cannotBeSeen)
        assertFalse(d.isUnseen)
        // The next film in the same app is most likely tunneled too.
        d.reset()
        assertTrue(d.cannotBeSeen)
    }

    @Test
    fun aFilmThatIsGoneTakesItsBarsWithIt() {
        val d = Detection(TrackerMemory())
        for (t in listOf(0L, 1_200L, 2_400L)) d.onPixels(seen(scope), t, Look.CLEAN, ZoomSpec.IDENTITY, null)
        d.geometry.onLayer(PictureRect.FULL, 0f, 0f, Look.CLEAN, null, ZoomSpec.IDENTITY)
        d.filmGone()
        assertNull(d.steady)
        // The place of the video is not touched: that knowledge is what said the film is gone.
        assertEquals(PictureRect.FULL, d.geometry.rect)
    }

    @Test
    fun resetForgetsBothKinds() {
        val pixels = FakePixels()
        val d = Detection(pixels)
        pixels.steady = scope
        d.geometry.onTree(scope, Look.CLEAN, null)
        d.reset()
        assertNull(d.detected())
        assertEquals(1, pixels.resets)
    }

    // ---- the next film without a title ----

    /** A film with bars of 12.8 % is measured on the projected picture. */
    private fun Detection.measureWide(nowMs: Long) {
        var spots = edges.begin(nowMs, zoomed = false)
        while (spots != null) spots = edges.offer(spots.map { if (it.y in 1_281..8_719) 90 else 0 }, nowMs)
    }

    private fun Detection.lookAtLayer(frame: PictureRect?): Boolean {
        geometry.onLayer(frame, 1_920f, 1_080f, Look.CLEAN, EngineId.VIDEO, ZoomSpec.IDENTITY)
        return forgetIfFilmLeft()
    }

    @Test
    fun aSmallTrailerInAMenuEndsTheFilmBeforeIt() {
        val d = Detection(TrackerMemory())
        assertFalse(d.lookAtLayer(PictureRect.FULL))
        d.measureWide(1_000)
        assertTrue(d.edges.found != null)
        assertFalse("the film goes on", d.lookAtLayer(PictureRect.FULL))
        assertTrue(d.edges.found != null)
        val trailer = PictureRect(0.5f, 0.1f, 0.9f, 0.5f)
        assertTrue(d.lookAtLayer(trailer))
        assertNull("its bars must not be put on the next film", d.edges.found)
        assertFalse("said once", d.lookAtLayer(trailer))
        assertFalse(d.lookAtLayer(PictureRect.FULL))
        assertNull(d.edges.found)
        d.measureWide(60_000)
        assertTrue("and the next time again", d.lookAtLayer(trailer))
    }

    @Test
    fun aFilmThatLeavesForAMenuWithoutATrailerIsForgottenToo() {
        val d = Detection(TrackerMemory())
        d.lookAtLayer(PictureRect.FULL)
        d.measureWide(1_000)
        assertFalse("one failed look proves nothing", d.lookAtLayer(null))
        assertTrue(d.edges.found != null)
        assertTrue(d.lookAtLayer(null))
        assertNull(d.edges.found)
    }

    @Test
    fun theNextFilmIsCheckedAlthoughTheFirstUsedUpItsChecks() {
        val checks = StreamChecks()
        assertTrue(checks.isDue(10_000))
        assertTrue(checks.isDue(25_000))
        assertFalse("found nothing twice", checks.isDue(40_000))
        val later = 45 * 60_000L
        assertTrue("not for the rest of the evening", checks.isDue(later))
        assertFalse(checks.isDue(later + 20_000))
        checks.reset()
        assertEquals(0, checks.idle)
        assertTrue("playback started anew", checks.isDue(later + 30_000))
    }

    // ---- a film that opens up under its zoom ----

    private val measured = PictureRect(0f, 0.1281f, 1f, 0.8719f)

}
