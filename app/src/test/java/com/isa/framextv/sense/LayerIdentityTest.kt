package com.isa.framextv.sense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LayerIdentityTest {

    private fun videoOf(dump: String, pkg: String, namesAreUnique: Boolean = false): TableLayer? =
        LayerTableParser.read(dump)?.let { VideoLayerPicker.pick(LayerIdentity.fill(it, dump, namesAreUnique), pkg) }

    private val prime = "com.amazon.amazonvideo.livingroom"

    @Test
    fun theComposersOwnNumberTellsTheLayer() {
        assertEquals("hwc 40", videoOf(ProjectorFixtures.PRIME_1080P, prime)?.identity)
        assertEquals("hwc 33", videoOf(ProjectorFixtures.NETFLIX_TUNNELED, "com.netflix.ninja")?.identity)
    }

    @Test
    fun aSharperPictureKeepsItAndANewLayerOfTheSameNameDoesNot() {
        val sharper = ProjectorFixtures.PRIME_1080P
            .replace("0.0    0.0 1920.0 1080.0 | 25.00fps", "0.0    0.0 3840.0 2160.0 | 25.00fps")
            .replaceFirst("[0, 0, 1920, 1080]  Display", "[0, 0, 3840, 2160]  Display")
        val same = videoOf(sharper, prime)
        assertEquals(3840f, same?.sourceWidth)
        assertEquals("hwc 40", same?.identity)
        val next = videoOf(ProjectorFixtures.PRIME_1080P.replace("HWC Layer :40", "HWC Layer :45"), prime)
        assertEquals(same?.name, next?.name)
        assertEquals("hwc 45", next?.identity)
    }

    @Test
    fun whereTheTwoListsDoNotAgreeNothingIsSaid() {
        val dump = ProjectorFixtures.PRIME_1080P
        assertNull(videoOf(dump.replaceFirst("Display frame (l,t,r,b) = [0, 0, 3840, 2160]", "Display frame (l,t,r,b) = [0, 0, 3840, 1600]"), prime)?.identity)
        assertNull(videoOf(dump.replaceFirst("Type : Device", "Type : Sideband"), prime)?.identity)
        assertNull("one layer less", videoOf(dump.replaceFirst("Type : Device", "Kind : Device"), prime)?.identity)
        assertNull("cut short", videoOf(dump.substringBefore("HWC Layer :38"), prime)?.identity)
    }

    @Test
    fun aComposerWithoutSuchAListLeavesTheLayersUnknown() {
        val old = videoOf(LayerFixtures.ANDROID_12_TUNNELED, "com.netflix.ninja")
        assertEquals("SIDEBAND", old?.composition)
        assertNull("the name says nothing: the next film's is the same", old?.identity)
    }

    @Test
    fun newerSystemsNumberTheNames() {
        val layer = videoOf(LayerFixtures.API37_TEST_PATTERN, "com.isa.framextv", namesAreUnique = true)
        assertEquals("de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296", layer?.identity)
    }

    @Test
    fun aListInAnotherFormDoesNotCostTheTable() {
        // The place of the video must still be known on such a device.
        val dump = ProjectorFixtures.PRIME_1080P
        for (odd in listOf(
            dump.replace("HWC Layer :", "HWC Layer :0x"),
            dump.replace("HWC Layer :", "HWC Layer :(none) "),
            dump.replace("Display frame (l,t,r,b) = [0, 0, 3840", "Display frame (l,t,r,b) = [0, 0, 99999999999"),
        )) {
            val layer = videoOf(odd, prime)
            assertEquals(3840, layer?.width)
            assertNull(layer?.identity)
        }
    }
}
