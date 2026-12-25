package com.isa.framextv.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryGateTest {

    private val second = 1_000L
    private val minute = 60 * second

    @Test
    fun theFirstTryNeedsNoWait() {
        val gate = RetryGate()
        assertTrue(gate.mayTry(0))
        assertTrue(gate.mayTry(123_456_789))
        assertEquals(30 * second, gate.waitMs)
    }

    @Test
    fun triesAreAtLeastThirtySecondsApart() {
        val gate = RetryGate()
        gate.onEnd(100 * second, RetryGate.Result.WORKED)
        assertFalse(gate.mayTry(100 * second))
        assertFalse(gate.mayTry(130 * second - 1))
        assertTrue(gate.mayTry(130 * second))
        assertTrue(gate.mayTry(500 * second))
    }

    @Test
    fun theWaitDoublesWithEveryFurtherFailureUpToTenMinutes() {
        val gate = RetryGate()
        val waits = ArrayList<Long>()
        var now = 0L
        repeat(9) {
            gate.onEnd(now, RetryGate.Result.FAILED)
            waits.add(gate.waitMs)
            assertFalse(gate.mayTry(now + gate.waitMs - 1))
            assertTrue(gate.mayTry(now + gate.waitMs))
            now += gate.waitMs
        }
        val expected = listOf(30 * second, minute, 2 * minute, 4 * minute, 8 * minute) + List(4) { 10 * minute }
        assertEquals(expected, waits)
    }

    @Test
    fun aSuccessPutsTheWaitBack() {
        val gate = RetryGate()
        repeat(5) { gate.onEnd(0, RetryGate.Result.FAILED) }
        assertEquals(8 * minute, gate.waitMs)
        gate.onEnd(0, RetryGate.Result.WORKED)
        assertEquals(30 * second, gate.waitMs)
        gate.onEnd(0, RetryGate.Result.FAILED)
        assertEquals(30 * second, gate.waitMs)
        gate.onEnd(0, RetryGate.Result.FAILED)
        assertEquals(minute, gate.waitMs)
    }

    @Test
    fun beingCalledOffCountsAsATryButNotAsAFailure() {
        val gate = RetryGate()
        gate.onEnd(0, RetryGate.Result.FAILED)
        gate.onEnd(0, RetryGate.Result.FAILED)
        gate.onEnd(10 * second, RetryGate.Result.STOPPED)
        assertEquals(minute, gate.waitMs)
        assertFalse(gate.mayTry(69 * second))
        assertTrue(gate.mayTry(70 * second))
    }

    @Test
    fun aManyFailuresLaterTheWaitIsStillTenMinutes() {
        val gate = RetryGate()
        repeat(10_000) { gate.onEnd(0, RetryGate.Result.FAILED) }
        assertEquals(10 * minute, gate.waitMs)
    }

    @Test
    fun otherLimitsCanBeGiven() {
        val gate = RetryGate(baseMs = 1_000, maxMs = 5_000)
        val waits = (1..5).map {
            gate.onEnd(0, RetryGate.Result.FAILED)
            gate.waitMs
        }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 5_000L, 5_000L), waits)
    }
}
