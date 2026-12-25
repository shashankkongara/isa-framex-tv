package com.isa.framextv.ui

import com.isa.framextv.ui.DisplayLine.Sizes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplayLineTest {

    @Test
    fun theHelpersLineIsRead() {
        assertEquals(
            Sizes("1920 \u00D7 1080", "3840 \u00D7 2160"),
            DisplayLine.read("logical=1920x1080 physical=3840x2160 rotation=0 display=1"),
        )
    }

    @Test
    fun theOrderAndTheSpacingDoNotMatter() {
        assertEquals(
            Sizes("1280 \u00D7 720", "1920 \u00D7 1080"),
            DisplayLine.read("  display=0\tphysical=1920x1080   rotation=0 logical=1280X720 "),
        )
    }

    @Test
    fun oneSizeAloneIsKept() {
        assertEquals(Sizes("1920 \u00D7 1080", null), DisplayLine.read("logical=1920x1080"))
        assertEquals(Sizes(null, "3840 \u00D7 2160"), DisplayLine.read("physical=3840x2160 rotation=0"))
    }

    @Test
    fun aSizeThatMakesNoSenseIsLeftOut() {
        assertEquals(Sizes(null, "3840 \u00D7 2160"), DisplayLine.read("logical=wide physical=3840x2160"))
        assertEquals(Sizes("1920 \u00D7 1080", null), DisplayLine.read("logical=1920x1080 physical=0x0"))
        assertNull(DisplayLine.read("logical=1920 physical=-3840x2160"))
        assertNull(DisplayLine.read("logical=1920x1080x3 physical=x"))
    }

    @Test
    fun aLineWithoutSizesGivesNothing() {
        assertNull(DisplayLine.read(null))
        assertNull(DisplayLine.read(""))
        assertNull(DisplayLine.read("rotation=0 display=1"))
        assertNull(DisplayLine.read("the helper has not said anything yet"))
        assertNull(DisplayLine.read("=1920x1080"))
    }
}
