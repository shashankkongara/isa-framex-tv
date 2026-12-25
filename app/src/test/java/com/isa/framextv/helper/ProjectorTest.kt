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
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

class ProjectorTest {

    // The projector this app is made for: apps draw in 1920x1080, the panel is 3840x2160.
    private val lw = 1920
    private val lh = 1080
    private val pw = 3840
    private val ph = 2160
    private val wholePicture = Box(0, 0, lw, lh)
    private val wholePanel = Box(0, 0, pw, ph)

    /** The zoom that makes a 2.39:1 film fill a 16:9 screen. */
    private val film = 1.344f

    private fun crop(zoom: Zoom) = Projector.rects(Protocol.MODE_CROP, zoom, lw, lh, pw, ph)
    private fun oversize(zoom: Zoom) = Projector.rects(Protocol.MODE_OVERSIZE, zoom, lw, lh, pw, ph)

    @Test
    fun noZoomIsTheWholePictureOnTheWholePanel() {
        assertEquals(wholePicture to wholePanel, crop(Zoom.IDENTITY))
        assertEquals(wholePicture to wholePanel, oversize(Zoom.IDENTITY))
        // Too small a zoom to see is treated as none.
        assertEquals(wholePicture to wholePanel, crop(Zoom(1.0004f, 1.0004f, 0.2f, 0.9f)))
    }

    @Test
    fun cropShrinksTheLayerStackAndKeepsThePanel() {
        val (layer, display) = crop(Zoom(film, film, 0.5f, 0.5f))
        assertEquals(Box(246, 138, 1674, 942), layer)
        assertEquals(wholePanel, display)
    }

    @Test
    fun oversizeKeepsTheLayerStackAndGrowsPastThePanel() {
        val (layer, display) = oversize(Zoom(film, film, 0.5f, 0.5f))
        assertEquals(wholePicture, layer)
        assertEquals(Box(-660, -372, 4500, 2532), display)
    }

    @Test
    fun stretchChangesOneAxisOnly() {
        val stretch = Zoom(1f, film, 0.5f, 0.5f)
        assertEquals(Box(0, 138, 1920, 942) to wholePanel, crop(stretch))
        assertEquals(wholePicture to Box(0, -372, 3840, 2532), oversize(stretch))
    }

    @Test
    fun centreOffTheMiddleMovesTheWindow() {
        val zoom = Zoom(2f, 2f, 0.4f, 0.6f)
        val (layer, _) = crop(zoom)
        assertEquals(Box(288, 378, 1248, 918), layer)
        // The point asked for is the middle of what is shown.
        assertEquals(0.4f * lw, (layer.left + layer.right) / 2f, 0.5f)
        assertEquals(0.6f * lh, (layer.top + layer.bottom) / 2f, 0.5f)

        val (_, display) = oversize(zoom)
        assertEquals(Box(-1152, -1512, 6528, 2808), display)
        // The same point of the picture lands on the middle of the panel.
        assertEquals(pw / 2f, display.left + 0.4f * display.width, 0.5f)
        assertEquals(ph / 2f, display.top + 0.6f * display.height, 0.5f)
    }

    @Test
    fun cropNeverLooksOutsideThePicture() {
        assertEquals(Box(0, 0, 960, 540), crop(Zoom(2f, 2f, 0f, 0f)).first)
        assertEquals(Box(960, 540, 1920, 1080), crop(Zoom(2f, 2f, 1f, 1f)).first)
        assertEquals(Box(0, 540, 960, 1080), crop(Zoom(2f, 2f, 0.1f, 0.95f)).first)
    }

    @Test
    fun oversizeNeverUncoversThePanel() {
        // Top left corner of the picture: the picture's own corner sits on the panel's corner.
        assertEquals(Box(0, 0, 7680, 4320), oversize(Zoom(2f, 2f, 0f, 0f)).second)
        assertEquals(Box(-3840, -2160, 3840, 2160), oversize(Zoom(2f, 2f, 1f, 1f)).second)
    }

