package com.isa.framextv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FramePaceTest {
    private fun table(vararg intervalsMs: Double): String = buildString {
        appendLine("16666666")
        var t = 1_000_000_000L
        appendLine("$t\t0\t0")
        for (ms in intervalsMs) {
            t += (ms * 1_000_000.0).toLong()
            appendLine("$t\t0\t0")
        }
    }

    @Test
    fun steadySixtyHertzFramesAreSteady() {
        assertEquals(FramePace(steady = true), FramePaceReader.read(table(*DoubleArray(40) { 16.6667 })))
    }

    @Test
    fun threeTwoPulldownIsNotSteady() {
        val cadence = DoubleArray(40) { if (it % 2 == 0) 50.0 else 33.3333 }
        assertEquals(FramePace(steady = false), FramePaceReader.read(table(*cadence)))
    }

    @Test
    fun tooFewFramesGivesNoClaim() {
        assertNull(FramePaceReader.read(null))
        assertNull(FramePaceReader.read(table(16.6667, 16.6667)))
    }
}
