package com.isa.framextv.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OptionsTest {

    @Test
    fun aValueOnTheListIsFoundExactly() {
        for ((index, value) in Options.PEEK_MS.withIndex()) assertEquals(index, Options.nearest(Options.PEEK_MS, value))
        for ((index, value) in Options.SETTLE_MS.withIndex()) assertEquals(index, Options.nearest(Options.SETTLE_MS, value))
        for ((index, value) in Options.GLIDE_MS.withIndex()) assertEquals(index, Options.nearest(Options.GLIDE_MS, value))
    }

    @Test
    fun theDefaultsOfTheSettingsAreOnTheLists() {
        // Settings.kt starts with 5 s, 1.2 s and 300 ms; each must show as itself, not as a neighbour.
        assertEquals(5_000L, Options.PEEK_MS[Options.nearest(Options.PEEK_MS, 5_000L)])
        assertEquals(1_200L, Options.SETTLE_MS[Options.nearest(Options.SETTLE_MS, 1_200L)])
        assertEquals(300L, Options.GLIDE_MS[Options.nearest(Options.GLIDE_MS, 300L)])
    }

    @Test
    fun aValueOffTheListShowsAsItsNearestNeighbour() {
        assertEquals(0, Options.nearest(Options.PEEK_MS, 1_000L))
        assertEquals(4, Options.nearest(Options.PEEK_MS, 30_000L))
        assertEquals(2, Options.nearest(Options.PEEK_MS, 6_000L))
        assertEquals(3, Options.nearest(Options.PEEK_MS, 7_000L))
        assertEquals(1, Options.nearest(Options.GLIDE_MS, 100L))
        assertEquals(3, Options.nearest(Options.GLIDE_MS, 1_000L))
        assertEquals(0, Options.nearest(Options.SETTLE_MS, 0L))
    }

    @Test
    fun halfWayGoesToTheEarlierOne() {
        assertEquals(0, Options.nearest(Options.PEEK_MS, 2_500L))
        assertEquals(0, Options.nearest(Options.GLIDE_MS, 75L))
    }

    @Test
    fun secondsUseNoMoreDigitsThanNeeded() {
        assertEquals("0.5", Options.seconds(500L))
        assertEquals("1.2", Options.seconds(1_200L))
        assertEquals("2", Options.seconds(2_000L))
        assertEquals("12", Options.seconds(12_000L))
        assertEquals("0.15", Options.seconds(150L))
        assertEquals("0.3", Options.seconds(300L))
        assertEquals("0.6", Options.seconds(600L))
        assertEquals("0.05", Options.seconds(50L))
        assertEquals("1.001", Options.seconds(1_001L))
        assertEquals("0", Options.seconds(0L))
        assertEquals("0", Options.seconds(-40L))
    }

    @Test
    fun serviceState() {
        assertEquals(ServiceState.ON, ServiceState.of(connected = true, listed = true))
        // Connected is what counts, whatever the settings say.
        assertEquals(ServiceState.ON, ServiceState.of(connected = true, listed = false))
        assertEquals(ServiceState.STUCK, ServiceState.of(connected = false, listed = true))
        assertEquals(ServiceState.OFF, ServiceState.of(connected = false, listed = false))
    }
}
