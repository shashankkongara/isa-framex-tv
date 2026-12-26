package com.isa.framextv.core

import com.isa.framextv.core.EvenDolby.Memory
import com.isa.framextv.core.EvenDolby.Step
import org.junit.Assert.assertEquals
import org.junit.Test

class EvenDolbyTest {

    @Test
    fun itIsSetOnceAfterEachRestart() {
        var memory = Memory()
        assertEquals(Step.Apply, EvenDolby.next(true, true, 7, memory))
        memory = EvenDolby.after(Step.Apply, EvenDolby.DARK, 7, memory)
        assertEquals(Memory(7, EvenDolby.DARK), memory)
        // Another mode picked by hand is left alone until the next restart.
        assertEquals(Step.None, EvenDolby.next(true, true, 7, memory))
        assertEquals(Step.Apply, EvenDolby.next(true, true, 8, memory))
    }

    @Test
    fun aFilmThatIsNotEnlargedNeedsNothing() {
        assertEquals(Step.None, EvenDolby.next(true, false, 7, Memory()))
    }

    @Test
    fun switchedOffGoesBackOnceAndOnSetsItAgain() {
        val set = Memory(7, EvenDolby.CUSTOM)
        val undo = EvenDolby.next(false, false, 7, set)
        assertEquals(Step.Undo(EvenDolby.CUSTOM), undo)
        val undone = EvenDolby.after(undo, EvenDolby.GAME, 7, set)
        assertEquals(Memory(), undone)
        assertEquals(Step.None, EvenDolby.next(false, true, 7, undone))
        assertEquals(Step.Apply, EvenDolby.next(true, true, 7, undone))
    }

    @Test
    fun gameThatWasOnAlreadyDoesNotHideTheOlderMode() {
        assertEquals(EvenDolby.DARK, EvenDolby.after(Step.Apply, EvenDolby.GAME, 8, Memory(7, EvenDolby.DARK)).before)
        assertEquals(EvenDolby.BRIGHT, EvenDolby.after(Step.Apply, EvenDolby.GAME, 8, Memory()).before)
    }
}
