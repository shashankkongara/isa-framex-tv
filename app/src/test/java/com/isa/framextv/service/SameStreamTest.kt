package com.isa.framextv.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SameStreamTest {

    private val film = StreamLayer("hwc 218", 16f / 9f)
    private val next = StreamLayer("hwc 227", 16f / 9f)

    /** A film whose bars were measured on [layer] at 10 s, and that has run undisturbed since. */
    private fun running(layer: StreamLayer? = film) = SameStream().apply {
        playbackStarted(1_000, zoomed = false)
        onLayer(layer, 2_000, playing = true)
        measured()
    }

    @Test
    fun aFilmThatIsAdoptedMayHaveANewLayer() {
        val s = running()
        s.streamAnew(12_000, playing = true)
        s.adopt()
        assertFalse(s.isWaiting)
        assertNull(s.onLayer(next, 20_000, playing = true))
        assertFalse("it gets sharper", s.streamAnew(30_000, playing = true))
        assertEquals("its own layer now", false, s.onLayer(next, 31_000, playing = true))
    }

    @Test
    fun aSharperPictureInTheSameLayerLeavesTheZoomAlone() {
        val s = running()
        // Streams get sharper several times, and the news of the next step may come before the look.
        for (at in listOf(12_000L, 14_500L, 40_000L)) assertFalse(s.streamAnew(at, playing = true))
        assertTrue(s.isWaiting)
        assertEquals(false, s.onLayer(film, 41_200, playing = true))
        assertFalse(s.isWaiting)
        assertFalse(s.isOverdue(60_000))
        assertNull("nothing left to settle", s.onLayer(film, 47_000, playing = true))
        assertFalse(s.streamAnew(90_000, playing = true))
        assertEquals("the shape may differ by a hair", false, s.onLayer(film.copy(aspect = 1.79f), 91_000, playing = true))
    }

    @Test
    fun aNewLayerIsTheNextFilm() {
        val s = running()
        assertFalse(s.streamAnew(100_000, playing = true))
        assertEquals(true, s.onLayer(next, 101_200, playing = true))
        s.measured()
        assertFalse("its own quality steps are known as such", s.streamAnew(130_000, playing = true))
        assertEquals(false, s.onLayer(next, 131_200, playing = true))
    }

    @Test
    fun theNewLayerMayBeSeenBeforeTheNews() {
        val s = running()
        assertNull(s.onLayer(next, 99_000, playing = true))
        assertFalse(s.streamAnew(100_000, playing = true))
        assertEquals(true, s.onLayer(next, 101_200, playing = true))
    }

    @Test
    fun aLookFromBeforeTheNewsSettlesNothing() {
        val s = running()
        s.streamAnew(100_000, playing = true)
        assertNull("it may still show the last film's layer", s.onLayer(film, 99_900, playing = true))
        assertTrue(s.isWaiting)
        assertEquals(true, s.onLayer(next, 101_200, playing = true))
    }

    @Test
    fun theNextFilmInTheSameLayerIsCheckedBecausePlaybackStartedAnew() {
        // As YouTube does it: the sound stops, starts again, and then comes the news.
        val s = running()
        assertFalse(s.playbackStarted(100_000, zoomed = true))
        assertTrue(s.streamAnew(101_600, playing = true))
        // The picture came first and the sound after it.
        val other = running()
        other.streamAnew(100_000, playing = true)
        assertTrue(other.playbackStarted(100_400, zoomed = true))
        // Neither is on yet.
        assertTrue(running().streamAnew(100_000, playing = false))
        val silent = running().apply { streamAnew(100_000, playing = true) }
        assertEquals(true, silent.onLayer(film, 101_200, playing = false))
    }

    @Test
    fun afterAPauseTheSameFilmGoesOn() {
        val s = running()
        assertFalse(s.playbackStarted(100_000, zoomed = true))
        // Its stream did not begin anew then, so this is only a sharper picture.
        assertFalse(s.streamAnew(100_000 + SameStream.START_MS, playing = true))
        assertEquals(false, s.onLayer(film, 117_000, playing = true))
        // While no zoom is on nobody notices a stream that begins anew.
        s.playbackStarted(200_000, zoomed = false)
        assertTrue(s.streamAnew(260_000, playing = true))
    }

    @Test
    fun aTrailerAndItsFilmInOneLayerAreToldByTheirShape() {
        val s = running(StreamLayer("hwc 218", 1_920f / 800f))
        s.streamAnew(100_000, playing = true)
        assertEquals(true, s.onLayer(film, 101_200, playing = true))
    }

    @Test
    fun whereTheLayerIsNotKnownEveryNewStreamIsChecked() {
        assertTrue(running(layer = null).streamAnew(100_000, playing = true))
        assertTrue("nothing was measured yet", SameStream().streamAnew(1_000, playing = true))
        val s = running()
        s.reset()
        assertTrue(s.streamAnew(100_000, playing = true))
    }

    @Test
    fun oneLookThatShowsNothingIsRepeatedButNotForEver() {
        val s = running()
        s.streamAnew(100_000, playing = true)
        assertNull(s.onLayer(null, 101_200, playing = true))
        assertEquals(false, s.onLayer(film, 102_400, playing = true))
        s.streamAnew(200_000, playing = true)
        s.streamAnew(202_500, playing = true)
        assertNull(s.onLayer(null, 203_600, playing = true))
        assertFalse(s.isOverdue(204_000))
        assertTrue("more news does not make the wait longer", s.isOverdue(205_000))
        assertFalse("said once", s.isOverdue(206_000))
    }

    @Test
    fun aLayerThatIsSeenAfterMeasuringOwnsTheBarsToo() {
        val s = running(layer = null)
        s.onLayer(film, 11_000, playing = true)
        assertFalse(s.streamAnew(60_000, playing = true))
        assertEquals(false, s.onLayer(film, 61_200, playing = true))
        assertEquals("hwc 218", s.known)
    }

    @Test
    fun theNextFilmInTheSameLayerIsHeardWhereTheAppSaysItPlaysAllAlong() {
        // Netflix and Prime Video: the session says "playing" while the next film loads, in silence.
        fun heard() = running().apply { assertFalse(sound(true, 11_000, zoomed = true)) }
        val before = heard()
        assertFalse(before.sound(false, 100_000, zoomed = true))
        assertFalse(before.sound(true, 101_000, zoomed = true))
        assertTrue("the news comes after the sound", before.streamAnew(102_500, playing = true))
        val during = heard()
        during.sound(false, 100_000, zoomed = true)
        assertTrue("the news comes in the silence", during.streamAnew(100_800, playing = true))
        val waiting = heard()
        waiting.streamAnew(100_000, playing = true)
        waiting.sound(false, 100_100, zoomed = true)
        assertEquals("the look comes in the silence", true, waiting.onLayer(film, 101_000, playing = true))
        val late = heard()
        late.streamAnew(100_000, playing = true)
        late.sound(false, 100_100, zoomed = true)
        assertTrue("the sound is back before the look", late.sound(true, 100_900, zoomed = true))
    }

    @Test
    fun soundThatGoesOnChangesNothing() {
        val s = running()
        for (at in 11_000L..99_000L step 2_000) assertFalse(s.sound(true, at, zoomed = true))
        assertFalse(s.streamAnew(100_000, playing = true))
        assertEquals(false, s.onLayer(film, 101_200, playing = true))
    }

    @Test
    fun aLayerThatIsReplacedJustAfterTheLookIsTheNextFilm() {
        // For a moment both films have a layer, and the look finds the old one.
        val s = running()
        s.streamAnew(100_000, playing = true)
        assertEquals(false, s.onLayer(film, 101_200, playing = true))
        assertNull(s.onLayer(null, 104_000, playing = true))
        assertEquals(true, s.onLayer(next, 107_200, playing = true))
        assertNull("said once", s.onLayer(next, 113_200, playing = true))
        val calm = running()
        calm.streamAnew(100_000, playing = true)
        calm.onLayer(film, 101_200, playing = true)
        assertNull("long after, only news counts", calm.onLayer(next, 101_200 + SameStream.START_MS, playing = true))
    }
}
