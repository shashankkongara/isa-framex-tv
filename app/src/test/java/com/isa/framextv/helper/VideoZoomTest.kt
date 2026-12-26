package com.isa.framextv.helper

import com.isa.framextv.helper.Projector.Zoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Zooming a film through the video chip, with a stand-in for the chip and for the mark on disk. */
class VideoZoomTest {

    /** A chip that rounds to whole pixels of a 1920x1080 film, as the real one does. */
    private class FakeChip : VideoChip {
        var playing = true
        var shown = FilmRegion.WHOLE
        var stubborn = false
        var broken = false
        val asked = ArrayList<FilmRegion>()

        override fun region(): FilmRegion? {
            if (broken) throw IllegalStateException("the service is gone")
            return if (playing) shown else null
        }

        override fun show(region: FilmRegion) {
            if (broken) throw IllegalStateException("the service is gone")
            asked.add(region)
            if (!playing || stubborn) return
            fun pixels(v: Int, size: Int) = v * size / 10_000 * 10_000 / size
            shown = FilmRegion(pixels(region.x, 1920), pixels(region.y, 1080), pixels(region.width, 1920), pixels(region.height, 1080))
        }
    }

    /** A chip that can also show a film smaller than the screen. */
    private class MovingChip : VideoChip {
        var playing = true
        var part = FilmRegion.WHOLE
        var at = FilmRegion.WHOLE
        val moves = ArrayList<FilmRegion>()
        val parts = ArrayList<FilmRegion>()
        var placeAsked = 0

        override fun region() = part.takeIf { playing }
        override fun show(region: FilmRegion) {
            parts.add(region)
            if (playing) part = region
        }

        override fun place(): FilmRegion? {
            placeAsked++
            return at.takeIf { playing }
        }

        override fun putAt(place: FilmRegion) {
            moves.add(place)
            if (playing) at = place
        }

        /** What the system does when a stream begins. */
        fun streamAnew() {
            part = FilmRegion.WHOLE
            at = FilmRegion.WHOLE
        }
    }

    private class FakeMark : ZoomMark {
        override var isSet = false
        override fun set() {
            isSet = true
        }

        override fun clear() {
            isSet = false
        }
    }

    private val chip = FakeChip()
    private val mark = FakeMark()
    private var now = 0L
    private val film = VideoZoom(chip, mark, nowMs = { now })
    private val scope = Zoom(1.344f, 1.344f, 0.5f, 0.5f)
    private val middle = FilmRegion(1280, 1280, 7440, 7440)

    @Test
    fun aZoomIsTheMiddlePartOfTheFilm() {
        assertEquals(middle, FilmRegion.of(scope))
        assertEquals(FilmRegion.WHOLE, FilmRegion.of(Zoom.IDENTITY))
        // Stretching: the bars go, the sides stay.
        assertEquals(FilmRegion(0, 1280, 10_000, 7440), FilmRegion.of(Zoom(1f, 1.344f, 0.5f, 0.5f)))
        // Moved to the very edge, never past it.
        assertEquals(FilmRegion(1280, 2560, 7440, 7440), FilmRegion.of(Zoom(1.344f, 1.344f, 0.5f, 1f)))
        for (s in listOf(1.001f, 1.04f, 1.333f, 2f, 3.999f, 4f)) for (c in listOf(0f, 0.3f, 1f)) {
            assertTrue(FilmRegion.of(Zoom(s, s, c, 1f - c)).makesSense)
        }
    }

