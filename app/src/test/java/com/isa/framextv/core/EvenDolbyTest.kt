package com.isa.framextv.core

import com.isa.framextv.core.EvenDolby.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class EvenDolbyTest {

    @Test
    fun everyModeWithTheShadeIsReplaced() {
        for (mode in listOf(EvenDolby.BRIGHT, EvenDolby.DARK, EvenDolby.CUSTOM)) {
            assertEquals(Step.Apply, EvenDolby.next(on = true, calm = true, mode = mode, before = null))
            assertEquals("remembered for later", mode, EvenDolby.after(Step.Apply, mode, EvenDolby.BRIGHT))
        }
    }

    @Test
    fun gameAndUnknownModesNeedNothing() {
        for (mode in listOf(EvenDolby.GAME, 6, null)) {
            assertEquals(Step.None, EvenDolby.next(on = true, calm = true, mode = mode, before = EvenDolby.DARK))
        }
    }

    @Test
    fun nothingHappensWhileTheFilmOrTheViewerIsBusy() {
        assertEquals(Step.None, EvenDolby.next(on = true, calm = false, mode = EvenDolby.BRIGHT, before = null))
        assertEquals(Step.None, EvenDolby.next(on = false, calm = false, mode = EvenDolby.GAME, before = EvenDolby.DARK))
    }

    @Test
    fun switchedOffTheOldModeComesBackOnce() {
        val undo = EvenDolby.next(on = false, calm = true, mode = EvenDolby.GAME, before = EvenDolby.CUSTOM)
        assertEquals(Step.Undo(EvenDolby.CUSTOM), undo)
        assertEquals(null, EvenDolby.after(undo, EvenDolby.GAME, EvenDolby.CUSTOM))
        assertEquals(Step.None, EvenDolby.next(on = false, calm = true, mode = EvenDolby.GAME, before = null))
    }
}
