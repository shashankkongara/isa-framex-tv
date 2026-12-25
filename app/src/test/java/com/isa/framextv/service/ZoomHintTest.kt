package com.isa.framextv.service

import com.isa.framextv.core.FrameReading
import com.isa.framextv.core.PictureRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomHintTest {

    private val netflix = "com.netflix.ninja"
    private val prime = "com.amazon.amazonvideo.livingroom"
    private val home = "com.google.android.apps.tv.launcherx"
    private val hint = ZoomHint().apply { appChanged(netflix, passingThrough = false) }
    private var now = 1_000L

    private fun black(lit: Float = 0f) = FrameReading(null, 0f, dark = true, lit = lit)

    /** Lets the film run for [ms], looked at every second. Returns how often the hint came. */
    private fun watch(ms: Long = 20_000L, title: String? = null, unseen: Boolean = true, lit: Float = 0f): Int {
        var shown = 0
        val end = now + ms
        while (now < end) {
            hint.looked(black(lit))
            if (hint.due(now, title, unseen, active = true)) shown++
            now += 1_000L
        }
        return shown
    }

    @Test
    fun itComesOnceAfterAFewSeconds() {
        assertEquals(0, watch(ZoomHint.AFTER_MS))
        assertEquals(1, watch())
        assertEquals(0, watch(600_000L))
    }

    @Test
    fun itNeverComesWhereTheBarsCanBeSeen() {
        assertEquals(0, watch(unseen = false))
    }

    @Test
    fun theFilmHasToRunUnseenWithoutABreak() {
        repeat(5) {
            assertEquals(0, watch(ZoomHint.AFTER_MS))
            assertEquals(0, watch(1_000L, unseen = false))
        }
    }

    @Test
    fun aButtonPressStartsTheWaitAgain() {
        repeat(5) {
            assertEquals(0, watch(ZoomHint.AFTER_MS))
            hint.buttonPressed()
        }
        assertEquals(1, watch())
    }

    @Test
    fun aTrailerUnderAMenuIsNoFilm() {
        assertEquals(0, watch(60_000L, lit = 0.04f))
        // The film itself still gets its hint.
        assertEquals(1, watch())
    }

    @Test
    fun subtitlesOnlyPutItOff() {
        assertEquals(0, watch(5_000L, lit = 0.02f))
        assertEquals(1, watch(1_000L))
    }

    @Test
    fun aScreenThatShowsAPictureIsNotClear() {
        hint.due(now, null, unseen = true, active = true)
        hint.looked(FrameReading(PictureRect.FULL, 1f, dark = false))
        assertFalse(hint.due(now + 10_000L, null, unseen = true, active = true))
    }

    @Test
    fun whoeverHasOpenedThePanelIsNotToldAgain() {
        hint.viewerActed()
        assertEquals(0, watch(title = "Dune"))
        assertEquals(0, watch(title = "Arrival"))
        // Another visit is another evening, perhaps with somebody else.
        hint.appChanged(prime, passingThrough = false)
        assertEquals(1, watch())
    }

    @Test
    fun aSystemScreenDoesNotEndTheVisit() {
        assertEquals(1, watch())
        hint.appChanged(home, passingThrough = true)
        // The panel opened over the home screen says nothing about the film.
        hint.appChanged(netflix, passingThrough = false)
        assertEquals(0, watch())
        hint.appChanged(prime, passingThrough = false)
        assertEquals(1, watch())
        hint.appChanged(netflix, passingThrough = false)
        assertEquals(1, watch())
    }

    @Test
    fun openingThePanelOverTheHomeScreenDoesNotCount() {
        hint.appChanged(home, passingThrough = true)
        hint.viewerActed()
        hint.appChanged(netflix, passingThrough = false)
        assertEquals(1, watch())
    }

    @Test
    fun eachFilmWithATitleGetsItsOwn() {
        assertEquals(1, watch(title = "Dune"))
        assertEquals(1, watch(title = "Arrival"))
        assertEquals(0, watch(title = " DUNE "))
    }

    @Test
    fun aTitleThatComesLateOrGoesAwayIsNoNewFilm() {
        assertEquals(1, watch(title = null))
        assertEquals(0, watch(title = "Dune"))
        assertEquals(0, watch(title = null))
        assertEquals(1, watch(title = "Arrival"))
    }

    @Test
    fun aNightInStandbyBeginsANewVisit() {
        assertEquals(1, watch())
        hint.viewerActed()
        now += 8 * 3_600_000L
        assertEquals(1, watch())
    }

    @Test
    fun aLongFilmIsOneVisit() {
        assertEquals(1, watch())
        // Nothing to say, but the film goes on.
        assertEquals(0, watch(3 * 3_600_000L, unseen = false))
        assertEquals(0, watch())
        assertTrue(ZoomHint.SHOW_MS in 3_000L..5_000L)
    }
}