    @Test
    fun aHairIsLeftOutWhileThatIsWanted() {
        film.brim(true)
        assertTrue(chip.shown != FilmRegion.WHOLE)
        assertTrue("nobody sees it", chip.shown.closeTo(FilmRegion.WHOLE))
        assertFalse(film.isZoomed)
        val asked = chip.asked.size
        film.brim(true)
        assertEquals("only once", asked, chip.asked.size)
        film.set(scope)
        film.brim(true)
        assertTrue("a zoom is not disturbed", chip.shown.closeTo(middle))
        film.reset()
        assertTrue(chip.shown != FilmRegion.WHOLE)
        assertTrue(chip.shown.closeTo(FilmRegion.WHOLE))
        assertFalse(mark.isSet)
        // The next film is whole by itself, and a zoom that ends then shows all of it.
        film.brim(false)
        film.set(scope)
        film.reset()
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aFilmThatGoesOnWithoutTheFastPathIsWholeAgain() {
        film.brim(true)
        assertTrue(chip.shown != FilmRegion.WHOLE)
        film.brim(false)
        assertEquals("nothing stays enlarged, however little", FilmRegion.WHOLE, chip.shown)
        val asked = chip.asked.size
        film.brim(false)
        assertEquals("only once", asked, chip.asked.size)
        // A zoom that is on is not disturbed by it.
        film.brim(true)
        film.set(scope)
        film.brim(false)
        assertTrue(chip.shown.closeTo(middle))
        // And with no film there is nothing to ask of the chip.
        film.reset()
        chip.playing = false
        val before = chip.asked.size
        film.brim(false)
        assertEquals(before, chip.asked.size)
    }

    @Test
    fun theNextFilmGetsTheHairAlsoWhenTheLastOneEndedEnlarged() {
        film.set(scope)
        chip.playing = false
        film.reset()
        chip.shown = FilmRegion.WHOLE
        chip.playing = true
        film.brim(true)
        assertTrue(chip.shown != FilmRegion.WHOLE)
        assertTrue(chip.shown.closeTo(FilmRegion.WHOLE))
    }

    @Test
    fun theHairCanBeTakenOffAheadOfTheFirstPicture() {
        chip.playing = false
        assertEquals(false, film.brim(true))
        assertEquals(true, film.brim(true, ahead = true))
        assertEquals(listOf(FilmRegion.BRIM), chip.asked)
    }

    @Test
    fun aFilmThatComesBackIsEnlargedAtItsFirstSight() {
        film.set(scope)
        chip.playing = false
        film.keep()
        assertEquals(VideoZoom.ABSENT_PACE_MS, film.paceMs())
        chip.shown = FilmRegion.WHOLE
        chip.playing = true
        film.keep()
        assertTrue("at once, without a glide", chip.shown.closeTo(middle))
        assertTrue(film.paceMs() > VideoZoom.ABSENT_PACE_MS)
    }

    @Test
    fun aZoomTakenOffWhileTheFilmIsGoneStaysOff() {
        film.set(scope)
        chip.playing = false
        film.keep()
        film.reset()
        chip.shown = FilmRegion.WHOLE
        chip.playing = true
        film.keep()
        assertEquals(FilmRegion.WHOLE, chip.shown)
        now += VideoZoom.ABSENT_MS
        assertTrue(film.paceMs() > VideoZoom.ABSENT_PACE_MS)
    }

    @Test
    fun aZoomGoesOnAndComesOff() {
        assertNull(film.set(scope))
        assertTrue(film.isZoomed)
        assertTrue(mark.isSet)
        assertTrue(chip.shown.closeTo(middle))
        assertNull(film.reset())
        assertFalse(film.isZoomed)
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(mark.isSet)
    }

    @Test
    fun withNoFilmNothingIsWritten() {
        chip.playing = false
        assertEquals(VideoZoom.NO_FILM, film.set(scope))
        assertFalse(film.isZoomed)
        assertFalse(mark.isSet)
        assertTrue(chip.asked.isEmpty())
    }

    @Test
    fun aChipThatTakesNoOrdersIsPutBackAndReported() {
        chip.stubborn = true
        assertNotNull(film.set(scope))
        assertFalse(film.isZoomed)
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aZoomTheChipDroppedIsPutBackAndOneThatIsThereIsLeftAlone() {
        film.set(scope)
        chip.asked.clear()
        assertNull(film.keep())
        assertTrue("nothing to say while it is there", chip.asked.isEmpty())
        // A new film, or a sharper stream of the same one.
        chip.shown = FilmRegion.WHOLE
        assertNull(film.keep())
        assertTrue(chip.shown.closeTo(middle))
        // Paused so long that the film is gone: wait for it.
        chip.playing = false
        assertNull(film.keep())
        assertTrue(film.isZoomed)
    }

    @Test
    fun aZoomIsWatchedCloselyAtFirstAndAfterItWasLost() {
        assertEquals("nothing to watch", VideoZoom.PACE_MS, film.paceMs())
        film.set(scope)
        assertEquals(VideoZoom.CLOSE_PACE_MS, film.paceMs())
        now += VideoZoom.CLOSELY_MS
        assertEquals(VideoZoom.PACE_MS, film.paceMs())
        chip.shown = FilmRegion.WHOLE
        film.keep()
        assertTrue(chip.shown.closeTo(middle))
        assertEquals(VideoZoom.CLOSE_PACE_MS, film.paceMs())
        assertEquals("told to the app: it may be the next film", 1, film.losses)
        film.keep()
        assertEquals(1, film.losses)
        film.reset()
        assertEquals(VideoZoom.PACE_MS, film.paceMs())
    }

    @Test
    fun itCanTellWhetherAFilmRunsThroughTheChip() {
        assertTrue(film.hasFilm())
        chip.playing = false
        assertFalse(film.hasFilm())
        chip.broken = true
        assertTrue("not knowing is not the same as no film", runCatching { film.hasFilm() }.isFailure)
        assertFalse(VideoZoom(chip, mark).hasFilm())
    }

    @Test
    fun aResetThatNobodyNeedsDoesNotTouchTheChip() {
        // The TV may be showing a part of an antenna picture on purpose (overscan).
        chip.shown = FilmRegion(300, 300, 9400, 9400)
        assertNull(film.reset())
        assertNull(film.settle())
        assertTrue(chip.asked.isEmpty())
        // By hand it is what the viewer asked for.
        assertNull(film.reset(force = true))
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aHelperThatWasKilledLeavesAMarkForTheNextOne() {
        film.set(scope)
        // Killed: a new helper starts with a new object and the same disk.
        val next = VideoZoom(chip, mark)
        assertFalse(next.isZoomed)
        assertNull(next.reset())
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(mark.isSet)
    }

    @Test
    fun aFilmThatEndsEnlargedIsMadeUpForWhenTheNextOneStarts() {
        film.set(scope)
        chip.playing = false
        assertNull(film.reset())
        assertFalse(film.isZoomed)
        assertTrue("still owed", mark.isSet)
        assertNull(film.settle())
        assertTrue(mark.isSet)
        // The next film starts and the chip kept the old region.
        chip.playing = true
        assertNull(film.settle())
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(mark.isSet)
        chip.asked.clear()
        assertNull(film.settle())
        assertTrue(chip.asked.isEmpty())
    }

    @Test
    fun waitingForTheNextFilmGetsSlowerAfterAWhile() {
        film.set(scope)
        chip.playing = false
        film.reset()
        var asked = 0
        val counting = object : VideoChip by chip {
            override fun region(): FilmRegion? {
                asked++
                return chip.region()
            }
        }
        val waiting = VideoZoom(counting, mark, nowMs = { now })
        waiting.reset()
        asked = 0
        repeat(600) {
            now += 1_000
            waiting.settle()
        }
        assertTrue("asked $asked times in ten minutes", asked in 60..80)
        chip.playing = true
        now += VideoZoom.SLOW_TRY_MS
        waiting.settle()
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aChipThatCannotBeAskedIsReportedAndTriedAgain() {
        film.set(scope)
        chip.broken = true
        assertTrue(film.keep()!!.contains("cannot be asked"))
        assertTrue(film.reset()!!.contains("cannot be asked"))
        assertFalse(film.isZoomed)
        chip.broken = false
        assertNull(film.settle())
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aDeviceWithoutTheChipIsNotKeptWaiting() {
        chip.broken = true
        assertFalse(film.isAvailable)
        chip.broken = false
        // Its service was only still starting.
        assertTrue(film.isAvailable)
        chip.playing = false
        assertTrue("no film is no reason to call the chip missing", VideoZoom(chip, mark).isAvailable)

        val asleep = object : VideoChip {
            override fun region(): FilmRegion? {
                Thread.sleep(5_000)
                return null
            }

            override fun show(region: FilmRegion) = Unit
        }
        val slow = VideoZoom(asleep, mark, probeMs = 50)
        val from = System.nanoTime()
        assertFalse(slow.isAvailable)
        assertFalse("a second look does not pile up behind the first", slow.isAvailable)
        assertTrue((System.nanoTime() - from) / 1_000_000 < 2_000)
    }

    @Test
    fun aServiceThatStopsAnsweringHoldsNobodyUp() {
        val awake = CountDownLatch(1)
        var hangs = false
        val hanging = object : VideoChip {
            override fun region(): FilmRegion? {
                if (hangs) awake.await()
                return chip.region()
            }

            override fun show(region: FilmRegion) = chip.show(region)
        }
        val timed = VideoZoom(TimedChip(hanging, limitMs = 500), mark, nowMs = { now })
        assertNull(timed.set(scope))
        hangs = true
        val done = CountDownLatch(1)
        thread(isDaemon = true) {
            // The heartbeat, the watchdog's question, and the order that ends the zoom.
            val said = listOf(timed.keep(), if (timed.isZoomed) null else "lost", timed.reset())
            if (said[0]!!.contains("does not answer") && said[1] == null && said[2] != null && !timed.isZoomed) done.countDown()
        }
        assertTrue("held up, or not told", done.await(10, TimeUnit.SECONDS))
        assertTrue("still owed", mark.isSet)
        // The service comes back to life, and the film is put back.
        hangs = false
        awake.countDown()
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (mark.isSet && System.nanoTime() < until) {
            now += VideoZoom.SLOW_TRY_MS
            timed.settle()
            Thread.sleep(5)
        }
        assertFalse(mark.isSet)
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aZoomThatComesBackAfterAResetByHandLeavesItsMarkAgain() {
        film.set(scope)
        // tools/reset-zoom.sh: another process, the same disk and the same chip.
        assertNull(VideoZoom(chip, mark).reset(force = true))
        assertFalse(mark.isSet)
        assertNull(film.keep())
        assertTrue(chip.shown.closeTo(middle))
        // Killed now, the next helper must know.
        assertNull(VideoZoom(chip, mark).reset())
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aResetByHandHasNothingToDoWhereThereIsNoChip() {
        chip.broken = true
        assertNull(film.reset(force = true))
        // With a mark there was a chip, and a film that may still be enlarged.
        mark.set()
        assertNotNull(film.reset(force = true))
    }

    @Test
    fun aZoomRefusedBetweenTwoFilmsIsStillTakenOffTheNextOne() {
        film.set(scope)
        chip.playing = false
        assertEquals(VideoZoom.NO_FILM, film.set(scope))
        chip.playing = true
        // The app is still there and asks again in time: the film does not jump.
        chip.asked.clear()
        now += 2_000
        assertNull(film.settle())
        assertTrue(chip.asked.isEmpty())
        assertNull(film.set(scope))
        now += VideoZoom.SLOW_TRY_MS
        assertNull(film.settle())
        assertTrue(chip.shown.closeTo(middle))
        // This time the app goes away after the refusal.
        chip.playing = false
        film.set(scope)
        chip.playing = true
        now += VideoZoom.SLOW_TRY_MS
        assertNull(film.settle())
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(mark.isSet)
    }

    @Test
    fun numbersThatAreNoRegionAreRecognised() {
        assertTrue(FilmRegion.WHOLE.makesSense)
        assertTrue(FilmRegion(1276, 1277, 7437, 7435).makesSense)
        assertFalse(FilmRegion(0, 0, 0, 0).makesSense)
        assertFalse(FilmRegion(-3, 0, 10_000, 10_000).makesSense)
        assertFalse(FilmRegion(5_000, 0, 9_000, 10_000).makesSense)
        assertFalse(FilmRegion(0, 0, 1920, 108_000).makesSense)
    }

    // -- gliding --

    /** A film whose glide runs right away, with a clock that moves by the naps. */
    private fun gliding(onNap: (VideoZoom) -> Unit = {}): VideoZoom {
        lateinit var zoom: VideoZoom
        zoom = VideoZoom(chip, mark, nowMs = { now }, nap = { now += it; onNap(zoom) }, aside = { it() })
        return zoom
    }

    @Test
    fun aFilmGrowsInManySmallStepsFromItsCentre() {
        val film = gliding()
        assertNull(film.set(scope, 900))
        val steps = chip.asked
        assertTrue("${steps.size} steps", steps.size in 50..60)
        assertEquals(FilmRegion.of(scope), steps.last())
        for ((a, b) in steps.zipWithNext()) {
            assertTrue("never back", b.width <= a.width)
            assertTrue("no jump: $a $b", a.width - b.width < 200)
        }
        for (step in steps) assertTrue("off centre: $step", kotlin.math.abs(10_000 - step.width - 2 * step.x) <= 2 && kotlin.math.abs(10_000 - step.height - 2 * step.y) <= 2)
        assertTrue(film.isZoomed)
        assertTrue(mark.isSet)
        film.keep()
        assertEquals("the glide is no loss", 0, film.losses)
    }

    @Test
    fun itShrinksTheSameWayAndIsThenReallyOff() {
        val film = gliding()
        film.set(scope)
        chip.asked.clear()
        assertNull(film.reset(durationMs = 300))
        assertTrue(chip.asked.size in 15..22)
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(film.isZoomed)
        assertFalse(mark.isSet)
    }

    @Test
    fun aNewRequestTakesOverFromWhereTheFilmIs() {
        var naps = 0
        val film = gliding { if (++naps == 10) it.reset() }
        film.set(scope, 900)
        assertEquals("not a step after it", 10, naps)
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(film.isZoomed)
        assertFalse(mark.isSet)
    }

    @Test
    fun nobodyInterferesWithAGlide() {
        val film = gliding {
            it.keep()
            it.settle()
            assertTrue("still to be taken off should this process end", it.isZoomed)
        }
        film.set(scope, 300)
        film.reset(durationMs = 300)
        assertEquals(0, film.losses)
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(film.isZoomed)
    }

    @Test
    fun aFilmThatEndsOnTheWayIsPutBackLater() {
        var naps = 0
        val film = gliding { if (++naps == 5) chip.broken = true }
        film.set(scope)
        film.reset(durationMs = 300)
        assertTrue("remembered", mark.isSet)
        chip.broken = false
        now += VideoZoom.SLOW_TRY_MS
        film.settle()
        assertEquals(FilmRegion.WHOLE, chip.shown)
        assertFalse(mark.isSet)
        naps = 0
        film.set(scope, 900)
        chip.broken = false
        film.keep()
        assertTrue("and a zoom gets there after all", chip.shown.closeTo(FilmRegion.of(scope)))
    }

    @Test
    fun theNextFilmThatStartsOnTheWayIsToldToTheApp() {
        var naps = 0
        val film = gliding {
            naps++
            if (naps == 20) chip.playing = false
            // The next film: the system shows it whole.
            if (naps == 30) {
                chip.playing = true
                chip.shown = FilmRegion.WHOLE
            }
        }
        assertNull(film.set(scope, 900))
        assertEquals(1, film.losses)
        assertEquals(FilmRegion.of(scope), chip.asked.last())
        film.keep()
        assertEquals("told once", 1, film.losses)
    }

    @Test
    fun aFilmThatIsAwayWhenTheGlideEndsGetsItsZoomWhenItIsBack() {
        var naps = 0
        val film = gliding { if (++naps == 20) chip.playing = false }
        assertNull(film.set(scope, 900))
        assertNull(film.keep())
        assertEquals(0, film.losses)
        chip.playing = true
        chip.shown = FilmRegion.WHOLE
        assertNull(film.keep())
        assertTrue(chip.shown.closeTo(middle))
        assertEquals(1, film.losses)
    }

    @Test
    fun aGlideThatFailsJustBeforeItsEndLeavesNoLineOfTheBars() {
        var naps = 0
        val film = gliding { if (++naps == 50) chip.broken = true }
        assertNull(film.set(scope, 900))
        chip.broken = false
        assertTrue("so close that it does not count as lost", chip.asked.last().closeTo(middle))
        assertTrue(chip.asked.last() != middle)
        assertNull(film.keep())
        assertEquals(middle, chip.asked.last())
        assertEquals(0, film.losses)
        chip.asked.clear()
        film.keep()
        assertTrue("once is enough", chip.asked.isEmpty())
    }

    @Test
    fun theCurveIsThatOfTheExtension() {
        assertEquals(0f, SoftLanding.at(0f), 0f)
        assertEquals(1f, SoftLanding.at(1f), 0f)
        // Values of cubic-bezier(.22, .61, .36, 1) as a browser has them.
        assertTrue("fast at first", SoftLanding.at(0.25f) > 0.5f)
        assertTrue("and soft at the end", SoftLanding.at(0.8f) > 0.96f)
        for (i in 1..100) assertTrue(SoftLanding.at(i / 100f) >= SoftLanding.at((i - 1) / 100f))
    }

    private val mover = MovingChip()
    private val small = Zoom(1f, 1f, 0.5f, 0.5f, 0.9f)
    private val ninety = FilmRegion(500, 500, 9000, 9000)
    private fun moving(aside: (() -> Unit) -> Unit = { it() }) =
        VideoZoom(mover, mark, nowMs = { now }, nap = { now += it }, aside = aside).also { assertTrue(it.isAvailable) }

    @Test
    fun aFilmIsShownSmallerAndComesBack() {
        val film = moving()
        assertTrue(film.canShrink)
        assertNull(film.set(small))
        assertEquals(ninety, mover.at)
        assertEquals("nothing is cut off", FilmRegion.WHOLE, mover.part)
        assertTrue(film.isZoomed)
        assertTrue(mark.isSet)
        assertNull(film.reset())
        assertEquals(FilmRegion.WHOLE, mover.at)
        assertFalse(film.isZoomed)
        assertFalse(mark.isSet)
    }

    @Test
    fun theSmallestStepIsTakenAndTakenBack() {
        val film = moving()
        for (step in listOf(Zoom(1f, 1f, 0.5f, 0.5f, 0.99f), Zoom(1.01f, 1.01f, 0.5f, 0.5f))) {
            assertNull(film.set(step, 300L))
            assertTrue(mover.at != FilmRegion.WHOLE || mover.part != FilmRegion.WHOLE)
            assertNull(film.keep())
            assertEquals(0, film.losses)
            film.reset(durationMs = 300L)
            assertEquals(FilmRegion.WHOLE, mover.at)
            assertEquals(FilmRegion.WHOLE, mover.part)
        }
    }

    @Test
    fun aChipThatOnlyEnlargesIsNeverAskedToMoveAFilm() {
        assertTrue(film.isAvailable)
        assertFalse(film.canShrink)
        assertNotNull(film.set(small))
        assertFalse(film.isZoomed)
        assertFalse(mark.isSet)
        assertNull(film.set(scope))
        assertNull(film.reset())
        assertEquals(FilmRegion.WHOLE, chip.shown)
    }

    @Test
    fun aPlainZoomLeavesThePlaceAlone() {
        val film = moving()
        mover.placeAsked = 0
        film.set(scope, 900L)
        film.keep()
        film.reset(durationMs = 300L)
        assertEquals(0, mover.placeAsked)
        assertTrue(mover.moves.isEmpty())
    }

    @Test
    fun aGlideFromLargerToSmallerMovesBothSmoothly() {
        val film = moving()
        film.set(scope)
        film.set(small, 300L)
        assertEquals(ninety, mover.at)
        assertEquals(FilmRegion.WHOLE, mover.part)
        assertTrue(mover.moves.size > 10)
        assertTrue("never bigger on the way", mover.moves.zipWithNext().all { (a, b) -> b.width <= a.width })
        // From one small size to the next the film itself is not touched.
        mover.parts.clear()
        film.set(Zoom(1f, 1f, 0.5f, 0.5f, 0.8f), 300L)
        assertTrue(mover.parts.isEmpty())
        assertEquals(FilmRegion(1000, 1000, 8000, 8000), mover.at)
    }

    @Test
    fun aStreamThatBeginsAnewIsMadeSmallerAgain() {
        val film = moving()
        film.set(small)
        mover.streamAnew()
        assertNull(film.keep())
        assertEquals(ninety, mover.at)
        assertEquals(1, film.losses)
        film.keep()
        assertEquals(1, film.losses)
    }

    @Test
    fun aStreamThatBeginsAnewDuringTheGlideArrivesAllTheSame() {
        var steps = 0
        val film = VideoZoom(mover, mark, nowMs = { now }, nap = {
            now += it
            if (++steps == 10) mover.streamAnew()
        }, aside = { it() })
        assertTrue(film.isAvailable)
        film.set(Zoom(1.344f, 1.344f, 0.5f, 0.5f))
        film.set(Zoom(1.344f, 1.344f, 0.5f, 0.5f, 0.8f), 300L)
        assertEquals(middle, mover.part)
        assertEquals(FilmRegion(1000, 1000, 8000, 8000), mover.at)
    }

    @Test
    fun theNextHelperPutsASmallFilmBack() {
        moving().set(small)
        assertTrue(mark.isSet)
        // Before it has even looked for the chip, as at its start.
        val next = VideoZoom(mover, mark, nowMs = { now })
        assertNull(next.reset())
        assertEquals(FilmRegion.WHOLE, mover.at)
        assertFalse(mark.isSet)
    }

    @Test
    fun theHairStaysOffWhileAFilmIsSmaller() {
        val film = moving()
        film.brim(true)
        film.set(small)
        assertEquals(FilmRegion.BRIM, mover.part)
        mover.streamAnew()
        film.brim(true)
        assertEquals("a film that comes on smaller gets it too", FilmRegion.BRIM, mover.part)
        film.keep()
        assertEquals(ninety, mover.at)
        film.reset()
        assertEquals(FilmRegion.BRIM, mover.part)
        assertEquals(FilmRegion.WHOLE, mover.at)
    }

    @Test
    fun theHairIsWrittenAheadOfTheFirstPictureOfASmallerFilmToo() {
        val film = moving()
        film.set(small)
        mover.streamAnew()
        mover.playing = false
        mover.parts.clear()
        assertFalse(film.brim(true))
        assertTrue(mover.parts.isEmpty())
        assertTrue(film.brim(true, ahead = true))
        assertEquals(listOf(FilmRegion.BRIM), mover.parts)
    }
}
