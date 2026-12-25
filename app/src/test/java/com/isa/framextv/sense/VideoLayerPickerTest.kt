package com.isa.framextv.sense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoLayerPickerTest {

    private fun tableOf(dump: String): LayerTable = LayerTableParser.read(dump)!!

    private fun layer(
        name: String,
        composition: String = "DEVICE",
        left: Int = 0,
        top: Int = 0,
        right: Int = 1920,
        bottom: Int = 1080,
    ) = TableLayer(name, composition, left, top, right, bottom, 1920f, 1080f)

    /** Lowest first, as the parser hands them out. */
    private fun table(vararg layers: TableLayer) = LayerTable(null, layers.toList())

    @Test
    fun picksTheSurfaceViewOfTheRealDump() {
        val picked = VideoLayerPicker.pick(tableOf(LayerFixtures.API37_TEST_PATTERN), "com.isa.framextv")
        assertNotNull(picked)
        assertEquals("de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296", picked!!.name)
        assertEquals("DEVICE", picked.composition)
    }

    @Test
    fun picksNothingForAnAppWithoutLayers() {
        assertNull(VideoLayerPicker.pick(tableOf(LayerFixtures.API37_TEST_PATTERN), "com.netflix.ninja"))
    }

    @Test
    fun picksNothingWhenTheAppShowsNoSurfaceView() {
        val home = tableOf(LayerFixtures.API37_HOME)
        assertNull(VideoLayerPicker.pick(home, "com.google.android.apps.nexuslauncher"))
    }

    @Test
    fun picksTheSurfaceViewBehindADialog() {
        val table = tableOf(LayerFixtures.API37_DIALOG_OVER_PATTERN)
        val picked = VideoLayerPicker.pick(table, "com.isa.framextv")!!
        assertTrue(picked.name.endsWith("#319"))
        assertEquals(1080, picked.height)
        // The dialog's own app shows no video, and the dim layer belongs to nobody.
        assertNull(VideoLayerPicker.pick(table, "com.android.systemui"))
    }

    @Test
    fun picksTunneledVideoOnAndroid12() {
        val picked = VideoLayerPicker.pick(tableOf(LayerFixtures.ANDROID_12_TUNNELED), "com.netflix.ninja")!!
        assertEquals("SIDEBAND", picked.composition)
        assertEquals(276, picked.top)
        assertEquals(1884, picked.bottom)
    }

    @Test
    fun picksTheLowestSurfaceWhenRowsRunBottomFirst() {
        val picked = VideoLayerPicker.pick(tableOf(LayerFixtures.ANDROID_13_TWO_DISPLAYS), "org.videolan.vlc")!!
        assertTrue(picked.name.endsWith("#0"))
        assertEquals(138, picked.top)
    }

    @Test
    fun picksTheLowestSurfaceWhenRowsRunTopFirst() {
        val picked = VideoLayerPicker.pick(tableOf(LayerFixtures.TOP_FIRST_UNSAID), "org.videolan.vlc")!!
        assertTrue(picked.name.endsWith("#35"))
        assertEquals(138, picked.top)
    }

    @Test
    fun picksTheOldStyleSurfaceNames() {
        val eleven = VideoLayerPicker.pick(tableOf(LayerFixtures.ANDROID_11), "com.google.android.youtube.tv")!!
        assertEquals(240, eleven.left)
        assertEquals(1680, eleven.right)
        val ten = VideoLayerPicker.pick(tableOf(LayerFixtures.ANDROID_10), "org.videolan.vlc")!!
        assertEquals(1280f, ten.sourceWidth, 0f)
        val nine = VideoLayerPicker.pick(tableOf(LayerFixtures.ANDROID_9), "org.videolan.vlc")!!
        assertEquals("SIDEBAND", nine.composition)
    }

    @Test
    fun prefersTunneledVideoToALowerSurface() {
        val lower = layer("SurfaceView[com.app/com.app.Player](BLAST)#1")
        val tunneled =
            layer("SurfaceView[com.app/com.app.Player](BLAST)#2", composition = "SIDEBAND", top = 140, bottom = 940)
        val window = layer("com.app/com.app.Player#0")
        assertEquals(tunneled, VideoLayerPicker.pick(table(lower, tunneled, window), "com.app"))
    }

    @Test
    fun passesOverTheBlackLayerBehindASurface() {
        val background = layer("Background for SurfaceView[com.app/com.app.Player]#0", composition = "SOLID_COLOR")
        val video = layer("SurfaceView[com.app/com.app.Player](BLAST)#0", top = 140, bottom = 940)
        assertEquals(video, VideoLayerPicker.pick(table(background, video), "com.app"))
        assertNull(VideoLayerPicker.pick(table(background), "com.app"))
    }

    @Test
    fun passesOverALayerWithoutASize() {
        val empty = layer("SurfaceView[com.app/com.app.Player](BLAST)#0", right = 0, bottom = 0)
        val video = layer("SurfaceView[com.app/com.app.Player](BLAST)#1")
        assertEquals(video, VideoLayerPicker.pick(table(empty, video), "com.app"))
        assertNull(VideoLayerPicker.pick(table(empty), "com.app"))
    }

    @Test
    fun passesOverTheSurfacesOfOtherApps() {
        val other = layer("SurfaceView[com.other/com.other.Player](BLAST)#0")
        val mine = layer("SurfaceView[com.app/com.app.Player](BLAST)#1", top = 140, bottom = 940)
        assertEquals(mine, VideoLayerPicker.pick(table(other, mine), "com.app"))
        assertNull(VideoLayerPicker.pick(table(other), "com.app"))
    }

    @Test
    fun knowsALayerByItsPackage() {
        assertTrue(VideoLayerPicker.belongsTo("SurfaceView[com.app/com.app.Player](BLAST)#0", "com.app"))
        assertTrue(VideoLayerPicker.belongsTo("SurfaceView - com.app/com.app.Player#0", "com.app"))
        assertTrue(VideoLayerPicker.belongsTo("com.app/com.app.Player#0", "com.app"))
        assertTrue(VideoLayerPicker.belongsTo("4f1c2aa com.app/com.app.Player#12", "com.app"))
        assertTrue(VideoLayerPicker.belongsTo("VRI-com.app/com.app.Player#12", "com.app"))
    }

    @Test
    fun doesNotTakeALongerOrShorterPackageForTheSame() {
        assertFalse(VideoLayerPicker.belongsTo("SurfaceView[com.app.other/com.app.other.Player](BLAST)#0", "com.app"))
        assertFalse(VideoLayerPicker.belongsTo("SurfaceView[x.com.app/x.com.app.Player](BLAST)#0", "com.app"))
        assertFalse(VideoLayerPicker.belongsTo("SurfaceView[com.apple/com.apple.Player](BLAST)#0", "com.app"))
        assertFalse(VideoLayerPicker.belongsTo("SurfaceView[com.app/com.app.Player](BLAST)#0", ""))
        assertFalse(VideoLayerPicker.belongsTo("Wallpaper BBQ wrapper#43", "com.app"))
    }

    @Test
    fun knowsAPackageThatTheShortenedNameCutsOff() {
        val launcher = "VRI-com.google.android.apps.nexuslau[...]uslauncher.NexusLauncherActivity#301"
        assertTrue(VideoLayerPicker.belongsTo(launcher, "com.google.android.apps.nexuslauncher"))
        val youtube = "SurfaceView - com.google.android.you[...].youtube.tv.activity.ShellActivity#0"
        assertTrue(VideoLayerPicker.belongsTo(youtube, "com.google.android.youtube.tv"))
        // The part that can be seen must still fit.
        assertFalse(VideoLayerPicker.belongsTo(youtube, "com.google.android.apps.tv.launcherx"))
        assertFalse(VideoLayerPicker.belongsTo(launcher, "com.google.android.youtube.tv"))
    }

    @Test
    fun doesNotGuessFromAVeryShortBeginning() {
        // "com.goo" is all that is left of the package: too little to tell apps apart.
        val name = "0123456789abcdef SurfaceView[com.goo[...]roid.apps.tv.launcherx.MainActivity]#4"
        assertFalse(VideoLayerPicker.belongsTo(name, "com.google.android.youtube.tv"))
    }

    @Test
    fun tellsVideoSurfacesFromOtherLayers() {
        assertTrue(VideoLayerPicker.isVideoSurface("SurfaceView[com.app/com.app.Player](BLAST)#0"))
        assertTrue(VideoLayerPicker.isVideoSurface("SurfaceView - com.app/com.app.Player#0"))
        assertFalse(VideoLayerPicker.isVideoSurface("Background for SurfaceView[com.app/com.app.Player]#0"))
        assertFalse(VideoLayerPicker.isVideoSurface("com.app/com.app.Player#0"))
    }
}
