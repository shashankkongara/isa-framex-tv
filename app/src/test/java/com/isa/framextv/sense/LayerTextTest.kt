package com.isa.framextv.sense

import org.junit.Assert.assertEquals
import org.junit.Test

class LayerTextTest {

    private fun tableOf(dump: String): LayerTable = LayerTableParser.read(dump)!!

    @Test
    fun shortensTheNamesOfTheRealDump() {
        assertEquals(
            "SurfaceView TestPatternActivity",
            LayerText.shortName("de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296"),
        )
        assertEquals(
            "VRI-NexusLauncherActivity",
            LayerText.shortName("VRI-com.google.android.apps.nexuslau[...]uslauncher.NexusLauncherActivity#301"),
        )
        assertEquals("VRI-StatusBar", LayerText.shortName("VRI-StatusBar#78"))
        assertEquals("Wallpaper BBQ wrapper", LayerText.shortName("Wallpaper BBQ wrapper#43"))
    }

    @Test
    fun shortensFullAndOldStyleNames() {
        val window = "com.isa.framextv/com.isa.framextv.ui.TestPatternActivity"
        assertEquals(
            "SurfaceView TestPatternActivity",
            LayerText.shortName("de354f3 SurfaceView[$window](BLAST)#296"),
        )
        assertEquals(
            "Background for SurfaceView TestPatternActivity",
            LayerText.shortName("Background for de354f3 SurfaceView[$window]#297"),
        )
        assertEquals("SurfaceView Player", LayerText.shortName("SurfaceView - com.app/com.app.Player#0"))
        assertEquals("Player", LayerText.shortName("com.app/com.app.Player#0"))
        assertEquals("Player", LayerText.shortName("4f1c2aa com.app/com.app.Player#12"))
    }

    @Test
    fun keepsTheGapWhenTheClassNameItselfIsCut() {
        assertEquals(
            "SurfaceView \u2026tivity",
            LayerText.shortName("4f1c2aa SurfaceView[com.netflix.ninja/com.netflix.n[...]tivity](BLAST)#5"),
        )
    }

    @Test
    fun describesTheRealTestPattern() {
        assertEquals(
            "SurfaceView TestPatternActivity: DEVICE, 1920 x 1080 at 0,0, source 1920 x 1080 (video)",
            LayerText.describe(tableOf(LayerFixtures.API37_TEST_PATTERN), "com.isa.framextv"),
        )
    }

    @Test
    fun describesTheRealHomeScreen() {
        assertEquals(
            "VRI-NexusLauncherActivity: DEVICE, 1920 x 1080 at 0,0, source 1920 x 1080",
            LayerText.describe(tableOf(LayerFixtures.API37_HOME), "com.google.android.apps.nexuslauncher"),
        )
    }

    @Test
    fun describesOnlyTheLayersOfTheAppThatWasAskedAbout() {
        val table = tableOf(LayerFixtures.API37_DIALOG_OVER_PATTERN)
        assertEquals(
            "SurfaceView TestPatternActivity: DEVICE, 1920 x 1080 at 0,0, source 1920 x 1080 (video)",
            LayerText.describe(table, "com.isa.framextv"),
        )
        assertEquals(
            "VRI-WifiDebuggingActivity: DEVICE, 1184 x 680 at 368,200, source 1184 x 680",
            LayerText.describe(table, "com.android.systemui"),
        )
    }

    @Test
    fun describesEveryLayerOfTheAppTopFirst() {
        assertEquals(
            """
            MainActivity: DEVICE, 3840 x 2160 at 0,0, source 1920 x 1080
            SurfaceView MainActivity: SIDEBAND, 3840 x 1608 at 0,276, source 3840 x 1608 (video)
            Background for SurfaceView MainActivity: SOLID_COLOR, 3840 x 2160 at 0,0
            """.trimIndent(),
            LayerText.describe(tableOf(LayerFixtures.ANDROID_12_TUNNELED), "com.netflix.ninja"),
        )
    }

    @Test
    fun marksOnlyTheLayerThatWouldBePicked() {
        assertEquals(
            """
            VideoPlayerActivity: CLIENT, 1920 x 1080 at 0,0, source 1920 x 1080
            SurfaceView VideoPlayerActivity: DEVICE, 1920 x 1080 at 0,0, source 1920 x 1080
            SurfaceView VideoPlayerActivity: DEVICE, 1920 x 804 at 0,138, source 1920 x 804 (video)
            """.trimIndent(),
            LayerText.describe(tableOf(LayerFixtures.ANDROID_13_TWO_DISPLAYS), "org.videolan.vlc"),
        )
    }

    @Test
    fun showsAFrameThatReachesOutsideThePanel() {
        val lines = LayerText.describe(tableOf(LayerFixtures.OVERSIZE_ZOOM), "com.netflix.ninja").lines()
        assertEquals("SurfaceView MainActivity: DEVICE, 4762 x 2678 at -461,-259, source 3840 x 2160 (video)", lines[1])
    }

    @Test
    fun saysNothingAboutAnAppWithoutLayers() {
        assertEquals("", LayerText.describe(tableOf(LayerFixtures.API37_HOME), "com.netflix.ninja"))
        assertEquals("", LayerText.describe(LayerTable(null, emptyList()), "com.netflix.ninja"))
    }

    @Test
    fun writesAMissingCompositionAsAQuestionMark() {
        val table = LayerTable(null, listOf(TableLayer("com.app/com.app.Player#0", "", 0, 0, 1920, 1080, 0f, 0f)))
        assertEquals("Player: ?, 1920 x 1080 at 0,0", LayerText.describe(table, "com.app"))
    }

    @Test
    fun keepsOneDecimalOfAnUnevenSourceSize() {
        val layer = TableLayer("com.app/com.app.Player#0", "DEVICE", 0, 0, 1920, 1080, 1919.5f, 803.2f)
        val table = LayerTable(null, listOf(layer))
        assertEquals("Player: DEVICE, 1920 x 1080 at 0,0, source 1919.5 x 803.2", LayerText.describe(table, "com.app"))
    }

    @Test
    fun stopsAfterTenLayers() {
        val layers = (1..13).map { TableLayer("com.app/com.app.Player#$it", "DEVICE", 0, 0, 1920, 1080, 0f, 0f) }
        val lines = LayerText.describe(LayerTable(null, layers), "com.app").lines()
        assertEquals(11, lines.size)
        assertEquals("and 3 more", lines.last())
    }
}
