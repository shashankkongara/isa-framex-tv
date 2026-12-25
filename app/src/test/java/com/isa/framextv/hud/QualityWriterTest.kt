package com.isa.framextv.hud

import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.FilmQuality
import com.isa.framextv.core.FilmQuality.Verdict
import com.isa.framextv.core.Hdr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The words about the picture's quality, checked with those that ship in the app. */
class QualityWriterTest {

    private fun quality(picture: FilmPicture, mbits: Int? = null, verdict: Verdict = Verdict.AT_BEST) =
        FilmQuality(picture, picture, verdict, mbits)

    private fun line(picture: FilmPicture, mbits: Int? = null) = QualityWriter.line(quality(picture, mbits), ShippedWords)

    @Test
    fun oneLineSaysItAll() {
        assertEquals("4K Dolby Vision · 24 fps · 18 Mbit/s", line(FilmPicture(3840, 2160, 24, Hdr.DOLBY_VISION), 18))
        assertEquals("Full HD · 24 fps · 6 Mbit/s", line(FilmPicture(1920, 1080, 24, Hdr.SDR), 6))
        assertEquals("4K HDR10+ · 60 fps", line(FilmPicture(3840, 1600, 60, Hdr.HDR10_PLUS)))
        assertEquals("HD HDR · 25 fps", line(FilmPicture(1280, 720, 25, Hdr.HDR)))
    }

    @Test
    fun whatIsNotKnownIsLeftOut() {
        assertEquals("1440p", line(FilmPicture(2560, 1440)))
        assertEquals("SD", line(FilmPicture(720, 576)))
    }

    @Test
    fun onlyASteadyFilmBelowFourKGetsTheSecondLine() {
        val picture = FilmPicture(1920, 1080, 24)
        assertNull(QualityWriter.note(quality(picture, verdict = Verdict.CLIMBING), ShippedWords))
        assertNull(QualityWriter.note(quality(picture, verdict = Verdict.AT_BEST), ShippedWords))
        assertEquals(
            "This is what the app gives for this title or connection",
            QualityWriter.note(quality(picture, verdict = Verdict.STEADY_BELOW_4K), ShippedWords),
        )
    }

    @Test
    fun thePanelShowsBothLines() {
        val state = panelState().copy(quality = "Full HD · 24 fps", qualityNote = "A note")
        val text = PanelWriter.write(state, PanelRow.ZOOM, comparing = false, ShippedWords)
        assertEquals("Full HD · 24 fps", text.quality)
        assertEquals("A note", text.qualityNote)
        assertNull(PanelWriter.write(panelState(), PanelRow.ZOOM, comparing = false, ShippedWords).quality)
    }
}
