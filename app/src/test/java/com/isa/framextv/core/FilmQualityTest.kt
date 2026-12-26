package com.isa.framextv.core

import com.isa.framextv.core.FilmQuality.Verdict
import com.isa.framextv.helper.PatientSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FilmQualityTest {

    private val hd = FilmPicture(1280, 720, 24, Hdr.SDR)
    private val fullHd = FilmPicture(1920, 1080, 24, Hdr.SDR)
    private val uhd = FilmPicture(3840, 2160, 24, Hdr.DOLBY_VISION)

    private val watch = QualityWatch().apply { film("app|one") }
    private var now = 1_000L
    private var bytes = 0L

    /** The film plays for [seconds] and comes as [picture], at [mbits]. */
    private fun play(seconds: Int, picture: FilmPicture?, mbits: Int = 8) {
        repeat(seconds / 2) {
            watch.tick(now, true, bytes)
            if (picture != null) watch.saw(now, picture)
            now += 2_000
            bytes += mbits * 250_000L
        }
        watch.tick(now, true, bytes)
    }

    private val verdict get() = watch.quality(now)?.verdict

    @Test
    fun theWidthNamesTheSize() {
        assertEquals(FilmPicture.Size.UHD, uhd.size)
        assertEquals("a wide film without its bars", FilmPicture.Size.UHD, FilmPicture(3840, 1600).size)
        assertEquals("an old film without its bars", FilmPicture.Size.UHD, FilmPicture(2880, 2160).size)
        assertEquals(FilmPicture.Size.QHD, FilmPicture(2560, 1440).size)
        assertEquals(FilmPicture.Size.FULL_HD, FilmPicture(1920, 800).size)
        assertEquals(FilmPicture.Size.HD, FilmPicture(1280, 536).size)
        assertEquals(FilmPicture.Size.SD, FilmPicture(854, 480).size)
    }

    @Test
    fun nothingIsSaidBeforeThePictureIsKnownOrWhileNothingPlays() {
        play(4, null)
        assertNull(watch.quality(now))
        play(4, uhd)
        assertEquals(Verdict.AT_BEST, verdict)
        watch.tick(now, false, bytes)
        assertNull(watch.quality(now))
    }

    @Test
    fun aStreamThatStartsSmallIsClimbing() {
        play(20, hd)
        assertEquals(Verdict.CLIMBING, verdict)
        play(50, fullHd)
        assertEquals("it has just got sharper", Verdict.CLIMBING, verdict)
        play(2, FilmPicture(3840, 1600, 24))
        assertEquals("the width counts", Verdict.AT_BEST, verdict)
    }

    @Test
    fun belowFourKForAMinuteIsSteady() {
        play(58, fullHd)
        assertEquals(Verdict.CLIMBING, verdict)
        play(4, fullHd)
        assertEquals(Verdict.STEADY_BELOW_4K, verdict)
        play(2, uhd)
        assertEquals("better late than never", Verdict.AT_BEST, verdict)
        play(30, fullHd)
        assertEquals("a dip may pass", Verdict.CLIMBING, verdict)
        assertEquals(uhd, watch.quality(now)!!.best)
        play(34, fullHd)
        assertEquals(Verdict.STEADY_BELOW_4K, verdict)
    }

    @Test
    fun aStreamThatWaversBelowFourKIsStillSteady() {
        repeat(4) {
            play(10, fullHd)
            play(10, hd)
        }
        play(2, fullHd)
        assertEquals(Verdict.STEADY_BELOW_4K, verdict)
    }

    @Test
    fun aDipAfterSkippingAheadIsNotCalledAllTheAppGives() {
        play(120, fullHd)
        assertEquals(Verdict.STEADY_BELOW_4K, verdict)
        play(4, FilmPicture(960, 540, 24, Hdr.SDR))
        assertEquals("this film has been sharper", Verdict.CLIMBING, verdict)
        play(4, fullHd)
        assertEquals("back where it was", Verdict.STEADY_BELOW_4K, verdict)
        play(64, hd)
        assertEquals("it stays down", Verdict.STEADY_BELOW_4K, verdict)
    }

    @Test
    fun onlyTimeSpentPlayingCounts() {
        play(40, fullHd)
        watch.tick(now, false, bytes)
        now += 600_000
        play(4, fullHd)
        assertEquals(Verdict.CLIMBING, verdict)
        // The box was asleep between two ticks.
        now += 600_000
        play(4, fullHd)
        assertEquals(Verdict.CLIMBING, verdict)
    }

    @Test
    fun eachFilmHasItsOwnBestAndItsOwnMinute() {
        play(4, uhd)
        watch.film("app|two")
        assertNull("the old picture is not the new film's", watch.quality(now))
        play(64, fullHd)
        assertEquals(fullHd, watch.quality(now)!!.best)
        assertEquals(Verdict.STEADY_BELOW_4K, verdict)
        watch.film("app|one")
        play(4, fullHd)
        assertEquals(uhd, watch.quality(now)!!.best)
        assertEquals("it starts small again", Verdict.CLIMBING, verdict)
    }

    @Test
    fun aStreamThatEndedLeavesNothingBehind() {
        play(64, fullHd)
        watch.gone()
        assertNull(watch.quality(now))
        play(4, fullHd)
        assertEquals(Verdict.CLIMBING, verdict)
    }

    @Test
    fun anAnswerThatFailsToComeIsBridgedForAWhile() {
        play(4, uhd)
        // After a failure the helper asks nothing for a while, and the app asks it every few seconds.
        play((PatientSignal.REST_MS / 1_000).toInt() + 5, null)
        assertEquals(Verdict.AT_BEST, verdict)
        play((QualityWatch.STALE_MS / 1_000).toInt(), null)
        assertNull(watch.quality(now))
    }

    @Test
    fun theKindOfFilmIsKeptUpToDateAtTheSameSize() {
        play(4, uhd.copy(hdr = Hdr.UNKNOWN))
        play(4, uhd)
        assertEquals(Hdr.DOLBY_VISION, watch.quality(now)!!.best.hdr)
    }

    @Test
    fun theStatusKeepsWhatWasSaidUntilAnotherFilmIsOn() {
        val last = LastQuality()
        last.tell("app|#1", "4K", null)
        last.tell("app|#1", null, null)
        assertEquals("paused, or on its way out", "4K", last.line)
        last.tell("app|#1", "HD", "all there is")
        assertEquals("all there is", last.note)
        // Two films without a title in the same app, the second one not in the video chip.
        last.tell("app|#2", null, null)
        assertNull(last.line)
        assertNull(last.note)
    }

    @Test
    fun theRateIsThatOfTheLastHalfMinute() {
        play(8, uhd, mbits = 40)
        assertNull("too early to tell", watch.quality(now)!!.mbits)
        play(20, uhd, mbits = 40)
        assertEquals(40, watch.quality(now)!!.mbits)
        play(60, uhd, mbits = 18)
        assertEquals(18, watch.quality(now)!!.mbits)
        play(60, uhd, mbits = 0)
        assertNull("nothing came in", watch.quality(now)!!.mbits)
    }

    @Test
    fun aCountThatStartsAnewOrIsMissingGivesNoNonsense() {
        val rate = RateMeter()
        rate.add(0, 5_000_000_000)
        rate.add(20_000, 100)
        assertNull(rate.mbits())
        rate.add(40_000, 100 + 25_000_000)
        assertEquals(10, rate.mbits())
        rate.add(42_000, -1)
        assertNull(rate.mbits())
    }
}
