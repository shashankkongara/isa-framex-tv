package com.isa.framextv.sense

import com.isa.framextv.core.PictureRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerMathTest {

    private val uhd = PixelSize(3840, 2160)
    private val hd = PixelSize(1920, 1080)

    private fun tableOf(dump: String): LayerTable = LayerTableParser.read(dump)!!

    private fun layer(left: Int, top: Int, right: Int, bottom: Int) =
        TableLayer("layer", "DEVICE", left, top, right, bottom, 0f, 0f)

    private fun table(vararg layers: TableLayer) = LayerTable(null, layers.toList())

    @Test
    fun givesTheFrameAsFractionsOfA4kPanel() {
        val video = VideoLayerPicker.pick(tableOf(LayerFixtures.ANDROID_12_TUNNELED), "com.netflix.ninja")!!
        val frame = LayerMath.frame(video, uhd)
        assertEquals(0f, frame.left, 0f)
        assertEquals(276f / 2160f, frame.top, 0.00001f)
        assertEquals(1f, frame.right, 0f)
        assertEquals(1884f / 2160f, frame.bottom, 0.00001f)
        assertTrue(frame.isValid())
    }

    @Test
    fun givesAFullScreenLayerAsTheWholePanel() {
        val video = VideoLayerPicker.pick(tableOf(LayerFixtures.API37_TEST_PATTERN), "com.isa.framextv")!!
        assertEquals(PictureRect.FULL, LayerMath.frame(video, hd))
    }

    @Test
    fun doesNotHoldAZoomedFrameInsideThePanel() {
        val video = VideoLayerPicker.pick(tableOf(LayerFixtures.OVERSIZE_ZOOM), "com.netflix.ninja")!!
        val frame = LayerMath.frame(video, uhd)
        assertEquals(-461f / 3840f, frame.left, 0.00001f)
        assertEquals(-259f / 2160f, frame.top, 0.00001f)
        assertEquals(4301f / 3840f, frame.right, 0.00001f)
        assertEquals(2419f / 2160f, frame.bottom, 0.00001f)
        assertEquals(1.24f, frame.width, 0.001f)
    }

    @Test
    fun aPanelOfTheSameSizeAsTheScreenNeedsNoGuess() {
        assertEquals(TableSpace.PANEL, LayerMath.spaceOf(table(), hd, hd))
        assertEquals(TableSpace.PANEL, LayerMath.spaceOf(tableOf(LayerFixtures.API37_HOME), hd, hd))
    }

    @Test
    fun seesATableDrawnInPanelPixels() {
        assertEquals(TableSpace.PANEL, LayerMath.spaceOf(tableOf(LayerFixtures.ANDROID_12_TUNNELED), uhd, hd))
        // A layer of a quarter of the panel in its corner proves nothing against one that fills it.
        assertEquals(
            TableSpace.PANEL,
            LayerMath.spaceOf(table(layer(0, 0, 1920, 1080), layer(0, 0, 3840, 2160)), uhd, hd),
        )
    }

    @Test
    fun seesATableDrawnInScreenPixels() {
        // A 4K panel whose compositor still counts in the 1920 x 1080 that apps draw at.
        assertEquals(TableSpace.SCREEN, LayerMath.spaceOf(tableOf(LayerFixtures.API37_HOME), uhd, hd))
        assertEquals(TableSpace.SCREEN, LayerMath.spaceOf(tableOf(LayerFixtures.ANDROID_13_TWO_DISPLAYS), uhd, hd))
    }

    @Test
    fun cannotTellWhileNothingFillsTheDisplay() {
        assertNull(LayerMath.spaceOf(table(), uhd, hd))
        assertNull(LayerMath.spaceOf(tableOf(LayerFixtures.OVERSIZE_ZOOM), uhd, hd))
        assertNull(LayerMath.spaceOf(table(layer(0, 276, 3840, 1884)), uhd, hd))
        // Fills the smaller size, but another layer reaches beyond it: that is no screen-sized table.
        assertNull(LayerMath.spaceOf(table(layer(0, 0, 1920, 1080), layer(0, 276, 3840, 1884)), uhd, hd))
        assertNull(LayerMath.spaceOf(table(layer(0, 138, 1920, 942)), uhd, hd))
    }

    @Test
    fun worksWhenTheScreenIsLargerThanThePanel() {
        // Apps drawing at 4K on a panel that reports 1080p: the same reasoning, the other way round.
        assertEquals(TableSpace.SCREEN, LayerMath.spaceOf(table(layer(0, 0, 3840, 2160)), hd, uhd))
        assertEquals(TableSpace.PANEL, LayerMath.spaceOf(table(layer(0, 0, 1920, 1080)), hd, uhd))
    }
}
