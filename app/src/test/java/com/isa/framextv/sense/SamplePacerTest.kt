package com.isa.framextv.sense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SamplePacerTest {

    @Test
    fun letsTheFirstLookThrough() {
        assertTrue(SamplePacer().tryBegin(5_000L) > 0L)
    }

    @Test
    fun refusesALookTooSoonAfterTheLast() {
        val pacer = SamplePacer()
        pacer.finish(pacer.tryBegin(10_000L))
        assertEquals(0L, pacer.tryBegin(10_000L))
        assertEquals(0L, pacer.tryBegin(10_500L))
        assertEquals(0L, pacer.tryBegin(11_099L))
        assertTrue(pacer.tryBegin(11_100L) > 0L)
    }

    @Test
    fun countsFromWhenTheLookWasAskedForNotFromWhenItCameBack() {
        val pacer = SamplePacer()
        val ticket = pacer.tryBegin(10_000L)
        pacer.finish(ticket)
        // It came back at 10 900, but the 1.1 seconds run from 10 000.
        assertTrue(pacer.tryBegin(11_100L) > 0L)
    }

    @Test
    fun aRefusedLookDoesNotPushTheNextOneBack() {
        val pacer = SamplePacer()
        pacer.finish(pacer.tryBegin(10_000L))
        assertEquals(0L, pacer.tryBegin(11_000L))
        assertTrue(pacer.tryBegin(11_100L) > 0L)
    }

    @Test
    fun refusesWhileALookIsOnItsWay() {
        val pacer = SamplePacer()
        val ticket = pacer.tryBegin(10_000L)
        assertEquals(0L, pacer.tryBegin(12_000L))
        assertEquals(0L, pacer.tryBegin(15_000L))
        pacer.finish(ticket)
        assertTrue(pacer.tryBegin(15_001L) > 0L)
    }

    @Test
    fun givesUpOnALookThatNeverComesBack() {
        val pacer = SamplePacer()
        pacer.tryBegin(10_000L)
        assertEquals(0L, pacer.tryBegin(10_000L + SamplePacer.LOST_AFTER_MS - 1))
        assertTrue(pacer.tryBegin(10_000L + SamplePacer.LOST_AFTER_MS) > 0L)
    }

    @Test
    fun aLateAnswerDoesNotFreeANewerLook() {
        val pacer = SamplePacer()
        val lost = pacer.tryBegin(10_000L)
        val newer = pacer.tryBegin(10_000L + SamplePacer.LOST_AFTER_MS)
        assertNotEquals(lost, newer)
        pacer.finish(lost)
        assertEquals(0L, pacer.tryBegin(10_000L + SamplePacer.LOST_AFTER_MS + 2_000L))
        pacer.finish(newer)
        assertTrue(pacer.tryBegin(10_000L + SamplePacer.LOST_AFTER_MS + 2_000L) > 0L)
    }

    @Test
    fun stoppingFreesTheLookOnItsWayButKeepsTheGap() {
        val pacer = SamplePacer()
        pacer.tryBegin(10_000L)
        pacer.abandon()
        assertEquals(0L, pacer.tryBegin(10_400L))
        assertTrue(pacer.tryBegin(11_100L) > 0L)
    }

    @Test
    fun handsOutADifferentTicketEachTime() {
        val pacer = SamplePacer(minGapMs = 10L, lostAfterMs = 100L)
        val tickets = (0 until 5).map { step ->
            pacer.tryBegin(1_000L + step * 10L).also { pacer.finish(it) }
        }
        assertEquals(5, tickets.toSet().size)
        assertTrue(tickets.all { it > 0L })
    }

    @Test
    fun shrinksEveryScreenToTheSameSmallCopy() {
        assertEquals(PixelSize(480, 540), FrameShrink.sizeFor(1920, 1080))
        assertEquals(PixelSize(480, 540), FrameShrink.sizeFor(3840, 2160))
        assertEquals(PixelSize(480, 540), FrameShrink.sizeFor(1280, 720))
    }

    @Test
    fun neverBlowsUpASide() {
        // The zoomed part of a screen, as some zoom methods hand it over.
        assertEquals(PixelSize(480, 400), FrameShrink.sizeFor(1920, 400))
        assertEquals(PixelSize(320, 180), FrameShrink.sizeFor(320, 180))
        assertEquals(PixelSize(200, 540), FrameShrink.sizeFor(200, 1080))
        assertEquals(PixelSize(480, 16), FrameShrink.sizeFor(3840, 16))
    }

    @Test
    fun refusesFramesItCannotUse() {
        assertNull(FrameShrink.sizeFor(0, 0))
        assertNull(FrameShrink.sizeFor(-1920, 1080))
        assertNull(FrameShrink.sizeFor(1920, 8))
        assertNull(FrameShrink.sizeFor(8, 1080))
        assertNull(FrameShrink.sizeFor(7680, 4320))
    }
}
