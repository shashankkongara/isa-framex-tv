package com.isa.framextv.service

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.Hdr
import com.isa.framextv.service.DolbyGate.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class DolbyGateTest {
    private var on = true
    private var now = 1_000L
    private var smooth = false
    private val gate = DolbyGate(isOn = { on }, isSmooth = { smooth })

    private fun dolby(width: Int, height: Int, fast: Boolean? = false) = FilmPicture(width, height, 24, Hdr.DOLBY_VISION, fast)
    private val coarse = dolby(960, 540)
    private val fine = dolby(2560, 1440)
    private val sharp = dolby(3840, 2160)

    /**
     * The helper's answer, a while later. A film at full sharpness is seen twice, as it is in use: the
     * second time after the moment that the projector's service needs for a step.
     */
    private fun sees(picture: FilmPicture?, afterMs: Long = 2_500) {
        now += afterMs
        gate.saw(now, runs = true, picture = picture)
        if (picture?.size == FilmPicture.Size.UHD) {
            now += DolbyGate.STEP_REST_MS
            gate.saw(now, runs = true, picture = picture)
        }
    }

    private fun step(wants: Boolean = true, zoomed: Boolean = false, calm: Boolean = true) = gate.step(now, wants, zoomed, calm)

    @Test
    fun otherFilmsAreEnlargedAsEver() {
        assertEquals("nothing runs through the chip", Step.FREE, step())
        sees(FilmPicture(960, 540, 24, Hdr.HDR10_PLUS))
        assertEquals(Step.FREE, step())
        sees(FilmPicture(3840, 2160, 60, Hdr.SDR))
        assertEquals(Step.FREE, step())
    }

    @Test
    fun switchedOffItStandsInNobodysWay() {
        on = false
        sees(coarse)
        assertEquals(Step.FREE, step())
    }

    @Test
    fun choosingSmoothMotionTakesTheFilmOffTheFastPathOnce() {
        sees(sharp.copy(fastPath = true))
        assertEquals(Step.FREE, step(zoomed = true))
        on = false
        smooth = true
        assertEquals("not just after a button or on a paused film", Step.FREE, step(zoomed = true, calm = false))
        assertEquals("still looked after", true, gate.isConcerned)
        assertEquals(Step.RETREAT, step(zoomed = true))
        gate.began()
        assertEquals(Step.HOLD, step())
        gate.ended(now, fast = false, ok = true)
        assertEquals("enlarged on the usual path", Step.FREE, step())
        sees(sharp)
        assertEquals(Step.FREE, step(zoomed = true))
        assertEquals(false, gate.isConcerned)
    }

    @Test
    fun aRefusedWayBackIsNotTriedForEver() {
        sees(sharp.copy(fastPath = true))
        on = false
        smooth = true
        repeat(DolbyGate.MAX_FAILURES) {
            assertEquals(Step.RETREAT, step(zoomed = true))
            gate.began()
            gate.ended(now, fast = true, ok = false)
            assertEquals("not at once again", Step.FREE, step(zoomed = true))
            now += 60_000
        }
        assertEquals(Step.FREE, step(zoomed = true))
    }

    @Test
    fun withSmoothMotionChosenAFilmIsEnlargedAtAnySize() {
        on = false
        smooth = true
        sees(coarse)
        assertEquals(Step.FREE, step())
        sees(sharp)
        assertEquals(Step.FREE, step(zoomed = true))
    }

    @Test
    fun goingBackToNoStripsBringsTheFastPath() {
        on = false
        smooth = true
        sees(sharp)
        assertEquals(Step.FREE, step(zoomed = true))
        on = true
        smooth = false
        gate.tryAgain()
        assertEquals(Step.ADVANCE, step(zoomed = true))
    }

    @Test
    fun aCoarseFilmKeepsItsBars() {
        sees(coarse)
        assertEquals(Step.WAIT, step())
        // Disney+ took 10 to 19 s to leave this size. A film that never does is never enlarged.
        repeat(200) { sees(coarse) }
        assertEquals(Step.WAIT, step())
    }

    @Test
    fun fullSharpnessIsSettledAtOnce() {
        sees(coarse)
        sees(sharp)
        assertEquals(Step.ADVANCE, step())
        assertEquals("not while a button was just pressed: a pause may follow", Step.WAIT, step(calm = false))
        assertEquals("a film without bars needs nothing", Step.FREE, step(wants = false))
    }

    @Test
    fun fullSharpnessCountsAMomentAfterItHasCome() {
        sees(coarse)
        now += 1_000
        gate.saw(now, runs = true, picture = sharp)
        assertEquals("the projector's service is busy with the step", Step.WAIT, step())
        now += DolbyGate.STEP_REST_MS
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun aStepBelowFullSharpnessWaitsForTheNextOne() {
        sees(coarse)
        sees(fine)
        assertEquals("the step to full sharpness came 6 to 9 s later", Step.WAIT, step())
        sees(fine, afterMs = DolbyGate.QUIET_MS - 3_000)
        assertEquals(Step.WAIT, step())
        sees(sharp, afterMs = 1_000)
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun aFilmThatStaysBelowFullSharpnessIsEnlargedAfterAQuietWhile() {
        sees(coarse)
        sees(dolby(1920, 1080))
        assertEquals(Step.WAIT, step())
        sees(dolby(1920, 1080), afterMs = DolbyGate.QUIET_MS)
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun everyStepBeginsTheQuietWhileAnew() {
        sees(dolby(1280, 720))
        sees(dolby(1280, 720), afterMs = DolbyGate.QUIET_MS - 1_000)
        sees(dolby(1920, 1080), afterMs = 500)
        sees(dolby(1920, 1080), afterMs = 2_000)
        assertEquals(Step.WAIT, step())
        sees(dolby(1920, 1080), afterMs = DolbyGate.QUIET_MS)
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun whileTheChangeIsMadeNothingElseHappens() {
        sees(sharp)
        assertEquals(Step.ADVANCE, step())
        gate.began()
        assertEquals(Step.HOLD, step())
        assertEquals(Step.HOLD, step(wants = false, zoomed = true))
        gate.ended(now, fast = true, ok = true)
        assertEquals(Step.FREE, step(zoomed = true))
        assertEquals(true, gate.isFast)
    }

    @Test
    fun anAnswerFromBeforeTheChangeIsNotBelieved() {
        sees(sharp)
        gate.began()
        gate.ended(now, fast = true, ok = true)
        // Asked before the path was turned on, answered after.
        sees(sharp, afterMs = 500)
        assertEquals(Step.FREE, step(zoomed = true))
        sees(sharp.copy(fastPath = true), afterMs = DolbyGate.TRUST_AGAIN_MS)
        assertEquals(Step.FREE, step(zoomed = true))
    }

    @Test
    fun aPathThatIsLostUnderAnEnlargedFilmIsFetchedAgainBehindTheCover() {
        sees(sharp)
        gate.began()
        gate.ended(now, fast = true, ok = true)
        sees(sharp.copy(fastPath = true), afterMs = DolbyGate.TRUST_AGAIN_MS)
        // The projector left the path by itself.
        sees(sharp, afterMs = 60_000)
        assertEquals(Step.ADVANCE, step(zoomed = true))
        assertEquals("not on a paused film", Step.HOLD, step(zoomed = true, calm = false))
    }

    @Test
    fun aFilmOnTheFastPathFromItsFirstPictureIsFree() {
        // Netflix: the helper caught its start.
        sees(dolby(1920, 1080, fast = true))
        assertEquals(Step.FREE, step())
        assertEquals(Step.FREE, step(zoomed = true))
    }

    @Test
    fun aFilmThatTurnsCoarseAgainGoesBackTheSameWay() {
        sees(sharp)
        gate.began()
        gate.ended(now, fast = true, ok = true)
        sees(sharp.copy(fastPath = true), afterMs = DolbyGate.TRUST_AGAIN_MS)
        sees(coarse.copy(fastPath = true))
        assertEquals("on the fast path it flickers now", Step.RETREAT, step(zoomed = true))
        assertEquals(Step.HOLD, step(zoomed = true, calm = false))
        gate.began()
        gate.ended(now, fast = false, ok = true)
        assertEquals(Step.WAIT, step())
        sees(sharp, afterMs = 20_000)
        assertEquals("and forward again once it is fine", Step.ADVANCE, step())
    }

    @Test
    fun aRefusedPathLeavesTheBarsAndIsTriedAgainLater() {
        sees(sharp)
        gate.began()
        gate.ended(now, fast = false, ok = false)
        assertEquals(Step.WAIT, step())
        assertEquals(1, gate.refusals)
        sees(sharp, afterMs = DolbyGate.RETRY_MS)
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun aPathThatIsNotToBeHadIsNotAskedForEver() {
        sees(sharp)
        repeat(DolbyGate.MAX_FAILURES) {
            assertEquals(Step.ADVANCE, step())
            gate.began()
            gate.ended(now, fast = false, ok = false)
            sees(sharp, afterMs = DolbyGate.RETRY_MS)
        }
        assertEquals("the film keeps its bars", Step.WAIT, step())
        assertEquals("and never a zoom with a shade", Step.RETREAT, step(zoomed = true))
        assertEquals(DolbyGate.MAX_FAILURES, gate.refusals)
        gate.tryAgain()
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun theNextFilmBeginsAnew() {
        sees(sharp)
        repeat(DolbyGate.MAX_FAILURES) {
            gate.began()
            gate.ended(now, fast = false, ok = false)
        }
        gate.saw(now, runs = false, picture = null)
        assertEquals(Step.FREE, step())
        sees(coarse)
        assertEquals(Step.WAIT, step())
        sees(sharp)
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun aPathThatDoesNotStayIsNotFetchedForEver() {
        sees(sharp)
        repeat(DolbyGate.MAX_FAILURES) {
            assertEquals(Step.ADVANCE, step(zoomed = it > 0))
            gate.began()
            gate.ended(now, fast = true, ok = true)
            // The projector says a while later that the film is on the usual path all the same.
            sees(sharp, afterMs = DolbyGate.TRUST_AGAIN_MS)
            sees(sharp, afterMs = DolbyGate.RETRY_MS)
        }
        assertEquals("no fourth loading screen: the bars come back", Step.RETREAT, step(zoomed = true))
        assertEquals(Step.WAIT, step())
        assertEquals(DolbyGate.MAX_FAILURES, gate.refusals)
    }

    @Test
    fun aViewerWhoChoseTheModeGameKeepsThePath() {
        sees(coarse.copy(fastPath = true))
        assertEquals(Step.RETREAT, step())
        gate.began()
        gate.ended(now, fast = false, ok = true)
        // The projector keeps the path in that mode, and flickers by itself.
        sees(coarse.copy(fastPath = true), afterMs = DolbyGate.TRUST_AGAIN_MS)
        assertEquals("asked once, and no more", Step.FREE, step())
        sees(sharp.copy(fastPath = true))
        assertEquals(Step.FREE, step())
    }

    @Test
    fun anAnswerThatDoesNotTellThePathChangesNothing() {
        sees(sharp)
        gate.began()
        gate.ended(now, fast = true, ok = true)
        sees(sharp.copy(fastPath = null), afterMs = DolbyGate.TRUST_AGAIN_MS)
        assertEquals(Step.FREE, step(zoomed = true))
        assertEquals(true, gate.isFast)
    }

    @Test
    fun aChangeThatWasGivenUpIsNoFaultOfTheProjector() {
        sees(sharp)
        assertEquals(Step.ADVANCE, step())
        gate.began()
        // The viewer pressed a button while the loading screen came.
        gate.cancelled(now)
        assertEquals(0, gate.refusals)
        assertEquals("not at once again", Step.WAIT, step())
        sees(sharp, afterMs = DolbyGate.AGAIN_MS)
        assertEquals(Step.ADVANCE, step())
    }

    @Test
    fun newsAboutTheFilmIsToldOnce() {
        assertEquals("a film began", true, gate.saw(now, runs = true, picture = null))
        assertEquals(false, gate.saw(now, runs = true, picture = null))
        assertEquals(true, gate.saw(now, runs = true, picture = coarse))
        assertEquals(false, gate.saw(now, runs = true, picture = coarse))
        assertEquals("finer", true, gate.saw(now, runs = true, picture = sharp))
        assertEquals("another path", true, gate.saw(now, runs = true, picture = sharp.copy(fastPath = true)))
        assertEquals(false, gate.saw(now, runs = true, picture = sharp.copy(fastPath = true)))
        assertEquals("a slow answer says nothing", false, gate.saw(now, runs = true, picture = null))
        assertEquals("it ended", true, gate.saw(now, runs = false, picture = null))
        assertEquals(false, gate.saw(now, runs = false, picture = null))
    }

    @Test
    fun onlyDolbyVisionFilmsAreAskedAboutOften() {
        assertEquals(false, gate.isConcerned)
        sees(null)
        assertEquals("it may be one", true, gate.isConcerned)
        sees(coarse)
        assertEquals(true, gate.isConcerned)
        sees(FilmPicture(3840, 2160, 24, Hdr.HDR10_PLUS))
        assertEquals(false, gate.isConcerned)
        sees(sharp)
        on = false
        assertEquals(false, gate.isConcerned)
    }

    @Test
    fun aFilmWhoseKindIsNotToldYetWaitsAMoment() {
        sees(null)
        assertEquals("it may be Dolby Vision", Step.WAIT, step())
        assertEquals("what is enlarged already stays", Step.FREE, step(zoomed = true))
        sees(null, afterMs = DolbyGate.UNKNOWN_MS)
        assertEquals("but not for ever", Step.FREE, step())
        sees(coarse)
        assertEquals(Step.WAIT, step())
        // A slow answer in the middle of a film changes nothing.
        sees(null)
        assertEquals(Step.WAIT, step())
    }
}
