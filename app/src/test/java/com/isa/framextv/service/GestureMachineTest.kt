package com.isa.framextv.service

import com.isa.framextv.data.Hotkey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureMachineTest {

    @Test
    fun shortPressOfAnOwnedLongKeyIsReplayed() {
        val m = GestureMachine(Hotkey.Gesture.LONG)
        val down = m.onDown(1_000, repeat = false, replayable = true)
        assertTrue(down.consume)
        assertFalse(down.fire)
        assertEquals(1_450, m.deadlineMs)
        val up = m.onUp(1_200)
        assertTrue(up.consume)
        assertTrue(up.replay)
        assertFalse(up.fire)
        assertEquals(GestureMachine.NO_DEADLINE, m.deadlineMs)
        assertTrue(m.isIdle)
    }

    @Test
    fun longPressFiresOnTheTimerAndSwallowsTheRest() {
        val m = GestureMachine(Hotkey.Gesture.LONG)
        assertTrue(m.onDown(0, repeat = false, replayable = true).consume)
        assertFalse(m.onTimer(300).fire)
        val fired = m.onTimer(450)
        assertTrue(fired.fire)
        assertFalse(fired.replay)
        val repeat = m.onDown(500, repeat = true, replayable = true)
        assertTrue(repeat.consume)
        assertFalse(repeat.fire)
        val up = m.onUp(900)
        assertTrue(up.consume)
        assertFalse(up.replay)
        assertFalse(up.fire)
        assertTrue(m.isIdle)
    }

    @Test
    fun aLateTimerDoesNotLoseTheLongPress() {
        val m = GestureMachine(Hotkey.Gesture.LONG)
        m.onDown(0, repeat = false, replayable = true)
        val repeat = m.onDown(500, repeat = true, replayable = true)
        assertTrue(repeat.fire)
        assertFalse(m.onTimer(510).fire)

        val n = GestureMachine(Hotkey.Gesture.LONG)
        n.onDown(0, repeat = false, replayable = true)
        val up = n.onUp(600)
        assertTrue(up.fire)
        assertFalse(up.replay)
        assertTrue(n.isIdle)
    }

    @Test
    fun aWatchedLongKeyIsNeverConsumed() {
        val m = GestureMachine(Hotkey.Gesture.LONG)
        assertFalse(m.onDown(0, repeat = false, replayable = false).consume)
        assertFalse(m.onDown(100, repeat = true, replayable = false).consume)
        val fired = m.onTimer(450)
        assertTrue(fired.fire)
        assertFalse(fired.consume)
        assertFalse(m.onDown(500, repeat = true, replayable = false).consume)
        val up = m.onUp(700)
        assertFalse(up.consume)
        assertFalse(up.replay)
    }

    @Test
    fun aWatchedShortPressDoesNothing() {
        val m = GestureMachine(Hotkey.Gesture.LONG)
        m.onDown(0, repeat = false, replayable = false)
        val up = m.onUp(200)
        assertFalse(up.consume)
        assertFalse(up.replay)
        assertFalse(up.fire)
        assertFalse(m.onTimer(450).fire)
    }

    @Test
    fun singlePressFiresOnDownAndIsConsumed() {
        val m = GestureMachine(Hotkey.Gesture.SINGLE)
        val down = m.onDown(0, repeat = false, replayable = false)
        assertTrue(down.consume)
        assertTrue(down.fire)
        assertTrue(m.onDown(50, repeat = true, replayable = false).consume)
        assertFalse(m.onDown(60, repeat = true, replayable = false).fire)
        assertTrue(m.onUp(100).consume)
        assertEquals(GestureMachine.NO_DEADLINE, m.deadlineMs)
    }

    @Test
    fun doublePressFiresOnTheSecondPress() {
        val m = GestureMachine(Hotkey.Gesture.DOUBLE)
        assertTrue(m.onDown(0, repeat = false, replayable = true).consume)
        assertTrue(m.onUp(80).consume)
        val second = m.onDown(300, repeat = false, replayable = true)
        assertTrue(second.fire)
        assertTrue(second.consume)
        assertFalse(second.replay)
        assertTrue(m.onUp(380).consume)
        assertFalse(m.onTimer(400).replay)
        assertTrue(m.isIdle)
    }

    @Test
    fun aLoneOwnedPressIsReplayedAfterTheWait() {
        val m = GestureMachine(Hotkey.Gesture.DOUBLE)
        m.onDown(0, repeat = false, replayable = true)
        m.onUp(80)
        assertEquals(350, m.deadlineMs)
        assertFalse(m.onTimer(200).replay)
        val late = m.onTimer(350)
        assertTrue(late.replay)
        assertFalse(late.fire)
        assertTrue(m.isIdle)
    }

    @Test
    fun aLoneOwnedPressHeldPastTheWaitIsReplayedOnce() {
        val m = GestureMachine(Hotkey.Gesture.DOUBLE)
        m.onDown(0, repeat = false, replayable = true)
        assertTrue(m.onTimer(350).replay)
        val up = m.onUp(900)
        assertTrue(up.consume)
        assertFalse(up.replay)
        assertTrue(m.isIdle)
    }

    @Test
    fun aSecondPressThatComesTooLateStartsAgain() {
        val m = GestureMachine(Hotkey.Gesture.DOUBLE)
        m.onDown(0, repeat = false, replayable = true)
        m.onUp(80)
        // The timer never ran, so the first press is still owed to the app.
        val second = m.onDown(500, repeat = false, replayable = true)
        assertFalse(second.fire)
        assertTrue(second.replay)
        assertEquals(850, m.deadlineMs)
    }

    @Test
    fun watchedDoublePressFiresButConsumesNothing() {
        val m = GestureMachine(Hotkey.Gesture.DOUBLE)
        assertFalse(m.onDown(0, repeat = false, replayable = false).consume)
        assertFalse(m.onUp(80).consume)
        val second = m.onDown(200, repeat = false, replayable = false)
        assertTrue(second.fire)
        assertFalse(second.consume)
        assertFalse(m.onUp(260).consume)
    }

    @Test
    fun aWatchedLonePressIsNotReplayed() {
        val m = GestureMachine(Hotkey.Gesture.DOUBLE)
        m.onDown(0, repeat = false, replayable = false)
        m.onUp(80)
        val late = m.onTimer(350)
        assertFalse(late.replay)
        assertFalse(late.fire)
    }

    @Test
    fun eventsWithNoPressAreLeftAlone() {
        val m = GestureMachine(Hotkey.Gesture.LONG)
        assertFalse(m.onUp(10).consume)
        assertFalse(m.onDown(20, repeat = true, replayable = true).consume)
        assertFalse(m.onTimer(1_000).fire)
    }

    @Test
    fun resetForgetsThePress() {
        val m = GestureMachine(Hotkey.Gesture.LONG)
        m.onDown(0, repeat = false, replayable = true)
        m.reset()
        assertTrue(m.isIdle)
        assertEquals(GestureMachine.NO_DEADLINE, m.deadlineMs)
        assertFalse(m.onTimer(450).fire)
    }
}
