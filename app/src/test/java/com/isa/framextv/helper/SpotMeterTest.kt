package com.isa.framextv.helper

import com.isa.framextv.core.Spot
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotMeterTest {

    /** A chip like the projector's: it measures the named point once per frame and answers with the last frame's value. */
    private class Chip(var there: Boolean = true) : SpotSource {
        var frames = 0
        var named = Spot(0, 0)
        var measured = 0
        fun frame() {
            frames++
            measured = named.x / 100
        }

        override fun swap(next: Spot): Int {
            check(there) { "no such service" }
            return measured.also { named = next }
        }
    }

    private val chip = Chip()
    private val meter = SpotMeter(chip, probeMs = 500L, nap = { chip.frame() })

    @Test
    fun everyPointGetsItsOwnValue() {
        val spots = listOf(700, 1_900, 3_100, 700, 9_300).map { Spot(it, 5_000) }
        assertEquals(listOf(7, 19, 31, 7, 93), meter.measure(spots))
        assertEquals("one frame for each", spots.size, chip.frames)
        assertEquals(listOf(50), meter.measure(listOf(Spot(5_000, 1))))
        assertEquals(emptyList<Int>(), meter.measure(emptyList()))
    }

    @Test
    fun aDeviceWithoutTheServiceSaysSo() {
        chip.there = false
        assertFalse(meter.isAvailable)
        assertThrows(IllegalStateException::class.java) { meter.measure(listOf(Spot(1, 1))) }
        chip.there = true
        assertTrue("it may still have been starting", meter.isAvailable)
    }

    @Test
    fun theAnswerOfTheMakersServiceIsRead() {
        assertEquals(205, HisenseSpots.brightness("{\"B\":45,\"G\":10,\"R\":205}"))
        assertEquals(0, HisenseSpots.brightness("{\"B\": 0, \"G\": 0, \"R\": 0}"))
        for (bad in listOf(null, "", "{}", "{\"B\":45,\"G\":10}", "error")) {
            assertThrows(IllegalStateException::class.java) { HisenseSpots.brightness(bad) }
        }
    }

    @Test
    fun aServiceThatHangsHoldsNobodyUp() {
        val hangs = AtomicBoolean(true)
        val wake = CountDownLatch(1)
        val asked = AtomicInteger()
        val source = object : SpotSource {
            override fun swap(next: Spot): Int {
                asked.incrementAndGet()
                if (hangs.get()) wake.await()
                return 7
            }
        }
        val stuck = SpotMeter(source, probeMs = 100L, limitMs = 200L, nap = {})
        val done = CountDownLatch(3)
        repeat(3) {
            thread(isDaemon = true) {
                runCatching { stuck.measure(listOf(Spot(1, 1))) }.onFailure { done.countDown() }
            }
        }
        assertTrue("measure() never comes back", done.await(5, TimeUnit.SECONDS))
        assertFalse(stuck.isAvailable)
        assertEquals("while one question is open no other is asked", 1, asked.get())
        hangs.set(false)
        wake.countDown()
        // The open question has to end first, on its own thread.
        val until = System.nanoTime() + 5_000_000_000L
        var answer: List<Int>? = null
        while (answer == null && System.nanoTime() < until) {
            answer = runCatching { stuck.measure(listOf(Spot(1, 1))) }.getOrNull()
            if (answer == null) Thread.sleep(10)
        }
        assertEquals("it works again by itself", listOf(7), answer)
    }

    @Test
    fun aSlowServiceIsNotAskedOnAfterTheLimit() {
        val asked = AtomicInteger()
        val slow = SpotMeter(
            object : SpotSource {
                override fun swap(next: Spot): Int = asked.incrementAndGet()
            },
            limitMs = 100L,
            nap = { Thread.sleep(30) },
        )
        assertThrows(Exception::class.java) { slow.measure(List(100) { Spot(it, it) }) }
        Thread.sleep(200)
        assertTrue("${asked.get()} points", asked.get() < 20)
    }
}