    @Test
    fun everyZoomStaysInsideItsLimits() {
        val scales = listOf(1f, 1.001f, 1.2f, film, 2f, 3.3f, Projector.MAX_SCALE)
        val centres = listOf(0f, 0.1f, 0.33f, 0.5f, 0.77f, 1f)
        for (sx in scales) for (sy in scales) for (cx in centres) for (cy in centres) {
            val zoom = Zoom(sx, sy, cx, cy)
            val (layer, sameDisplay) = crop(zoom)
            assertTrue("$zoom crop $layer", layer.left >= 0 && layer.top >= 0 && layer.right <= lw && layer.bottom <= lh)
            assertTrue("$zoom crop $layer", layer.width > 0 && layer.height > 0)
            assertEquals(wholePanel, sameDisplay)

            val (sameLayer, display) = oversize(zoom)
            assertEquals(wholePicture, sameLayer)
            assertTrue("$zoom oversize $display", display.left <= 0 && display.top <= 0 && display.right >= pw && display.bottom >= ph)
        }
    }

    @Test
    fun cropAndOversizeShowTheSamePartOfThePicture() {
        val zooms = listOf(
            Zoom(film, film, 0.5f, 0.5f),
            Zoom(1f, film, 0.5f, 0.5f),
            Zoom(2f, 2f, 0.4f, 0.6f),
            Zoom(1.5f, 3f, 0.9f, 0.05f),
            Zoom(Projector.MAX_SCALE, Projector.MAX_SCALE, 0.25f, 0.75f),
        )
        for (zoom in zooms) {
            val layer = crop(zoom).first
            val display = oversize(zoom).second
            // The part of the picture that falls on the panel when the picture is drawn oversize.
            val left = (0 - display.left).toFloat() / display.width * lw
            val right = (pw - display.left).toFloat() / display.width * lw
            val top = (0 - display.top).toFloat() / display.height * lh
            val bottom = (ph - display.top).toFloat() / display.height * lh
            assertTrue("$zoom left", abs(left - layer.left) <= 1f)
            assertTrue("$zoom right", abs(right - layer.right) <= 1f)
            assertTrue("$zoom top", abs(top - layer.top) <= 1f)
            assertTrue("$zoom bottom", abs(bottom - layer.bottom) <= 1f)
        }
    }

    @Test
    fun strongestZoom() {
        val most = Projector.MAX_SCALE
        assertEquals(Box(720, 405, 1200, 675), crop(Zoom(most, most, 0.5f, 0.5f)).first)
    }

    @Test
    fun defaultBoxFillsAPanelOfTheSameShape() {
        assertEquals(wholePanel, Projector.defaultDisplayBox(lw, lh, pw, ph))
        assertEquals(wholePanel, Projector.defaultDisplayBox(pw, ph, pw, ph))
        // Apps drawing larger than the panel are scaled down to it.
        assertEquals(Box(0, 0, 1920, 1080), Projector.defaultDisplayBox(3840, 2160, 1920, 1080))
        assertEquals(Box(0, 0, 7680, 4320), Projector.defaultDisplayBox(7680, 4320, 7680, 4320))
    }

    @Test
    fun defaultBoxKeepsTheShapeWithBars() {
        // Narrower than the panel: bars left and right.
        assertEquals(Box(480, 0, 3360, 2160), Projector.defaultDisplayBox(1440, 1080, pw, ph))
        // Wider than the panel: bars above and below.
        assertEquals(Box(0, 280, 3840, 1880), Projector.defaultDisplayBox(1920, 800, pw, ph))
    }

    @Test
    fun oversizeGrowsAroundTheMiddleOfABarredPicture() {
        val (layer, display) = Projector.rects(Protocol.MODE_OVERSIZE, Zoom(1.5f, 1.5f, 0.5f, 0.5f), 1920, 800, pw, ph)
        assertEquals(Box(0, 0, 1920, 800), layer)
        assertEquals(Box(-960, -120, 4800, 2280), display)
    }

    @Test
    fun cropOnABarredPictureKeepsTheBars() {
        val (layer, display) = Projector.rects(Protocol.MODE_CROP, Zoom(2f, 2f, 0.5f, 0.5f), 1440, 1080, pw, ph)
        assertEquals(Box(360, 270, 1080, 810), layer)
        assertEquals(Box(480, 0, 3360, 2160), display)
    }

