package com.isa.framextv.service

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.Hdr
import com.isa.framextv.service.Away.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwayTest {
    private val app = "com.netflix.ninja"
    private val menu = "com.android.tv.settings"
    private val film = FilmPicture(3840, 2160, 24, Hdr.DOLBY_VISION)
    private val away = Away()

    private fun menuOpens(to: String? = menu) = away.begin(app, to, onlyFilmZoomed = true, film = film, session = true, nowMs = 0)

    @Test
    fun aMenuOnTopChangesNothingAndTheFilmGoesOn() {
        assertTrue(menuOpens())
        assertEquals(Verdict.STAY, away.onFront(null, 1_000))
        assertEquals("a film under the menu says nothing yet", Verdict.STAY, away.onFilm(true, film, true, 1_000))
        assertEquals(Verdict.STAY, away.onFront(app, 5_000))
        assertTrue(away.isBack)
        assertEquals("not running yet", Verdict.STAY, away.onFilm(false, null, true, 1_000))
        assertEquals(Verdict.SAME_FILM, away.onFilm(true, film, true, 1_000))
        assertFalse(away.isOn)
    }

    @Test
    fun aSmallMenuHasNoName() {
        assertTrue(menuOpens(to = null))
    }

    @Test
    fun aFilmTakenUpAgainMayBeginSmallAndPlain() {
        menuOpens()
        away.onFront(app, 1_000)
        assertEquals(Verdict.SAME_FILM, away.onFilm(true, FilmPicture(960, 540, 24, Hdr.SDR), true, 1_000))
    }

    @Test
    fun anotherShapeOrFrameRateIsAnotherFilm() {
        for (other in listOf(FilmPicture(3840, 1600, 24), FilmPicture(3840, 2160, 60))) {
            menuOpens()
            away.onFront(app, 1_000)
            assertEquals(Verdict.LEFT, away.onFilm(true, other, true, 1_000))
            assertFalse(away.isOn)
        }
    }

    @Test
    fun aTrailerInTheAppsMenuIsNotTheFilm() {
        menuOpens()
        away.onFront(app, 1_000)
        assertEquals("the player is closed", Verdict.STAY, away.onFilm(true, film, null, 1_000))
        assertEquals(Verdict.STAY, away.onFilm(true, film, null, 1_000 + Away.STRANGE_MS - 1))
        assertEquals("a trailer", Verdict.LEFT, away.onFilm(true, film, null, 1_000 + Away.STRANGE_MS))
        menuOpens()
        away.onFront(app, 1_000)
        assertEquals("the film again", Verdict.SAME_FILM, away.onFilm(true, film, true, 1_000))
        // An app that never had a session cannot be asked.
        away.begin(app, menu, onlyFilmZoomed = true, film = film, session = false, nowMs = 0)
        away.onFront(app, 1_000)
        assertEquals(Verdict.SAME_FILM, away.onFilm(true, film, null, 1_000))
    }

    @Test
    fun homeAndOtherAppsEndIt() {
        for (other in listOf("com.google.android.apps.tv.launcherx", "com.disney.disneyplus", "com.isa.framextv")) {
            menuOpens()
            assertEquals(other, Verdict.LEFT, away.onFront(other, 1_000))
            assertFalse(away.isOn)
        }
    }

    @Test
    fun itOnlyBeginsOverAFilmThatAloneIsEnlarged() {
        assertFalse(away.begin(app, menu, onlyFilmZoomed = false, film = film, session = true, nowMs = 0))
        assertFalse(away.begin(app, "com.disney.disneyplus", onlyFilmZoomed = true, film = film, session = true, nowMs = 0))
        assertFalse(away.begin(null, menu, onlyFilmZoomed = true, film = film, session = true, nowMs = 0))
        assertFalse(away.begin(menu, null, onlyFilmZoomed = true, film = film, session = true, nowMs = 0))
    }

    @Test
    fun neitherAPageNorAMissingFilmKeepsTheZoomForEver() {
        menuOpens()
        assertEquals(Verdict.STAY, away.onTime(Away.LONGEST_MS - 1))
        assertEquals(Verdict.LEFT, away.onTime(Away.LONGEST_MS))
        menuOpens()
        away.onFront(app, 1_000)
        assertEquals(Verdict.STAY, away.onTime(1_000 + Away.FILM_WITHIN_MS - 1))
        assertEquals(Verdict.LEFT, away.onTime(1_000 + Away.FILM_WITHIN_MS))
        // Back in the menu the clock for the film stops.
        menuOpens()
        away.onFront(app, 1_000)
        away.onFront(menu, 2_000)
        assertEquals(Verdict.STAY, away.onTime(1_000 + Away.FILM_WITHIN_MS))
    }
}
