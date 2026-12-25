package com.isa.framextv.sense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerTableParserTest {

    private fun read(dump: String): LayerTable {
        val table = LayerTableParser.read(dump)
        assertNotNull("no table found", table)
        return table!!
    }

    private fun frameOf(layer: TableLayer) = listOf(layer.left, layer.top, layer.right, layer.bottom)

    @Test
    fun readsTheRealShortDump() {
        val table = read(LayerFixtures.API37_TEST_PATTERN)
        assertNull(table.active)
        assertEquals(1, table.layers.size)
        val layer = table.layers[0]
        assertEquals("de354f3 SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#296", layer.name)
        assertEquals("DEVICE", layer.composition)
        assertEquals(listOf(0, 0, 1920, 1080), frameOf(layer))
        assertEquals(1920f, layer.sourceWidth, 0f)
        assertEquals(1080f, layer.sourceHeight, 0f)
    }

    @Test
    fun findsTheSameTableInsideTheWholeDump() {
        val tables = LayerTableParser.parse(LayerFixtures.API37_FULL_EXCERPT)
        assertEquals(1, tables.size)
        assertEquals(read(LayerFixtures.API37_TEST_PATTERN), tables[0])
    }

    @Test
    fun putsTheRealHomeScreenBottomFirst() {
        val layers = read(LayerFixtures.API37_HOME).layers
        assertEquals(
            listOf(
                "Wallpaper BBQ wrapper#43",
                "VRI-com.google.android.apps.nexuslau[...]uslauncher.NexusLauncherActivity#301",
                "VRI-StatusBar#78",
                "VRI-Taskbar#63",
            ),
            layers.map { it.name },
        )
        assertTrue(layers.all { it.composition == "DEVICE" })
        assertEquals(listOf(0, 1032, 1920, 1080), frameOf(layers[3]))
        assertEquals(listOf(0, 0, 1920, 48), frameOf(layers[2]))
        // The wallpaper shows a part of its picture: 42.0 276.0 880.0 748.0.
        assertEquals(838f, layers[0].sourceWidth, 0f)
        assertEquals(472f, layers[0].sourceHeight, 0f)
    }

    @Test
    fun readsTheSourceCropOfAZoomedDisplay() {
        val layer = read(LayerFixtures.API37_TEST_PATTERN_ZOOMED).layers.single()
        assertEquals(listOf(0, 0, 1920, 1080), frameOf(layer))
        assertEquals(1600f, layer.sourceWidth, 0f)
        assertEquals(900f, layer.sourceHeight, 0f)
    }

    @Test
    fun readsTheRealTableWithADialogInFront() {
        val layers = read(LayerFixtures.API37_DIALOG_OVER_PATTERN).layers
        assertEquals(
            listOf(
                "168b66e SurfaceView[com.isa.framextv[...]v.ui.TestPatternActivity](BLAST)#319",
                "Dim Layer for - Task=16#365",
                "VRI-com.android.systemui/com.android.systemui.wifi.WifiDebuggingActivity#362",
            ),
            layers.map { it.name },
        )
        assertEquals(listOf("DEVICE", "SOLID_COLOR", "DEVICE"), layers.map { it.composition })
        assertEquals(listOf(0, 0, 1920, 1080), frameOf(layers[1]))
        // A plain colour has no picture to cut from: 0.0 0.0 0.0 0.0.
        assertEquals(0f, layers[1].sourceWidth, 0f)
        assertEquals(0f, layers[1].sourceHeight, 0f)
        assertEquals(listOf(368, 200, 1552, 880), frameOf(layers[2]))
        assertEquals(1184f, layers[2].sourceWidth, 0f)
        assertEquals(680f, layers[2].sourceHeight, 0f)
    }

    @Test
    fun readsTheAndroid12Layout() {
        val table = read(LayerFixtures.ANDROID_12_TUNNELED)
        assertNull(table.active)
        val layers = table.layers
        assertEquals(3, layers.size)
        assertEquals("Background for SurfaceView[com.netfl[...]ja/com.netflix.ninja.MainActivity]#0", layers[0].name)
        assertEquals("SOLID_COLOR", layers[0].composition)
        assertEquals(0f, layers[0].sourceWidth, 0f)
        assertEquals("SurfaceView[com.netflix.ninja/com.netflix.ninja.MainActivity](BLAST)#0", layers[1].name)
        assertEquals("SIDEBAND", layers[1].composition)
        assertEquals(listOf(0, 276, 3840, 1884), frameOf(layers[1]))
        assertEquals(3840f, layers[1].sourceWidth, 0f)
        assertEquals(1608f, layers[1].sourceHeight, 0f)
        assertEquals("com.netflix.ninja/com.netflix.ninja.MainActivity#0", layers[2].name)
        assertEquals(listOf(0, 0, 3840, 2160), frameOf(layers[2]))
    }

    @Test
    fun prefersTheDisplayInUse() {
        val all = LayerTableParser.parse(LayerFixtures.ANDROID_13_TWO_DISPLAYS)
        assertEquals(2, all.size)
        assertEquals(false, all[0].active)
        assertEquals(1, all[0].layers.size)
        assertEquals(true, all[1].active)

        val table = read(LayerFixtures.ANDROID_13_TWO_DISPLAYS)
        assertEquals(true, table.active)
        assertEquals(3, table.layers.size)
        assertEquals(listOf(0, 138, 1920, 942), frameOf(table.layers[0]))
        assertEquals("CLIENT", table.layers[2].composition)
    }

    @Test
    fun takesTheFirstDisplayWithLayersWhenNoneIsMarked() {
        val two = LayerFixtures.ANDROID_9.replace("Display 0", "Display 1") + "\n" + LayerFixtures.ANDROID_10
        val empty = LayerFixtures.ANDROID_9.lines().take(5).joinToString("\n") + "\n"
        assertEquals(read(LayerFixtures.ANDROID_9), read(two))
        assertEquals(read(LayerFixtures.ANDROID_10), read(empty + "\n" + LayerFixtures.ANDROID_10))
    }

    @Test
    fun readsTheAndroid11Layout() {
        val layers = read(LayerFixtures.ANDROID_11).layers
        assertEquals(
            listOf(
                "com.android.systemui.ImageWallpaper#0",
                "SurfaceView - com.google.android.you[...].youtube.tv.activity.ShellActivity#0",
                "com.google.android.youtube.tv/com.go[...].youtube.tv.activity.ShellActivity#0",
            ),
            layers.map { it.name },
        )
        assertEquals(listOf(240, 0, 1680, 1080), frameOf(layers[1]))
        assertEquals(1440f, layers[1].sourceWidth, 0f)
        assertEquals(listOf("DEVICE", "DEVICE", "CLIENT"), layers.map { it.composition })
    }

    @Test
    fun readsTheAndroid10Layout() {
        val layers = read(LayerFixtures.ANDROID_10).layers
        assertEquals(2, layers.size)
        assertEquals(listOf("DEVICE", "CLIENT"), layers.map { it.composition })
        assertEquals(1280f, layers[0].sourceWidth, 0f)
        assertEquals(720f, layers[0].sourceHeight, 0f)
    }

    @Test
    fun readsTheAndroid9Layout() {
        val layers = read(LayerFixtures.ANDROID_9).layers
        assertEquals(3, layers.size)
        assertEquals(listOf("SOLID_COLOR", "SIDEBAND", "DEVICE"), layers.map { it.composition })
        assertEquals(listOf(0, 140, 1920, 940), frameOf(layers[1]))
        assertEquals(800f, layers[1].sourceHeight, 0f)
        // A plain colour has no picture to cut from.
        assertEquals(0f, layers[0].sourceWidth, 0f)
        assertEquals(0f, layers[0].sourceHeight, 0f)
    }

    @Test
    fun noticesRowsFromTheTopDownByTheirDepth() {
        val layers = read(LayerFixtures.TOP_FIRST_UNSAID).layers
        assertEquals(3, layers.size)
        assertTrue(layers[0].name.endsWith("#35"))
        assertTrue(layers[2].name.startsWith("VRI-"))
    }

    @Test
    fun leavesRowsAloneWhenTheTitleSaysBottomFirst() {
        val said = LayerFixtures.TOP_FIRST_UNSAID.replace("HWC layers:", "HWC layers (bottom to top):")
        assertTrue(read(said).layers[0].name.startsWith("VRI-"))
    }

    @Test
    fun keepsFramesThatReachOutsideThePanel() {
        val layer = read(LayerFixtures.OVERSIZE_ZOOM).layers[0]
        assertEquals(listOf(-461, -259, 4301, 2419), frameOf(layer))
        assertEquals(4762, layer.width)
        assertEquals(2678, layer.height)
    }

    @Test
    fun findsNoTableInOtherText() {
        assertNull(LayerTableParser.read(""))
        assertNull(LayerTableParser.read(LayerFixtures.DENIED))
        assertNull(LayerTableParser.read("Display 4619827259835644672 color modes:\n  ColorMode::NATIVE (0)\n"))
        assertTrue(LayerTableParser.parse("Displays (1 entries)\nDisplay 4619827259835644672\n    port=0\n").isEmpty())
    }

    @Test
    fun anEmptyTableIsStillATable() {
        val headerOnly = LayerFixtures.API37_TEST_PATTERN.lines().take(5).joinToString("\n") + "\n"
        assertTrue(read(headerOnly).layers.isEmpty())
    }

    @Test
    fun endsTheTableWhereOtherTextBegins() {
        // No blank line after the last row, as when the next part of the dump follows at once.
        val after = "h/w composer state:\n  h/w composer enabled\n" +
            "           7 | Device |    0    0 10 10 | 0.0 0.0 1.0 1.0\n"
        val dump = LayerFixtures.ANDROID_10 + after
        assertEquals(read(LayerFixtures.ANDROID_10), read(dump))
    }

    @Test
    fun dropsARowItCannotRead() {
        val broken = LayerFixtures.ANDROID_9.replace("   0  140 1920  940", "   0  140 ???? 940")
        val layers = read(broken).layers
        assertEquals(2, layers.size)
        assertEquals(listOf("SOLID_COLOR", "DEVICE"), layers.map { it.composition })
    }

    @Test
    fun readsRowsWithoutAHeader() {
        val rows = LayerFixtures.ANDROID_12_TUNNELED.lines().filterIndexed { index, _ -> index !in 1..4 }
        val layers = read(rows.joinToString("\n")).layers
        assertEquals(3, layers.size)
        assertEquals("SIDEBAND", layers[1].composition)
        assertEquals(listOf(0, 276, 3840, 1884), frameOf(layers[1]))
        assertEquals(1608f, layers[1].sourceHeight, 0f)
    }

    @Test
    fun readsWindowsLineEnds() {
        val table = read(LayerFixtures.API37_HOME.replace("\n", "\r\n"))
        assertEquals(read(LayerFixtures.API37_HOME), table)
    }

    @Test
    fun writesCompositionInCapitals() {
        assertEquals("DEVICE", LayerTableParser.compositionName("Device"))
        assertEquals("SOLID_COLOR", LayerTableParser.compositionName("SolidColor"))
        assertEquals("SOLID_COLOR", LayerTableParser.compositionName("SOLID_COLOR"))
        assertEquals("SIDEBAND", LayerTableParser.compositionName("Sideband"))
        assertEquals("DISPLAY_DECORATION", LayerTableParser.compositionName("DISPLAY_DECORATION"))
    }
}
