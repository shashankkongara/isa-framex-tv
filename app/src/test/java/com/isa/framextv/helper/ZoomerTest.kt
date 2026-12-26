package com.isa.framextv.helper

import android.graphics.Point
import android.os.Binder
import android.os.IBinder
import com.isa.framextv.helper.Projector.Box
import com.isa.framextv.helper.Projector.Zoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two kinds of zoom behind one door. */
class ZoomerTest {

    /** Writes everything that reaches the display or the chip to one list, so the order can be checked. */
    private val log = ArrayList<String>()

    private inner class FakePanel : Panel {
        private val token = Binder()
        override fun readSizes() = DisplayHack.Sizes(point(1920, 1080), point(3840, 2160), 0)
        override fun findToken(): IBinder = token
        override fun project(token: IBinder, layer: Box, display: Box, rotation: Int) {
            log.add(if (layer.width == 1920 && display.width == 3840) "display whole" else "display zoomed")
        }

        override fun nowMs() = 1_000L
        private fun point(x: Int, y: Int) = Point().also {
            it.x = x
            it.y = y
        }
    }

    private inner class FakeChip : VideoChip {
        var playing = true
        private var shown = FilmRegion.WHOLE
        override fun region() = if (playing) shown else null
        override fun show(region: FilmRegion) {
            shown = region
            log.add(if (region == FilmRegion.WHOLE) "film whole" else "film zoomed")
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
    private val zoomer = Zoomer(Projector(FakePanel()), VideoZoom(chip, FakeMark()))
    private val zoom = Zoom(1.344f, 1.344f, 0.5f, 0.5f)

    @Test
    fun goingFromTheDisplayToTheFilmTakesTheDisplaysZoomOffFirst() {
        assertNull(zoomer.set(Protocol.MODE_CROP, zoom, 0))
        log.clear()
        assertNull(zoomer.set(Protocol.MODE_VIDEO, zoom, 0))
        assertEquals(listOf("display whole", "film zoomed"), log)
        log.clear()
        assertNull(zoomer.set(Protocol.MODE_OVERSIZE, zoom, 0))
        assertEquals(listOf("film whole", "display zoomed"), log)
        assertTrue(zoomer.isZoomed)
    }

    @Test
    fun aResetEndsEitherKindAndLeavesTheOtherAlone() {
        zoomer.set(Protocol.MODE_VIDEO, zoom, 0)
        log.clear()
        assertNull(zoomer.reset(0))
        assertEquals("the display was never zoomed", listOf("film whole"), log)
        assertFalse(zoomer.isZoomed)
        zoomer.set(Protocol.MODE_CROP, zoom, 0)
        log.clear()
        assertNull(zoomer.reset(0))
        assertEquals(listOf("display whole"), log)
        assertFalse(zoomer.isZoomed)
    }

    @Test
    fun withNoFilmTheDisplayStaysAsItIsAndTheAppIsTold() {
        chip.playing = false
        assertEquals(VideoZoom.NO_FILM, zoomer.set(Protocol.MODE_VIDEO, zoom, 0))
        assertFalse(zoomer.isZoomed)
        assertTrue(log.isEmpty())
    }

    @Test
    fun theAppIsToldWhetherThereIsAChip() {
        assertTrue(zoomer.describe().endsWith(" display=1 video=1 smaller=0"))
    }
}