    @Test
    fun panelIsTurnedToMatchTheLogicalDisplay() {
        assertEquals(3840 to 2160, Projector.panelAs(1920, 1080, 3840, 2160))
        assertEquals(2160 to 3840, Projector.panelAs(1080, 1920, 3840, 2160))
        assertEquals(3840 to 2160, Projector.panelAs(1920, 1080, 2160, 3840))
    }

    @Test
    fun boxMeasures() {
        val box = Box(-660, -372, 4500, 2532)
        assertEquals(5160, box.width)
        assertEquals(2904, box.height)
    }

    @Test
    fun zoomKnowsWhenItChangesNothing() {
        assertTrue(Zoom.IDENTITY.isIdentity)
        assertTrue(Zoom(1f, 1f, 0f, 1f).isIdentity)
        assertTrue(!Zoom(1f, 1.001f, 0.5f, 0.5f).isIdentity)
        assertTrue(!Zoom(film, 1f, 0.5f, 0.5f).isIdentity)
    }
}

/** The projector at work on a stand-in panel whose resolution can change. */
class ProjectorOnAPanelTest {

    private class FakePanel : Panel {
        private val token = Binder()

        /** What Android says the panel's size is. */
        @Volatile
        var size = 3840 to 2160

        @Volatile
        var now = 1_000L

        /** Called before every write with how many there were before it. */
        var beforeWrite: (Int) -> Unit = {}
        val written = CopyOnWriteArrayList<Pair<Box, Box>>()

        override fun readSizes() = DisplayHack.Sizes(point(1920, 1080), point(size.first, size.second), 0)
        override fun findToken(): IBinder = token
        override fun project(token: IBinder, layer: Box, display: Box, rotation: Int) {
            beforeWrite(written.size)
            written.add(layer to display)
        }
        override fun nowMs(): Long = now

        /** The stand-in Android classes of unit tests do not take values in their constructors. */
        private fun point(x: Int, y: Int) = Point().also {
            it.x = x
            it.y = y
        }
    }

    private val panel = FakePanel()
    private val projector = Projector(panel)
    private val zoom = Zoom(1.344f, 1.344f, 0.5f, 0.5f)
    private val whole = Box(0, 0, 1920, 1080)

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 20_000_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) throw AssertionError("never happened: $what")
            Thread.sleep(5)
        }
    }

    @Test
    fun theLastFrameOfAGlideFitsTheResolutionOfThatMoment() {
        assertNull(projector.set(Protocol.MODE_CROP, zoom, 0))
        panel.written.clear()
        // The first frame of the way back still finds the film's resolution. Then its app gives it up.
        panel.beforeWrite = { count ->
            if (count == 0) {
                panel.size = 1920 to 1080
                panel.now += 300
            }
        }
        assertNull(projector.reset(300))
        waitFor("the end of the glide") { !projector.isZoomed }
        assertEquals(Box(0, 0, 3840, 2160), panel.written.first().second)
        assertEquals(whole to whole, panel.written.last())
    }

    @Test
    fun noZoomIsWrittenOnceMoreAMomentAfterAReset() {
        projector.set(Protocol.MODE_CROP, zoom, 0)
        assertNull(projector.reset(0))
        // The switch comes just after the last write, so that one was for the old resolution.
        panel.size = 1920 to 1080
        panel.written.clear()
        panel.now += Projector.CONFIRM_AFTER_MS - 1
        assertNull(projector.confirmReset())
        assertTrue(panel.written.isEmpty())
        panel.now += 1
        assertNull(projector.confirmReset())
        assertEquals(listOf(whole to whole), panel.written)
        // Once is enough.
        panel.now += 60_000
        assertNull(projector.confirmReset())
        assertEquals(1, panel.written.size)
        assertFalse(projector.isZoomed)
    }

    @Test
    fun aZoomThatCameInBetweenIsLeftAlone() {
        projector.resetNow()
        projector.set(Protocol.MODE_CROP, zoom, 0)
        panel.written.clear()
        panel.now += 60_000
        assertNull(projector.confirmReset())
        assertTrue(panel.written.isEmpty())
        assertTrue(projector.isZoomed)
    }
}
