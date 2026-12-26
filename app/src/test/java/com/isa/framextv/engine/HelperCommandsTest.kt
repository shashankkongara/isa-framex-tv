package com.isa.framextv.engine

import com.isa.framextv.core.EdgePass
import com.isa.framextv.core.FilmPicture
import com.isa.framextv.core.Hdr
import com.isa.framextv.core.Spot
import com.isa.framextv.core.ZoomSpec
import com.isa.framextv.helper.Protocol
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HelperCommandsTest {

    private lateinit var deviceLocale: Locale

    @Before
    fun rememberLocale() {
        deviceLocale = Locale.getDefault()
    }

    @After
    fun restoreLocale() {
        Locale.setDefault(deviceLocale)
    }

    @Test
    fun zoomIsWrittenWithFourDecimals() {
        val line = HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(1.3444f, 1.3444f, 0.5f, 0.5f), 300)
        assertEquals("SET crop 1.3444 1.3444 0.5000 0.5000 300", line)
    }

    @Test
    fun eachAxisKeepsItsOwnScale() {
        val line = HelperCommands.zoom(Protocol.MODE_OVERSIZE, ZoomSpec(1f, 1.25f, 0.5f, 0.45f), 0)
        assertEquals("SET oversize 1.0000 1.2500 0.5000 0.4500 0", line)
    }

    @Test
    fun numbersUseAFullStopWhateverTheLanguage() {
        // German writes 1,3444 and Arabic has digits of its own. The helper reads neither.
        for (tag in listOf("de-DE", "ar-EG", "fa-IR", "hi-IN-u-nu-deva")) {
            Locale.setDefault(Locale.forLanguageTag(tag))
            assertEquals(
                "in $tag",
                "SET crop 1.3444 2.0000 0.5000 0.2500 250",
                HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(1.3444f, 2f, 0.5f, 0.25f), 250),
            )
        }
    }

    @Test
    fun noZoomIsAReset() {
        assertEquals("RESET 300", HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec.IDENTITY, 300))
        assertEquals("RESET 0", HelperCommands.zoom(Protocol.MODE_OVERSIZE, ZoomSpec(1.0002f, 1.0003f, 0.3f, 0.7f), 0))
        assertEquals("RESET 0", HelperCommands.reset(0))
    }

    @Test
    fun anUnsafeZoomIsMadeSafeBeforeItIsSent() {
        // Too large a scale, and a centre that would bring the left and top edges inside the screen.
        assertEquals(
            "SET crop 4.0000 2.0000 0.1250 0.2500 100",
            HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(9f, 2f, 0f, 0.1f), 100),
        )
        // Below 1 is no zoom at all.
        assertEquals("RESET 100", HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(0.5f, 0.2f), 100))
        // Not-a-number must never reach the helper.
        assertEquals("RESET 0", HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(Float.NaN, Float.NaN, Float.NaN, Float.NaN), 0))
        assertEquals(
            "SET crop 1.5000 1.5000 0.5000 0.5000 0",
            HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(1.5f, 1.5f, Float.NaN, Float.NaN), 0),
        )
    }

    @Test
    fun everythingSentStaysInsideWhatTheHelperAccepts() {
        // The helper refuses a scale outside 1..4 and a centre outside 0..1. Rounding to four
        // decimals must not push a value over those lines.
        val scales = listOf(1.0006f, 1.00055f, 1.33333f, 2.39f / (16f / 9f), 3.99996f, 3.99999f, 4f, 7f)
        val centres = listOf(-1f, 0f, 0.00004f, 0.12499f, 0.5f, 0.87501f, 0.99996f, 1f, 2f)
        for (sx in scales) for (sy in scales) for (cx in centres) for (cy in centres) {
            val parts = HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(sx, sy, cx, cy), 0).split(' ')
            assertEquals("SET", parts[0])
            assertEquals(7, parts.size)
            assertTrue(parts[2].toFloat() in 1f..4f && parts[3].toFloat() in 1f..4f)
            assertTrue(parts[4].toFloat() in 0f..1f && parts[5].toFloat() in 0f..1f)
        }
    }

    @Test
    fun aNegativeDurationIsSentAsNone() {
        assertEquals("RESET 0", HelperCommands.reset(-5))
        assertTrue(HelperCommands.zoom(Protocol.MODE_CROP, ZoomSpec(2f, 2f), -40).endsWith(" 0"))
    }

    @Test
    fun okMeansAccepted() {
        assertEquals(HelperCommands.Outcome.Accepted, HelperCommands.outcome("OK"))
        assertEquals(HelperCommands.Outcome.Accepted, HelperCommands.outcome("OK done"))
    }

    @Test
    fun errCarriesTheHelpersReason() {
        assertEquals(HelperCommands.Outcome.Refused("scale out of range"), HelperCommands.outcome("ERR scale out of range"))
        assertEquals(HelperCommands.Outcome.Refused(null), HelperCommands.outcome("ERR"))
        assertEquals(HelperCommands.Outcome.Refused(null), HelperCommands.outcome("ERR   "))
    }

    @Test
    fun noAnswerIsNotARefusal() {
        assertEquals(HelperCommands.Outcome.NoReply, HelperCommands.outcome(null))
    }

    @Test
    fun anythingElseCountsAsRefused() {
        assertEquals(HelperCommands.Outcome.Refused(null), HelperCommands.outcome(""))
        assertEquals(HelperCommands.Outcome.Refused(null), HelperCommands.outcome("OKAY"))
        assertEquals(HelperCommands.Outcome.Refused(null), HelperCommands.outcome("ERROR"))
        assertEquals(HelperCommands.Outcome.Refused(null), HelperCommands.outcome("hello"))
    }

    @Test
    fun aHelperWithoutADisplayCannotZoom() {
        assertTrue(HelperCommands.canZoom("logical=1920x1080 physical=3840x2160 rotation=0 display=1"))
        assertFalse(HelperCommands.canZoom("logical=0x0 physical=0x0 rotation=0 display=0"))
        assertFalse(HelperCommands.canZoom("display=0"))
        // Not told: assume it can, and let the first zoom find out.
        assertTrue(HelperCommands.canZoom(null))
        assertTrue(HelperCommands.canZoom("logical=1920x1080"))
        // Only the whole word counts.
        assertTrue(HelperCommands.canZoom("otherdisplay=0 display=1"))
    }

    @Test
    fun theReasonForARefusalIsKeptAsTheHelperSaidIt() {
        val refused = HelperCommands.outcome("ERR no display token: getInternalDisplayToken: NoSuchMethodException: x")
        assertEquals("no display token: getInternalDisplayToken: NoSuchMethodException: x", (refused as HelperCommands.Outcome.Refused).why)
        assertNull((HelperCommands.outcome("garbage") as HelperCommands.Outcome.Refused).why)
    }

    @Test
    fun onlyAHelperThatFoundAVideoChipCanZoomAFilmAlone() {
        val info = "logical=1920x1080 physical=3840x2160 rotation=0 display=1"
        assertTrue(HelperCommands.canZoomFilm("$info video=1"))
        assertFalse(HelperCommands.canZoomFilm("$info video=0"))
        // An older helper says nothing about it, and neither does one that has not been heard yet.
        assertFalse(HelperCommands.canZoomFilm(info))
        assertFalse(HelperCommands.canZoomFilm(null))
        assertTrue(HelperCommands.canMeasure("$info video=1 spots=1"))
        assertFalse(HelperCommands.canMeasure("$info video=1 spots=0"))
        assertFalse(HelperCommands.canMeasure(info))
        assertFalse(HelperCommands.canMeasure(null))
        assertEquals("SET video 1.3440 1.3440 0.5000 0.5000 0", HelperCommands.zoom("video", com.isa.framextv.core.ZoomSpec(1.344f, 1.344f), 0))
    }

    @Test
    fun pointsAreAskedForAndTheirBrightnessRead() {
        val spots = listOf(Spot(700, 120), Spot(9_300, 9_880))
        assertEquals("SPOTS 700,120 9300,9880", HelperCommands.measure(spots))
        assertEquals(listOf(0, 187), HelperCommands.brightness("OK 0 187", 2))
        for (bad in listOf(null, "OK", "OK 1", "OK 1 2 3", "OK 1 x", "ERR 1 2")) assertNull(bad, HelperCommands.brightness(bad, 2))
        // The longest question must fit on one line, or it would never be sent.
        val longest = HelperCommands.measure(List(EdgePass.MOST_POINTS) { Spot(10_000, 10_000) })
        assertNull(HelperWire.problemWith(longest))
    }

    @Test
    fun whatIsKnownAboutTheFilmInTheChipIsRead() {
        assertEquals(HelperCommands.Film(runs = true, lost = 3), HelperCommands.film("OK film=1 lost=3"))
        assertEquals(HelperCommands.Film(runs = false, lost = 0), HelperCommands.film("OK film=0"))
        for (bad in listOf(null, "OK", "ERR busy", "OK lost=1")) assertNull(bad, HelperCommands.film(bad))
    }

    @Test
    fun factsAboutThePictureThatMakeNoSenseDoNotHideTheFilm() {
        for (bad in listOf("size=", "size=3840", "size=axb", "size=0x0", "size=-1x5", "fps=24 hdr=dolby")) {
            assertEquals(bad, HelperCommands.Film(runs = true, lost = 1), HelperCommands.film("OK film=1 lost=1 $bad"))
        }
        assertEquals(
            FilmPicture(1920, 1080, 0, Hdr.UNKNOWN),
            HelperCommands.film("OK film=1 lost=1 size=1920x1080 fps=x hdr=new")!!.picture,
        )
    }

    @Test
    fun aSmallerFilmHasItsSizeAtTheEnd() {
        assertEquals("SET video 1.0000 1.0000 0.5000 0.5000 300 0.9000", HelperCommands.zoom(Protocol.MODE_VIDEO, ZoomSpec(size = 0.9f), 300))
        assertTrue(HelperCommands.canShrinkFilm("display=1 video=1 smaller=1 spots=1"))
        assertFalse(HelperCommands.canShrinkFilm("display=1 video=1 smaller=0 spots=1"))
        assertFalse(HelperCommands.canShrinkFilm("display=1 video=1 spots=1"))
        assertFalse(HelperCommands.canShrinkFilm(null))
    }
}
