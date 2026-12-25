package com.isa.framextv.engine

import com.isa.framextv.engine.EngineId.DISPLAY_CROP
import com.isa.framextv.engine.EngineId.DISPLAY_OVERSIZE
import com.isa.framextv.engine.EngineId.MAGNIFY
import com.isa.framextv.engine.EnginePlan.Now
import com.isa.framextv.engine.EnginePlan.Steps
import com.isa.framextv.engine.EnginePlan.Trouble
import com.isa.framextv.helper.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineChoiceTest {

    private fun pick(preferred: String?, vararg ready: EngineId, magnifierHeldOff: Boolean = false): EngineId? =
        EngineChoice.pick(preferred, magnifierHeldOff) { it in ready }

    @Test
    fun withNothingPreferredTheOrderIsCropOversizeMagnify() {
        assertEquals(DISPLAY_CROP, pick(null, DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY))
        assertEquals(DISPLAY_OVERSIZE, pick(null, DISPLAY_OVERSIZE, MAGNIFY))
        assertEquals(MAGNIFY, pick(null, MAGNIFY))
        assertNull(pick(null))
    }

    @Test
    fun autoAndUnknownNamesMeanTheDefaultOrder() {
        assertEquals(DISPLAY_CROP, pick("auto", DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY))
        assertEquals(DISPLAY_CROP, pick("", DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY))
        assertEquals(DISPLAY_CROP, pick("warp", DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY))
        // Keys are exact: the settings store them in lower case.
        assertEquals(DISPLAY_CROP, pick("MAGNIFY", DISPLAY_CROP, MAGNIFY))
    }

    @Test
    fun thePreferredEngineWinsWhenItIsReady() {
        assertEquals(MAGNIFY, pick("magnify", DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY))
        assertEquals(DISPLAY_OVERSIZE, pick("oversize", DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY))
        assertEquals(DISPLAY_CROP, pick("crop", DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY))
    }

    @Test
    fun aPreferredEngineThatIsNotReadyFallsBackToTheOrder() {
        assertEquals(MAGNIFY, pick("crop", MAGNIFY))
        assertEquals(MAGNIFY, pick("oversize", MAGNIFY))
        assertEquals(DISPLAY_CROP, pick("magnify", DISPLAY_CROP, DISPLAY_OVERSIZE))
        assertEquals(DISPLAY_OVERSIZE, pick("crop", DISPLAY_OVERSIZE, MAGNIFY))
        assertNull(pick("crop"))
    }

    @Test
    fun duringTheHoldOffTheMagnifierIsNotPicked() {
        assertNull(pick(null, MAGNIFY, magnifierHeldOff = true))
        assertNull(pick("magnify", MAGNIFY, magnifierHeldOff = true))
        // The display engines are not held back: when the helper returns they are used at once.
        assertEquals(DISPLAY_CROP, pick("magnify", DISPLAY_CROP, MAGNIFY, magnifierHeldOff = true))
        assertEquals(DISPLAY_OVERSIZE, pick(null, DISPLAY_OVERSIZE, MAGNIFY, magnifierHeldOff = true))
    }

    @Test
    fun everyEngineButTheVideoChipIsInTheOrderOnce() {
        // The video chip only works for a film that runs through it, so it is never a fallback.
        assertEquals(EngineId.values().toList() - EngineId.VIDEO, EngineChoice.ORDER)
        assertEquals(EngineId.VIDEO, EngineChoice.pick("video", magnifierHeldOff = false) { true })
        assertEquals(EngineId.DISPLAY_CROP, EngineChoice.pick("video", magnifierHeldOff = false) { it != EngineId.VIDEO })
        assertEquals(EngineId.DISPLAY_CROP, EngineChoice.pick("auto", magnifierHeldOff = false) { true })
        assertNull(EngineChoice.pick("auto", magnifierHeldOff = false) { it == EngineId.VIDEO })
    }
}

class HelperHoldOffTest {

    @Test
    fun nothingIsHeldBeforeAnythingHappened() {
        val hold = HelperHoldOff()
        assertFalse(hold.isHolding)
        assertFalse(hold.mayBeStuck(1_000_000))
        assertEquals(0L, hold.untilStuckMs(5))
    }

    @Test
    fun aZoomCountsAsStuckAfterTheWatchdogTimeAndTwoSeconds() {
        assertEquals(Protocol.WATCHDOG_MS + 2_000L, HelperHoldOff.STUCK_AFTER_MS)
        assertEquals(10_000L, HelperHoldOff.STUCK_AFTER_MS)
    }

    @Test
    fun losingTheLinkWithADisplayZoomOnHoldsTheMagnifierUntilTheLinkIsBack() {
        val hold = HelperHoldOff()
        hold.linkLost(nowMs = 50_000, displayZoomMayBeOn = true)
        assertTrue(hold.isHolding)
        assertEquals(10_000L, hold.untilStuckMs(50_000))
        assertEquals(1L, hold.untilStuckMs(59_999))
        assertFalse(hold.mayBeStuck(59_999))
        assertTrue(hold.mayBeStuck(60_000))
        assertEquals(0L, hold.untilStuckMs(90_000))
        // Time alone never ends it: nobody has said that the zoom is off.
        assertTrue(hold.isHolding)
        hold.linkBack()
        assertFalse(hold.isHolding)
        assertFalse(hold.mayBeStuck(90_000))
        assertEquals(0L, hold.untilStuckMs(90_000))
    }

    @Test
    fun losingTheLinkWithNoDisplayZoomHoldsNothing() {
        val hold = HelperHoldOff()
        hold.linkLost(nowMs = 50_000, displayZoomMayBeOn = false)
        assertFalse(hold.isHolding)
        assertFalse(hold.mayBeStuck(90_000))
    }

    @Test
    fun aSecondLossStartsTheTenSecondsAgain() {
        val hold = HelperHoldOff()
        hold.linkLost(nowMs = 50_000, displayZoomMayBeOn = true)
        hold.linkBack()
        hold.linkLost(nowMs = 56_000, displayZoomMayBeOn = true)
        assertFalse(hold.mayBeStuck(65_999))
        assertTrue(hold.mayBeStuck(66_000))
    }

    @Test
    fun aLossWithoutAZoomDoesNotEndARunningHold() {
        val hold = HelperHoldOff()
        hold.linkLost(nowMs = 50_000, displayZoomMayBeOn = true)
        hold.linkLost(nowMs = 51_000, displayZoomMayBeOn = false)
        assertTrue(hold.isHolding)
        assertTrue(hold.mayBeStuck(60_000))
    }

    @Test
    fun theLengthCanBeChosen() {
        val hold = HelperHoldOff(stuckAfterMs = 100)
        hold.linkLost(nowMs = 0, displayZoomMayBeOn = true)
        assertFalse(hold.mayBeStuck(99))
        assertTrue(hold.mayBeStuck(100))
    }
}

class EnginePlanTest {

    private fun steps(
        wantsZoom: Boolean,
        holder: EngineId? = null,
        target: EngineId? = null,
        holding: Boolean = false,
        alreadyOn: Boolean = false,
    ) = EnginePlan.steps(Now(wantsZoom, holder, target, holding, alreadyOn))

    @Test
    fun noZoomWantedAndNoneOnSendsNothing() {
        assertEquals(Steps(), steps(wantsZoom = false, target = DISPLAY_CROP))
        assertEquals(Steps(), steps(wantsZoom = false, target = null))
        assertEquals(Steps(), steps(wantsZoom = false, target = MAGNIFY, holding = true))
    }

    @Test
    fun theSameZoomAgainSendsNothing() {
        assertEquals(Steps(holder = DISPLAY_CROP), steps(wantsZoom = true, holder = DISPLAY_CROP, target = DISPLAY_CROP, alreadyOn = true))
        assertEquals(Steps(holder = MAGNIFY), steps(wantsZoom = true, holder = MAGNIFY, target = MAGNIFY, alreadyOn = true))
    }

    @Test
    fun aFirstZoomGoesToTheEngineInUse() {
        assertEquals(Steps(zoom = DISPLAY_CROP, holder = DISPLAY_CROP), steps(wantsZoom = true, target = DISPLAY_CROP))
        assertEquals(Steps(zoom = MAGNIFY, holder = MAGNIFY), steps(wantsZoom = true, target = MAGNIFY))
    }

    @Test
    fun aDifferentZoomGoesToTheSameEngineWithoutAReleaseInBetween() {
        assertEquals(
            Steps(zoom = DISPLAY_OVERSIZE, holder = DISPLAY_OVERSIZE),
            steps(wantsZoom = true, holder = DISPLAY_OVERSIZE, target = DISPLAY_OVERSIZE, alreadyOn = false),
        )
    }

    @Test
    fun takingTheZoomOffAsksTheEngineThatZoomed() {
        assertEquals(
            Steps(unzoom = DISPLAY_CROP, holder = DISPLAY_CROP),
            steps(wantsZoom = false, holder = DISPLAY_CROP, target = DISPLAY_CROP),
        )
        // Also when another engine would be picked now.
        assertEquals(
            Steps(unzoom = MAGNIFY, holder = MAGNIFY),
            steps(wantsZoom = false, holder = MAGNIFY, target = DISPLAY_CROP),
        )
        // Also while the helper cannot be reached: the request is tried, in case it can after all.
        assertEquals(
            Steps(unzoom = DISPLAY_CROP, holder = DISPLAY_CROP),
            steps(wantsZoom = false, holder = DISPLAY_CROP, target = null, holding = true),
        )
    }

    @Test
    fun anEngineStaysTheHolderUntilItHasConfirmedTakingItsZoomOff() {
        // Asked already and not turned down: nothing more is sent, but the engine is not forgotten.
        assertEquals(
            Steps(holder = DISPLAY_CROP),
            steps(wantsZoom = false, holder = DISPLAY_CROP, target = DISPLAY_CROP, alreadyOn = true),
        )
        // A zoom wanted on another engine before that: the first one is released at once, as ever.
        assertEquals(
            Steps(release = DISPLAY_CROP, zoom = MAGNIFY, jump = true, holder = MAGNIFY),
            steps(wantsZoom = true, holder = DISPLAY_CROP, target = MAGNIFY),
        )
    }

    @Test
    fun whenTheEngineChangesTheOldOneIsReleasedFirstAndTheNewOneJumps() {
        assertEquals(
            Steps(release = MAGNIFY, zoom = DISPLAY_CROP, jump = true, holder = DISPLAY_CROP),
            steps(wantsZoom = true, holder = MAGNIFY, target = DISPLAY_CROP, alreadyOn = true),
        )
        assertEquals(
            Steps(release = DISPLAY_CROP, zoom = DISPLAY_OVERSIZE, jump = true, holder = DISPLAY_OVERSIZE),
            steps(wantsZoom = true, holder = DISPLAY_CROP, target = DISPLAY_OVERSIZE, alreadyOn = true),
        )
        assertEquals(
            Steps(release = DISPLAY_OVERSIZE, zoom = MAGNIFY, jump = true, holder = MAGNIFY),
            steps(wantsZoom = true, holder = DISPLAY_OVERSIZE, target = MAGNIFY),
        )
    }

    @Test
    fun twoEnginesNeverHoldAZoomAtOnce() {
        // Whatever the state, a zoom is only sent to an engine other than the holder after the holder was released.
        val ids = listOf<EngineId?>(null, DISPLAY_CROP, DISPLAY_OVERSIZE, MAGNIFY)
        for (wantsZoom in listOf(true, false)) for (holder in ids) for (target in ids)
            for (holding in listOf(true, false)) for (alreadyOn in listOf(true, false)) {
                val now = Now(wantsZoom, holder, target, holding, alreadyOn)
                val s = EnginePlan.steps(now)
                if (s.zoom != null && holder != null && s.zoom != holder) assertEquals("$now", holder, s.release)
                // A zoom only ever goes to the engine picked, and that engine is then the holder.
                if (s.zoom != null) {
                    assertEquals("$now", target, s.zoom)
                    assertEquals("$now", target, s.holder)
                }
                // Nothing is zoomed when no zoom is wanted, there is nothing to complain about, and
                // the engine that zoomed stays known until it has confirmed taking its zoom off.
                if (!wantsZoom) {
                    assertNull("$now", s.zoom)
                    assertNull("$now", s.release)
                    assertNull("$now", s.trouble)
                    assertEquals("$now", holder, s.holder)
                    assertTrue("$now", s.unzoom == null || s.unzoom == holder)
                }
                // The holder afterwards is the old holder or the target, never a third engine.
                assertTrue("$now", s.holder == null || s.holder == holder || s.holder == target)
                // An engine is never released and kept.
                if (s.release != null) assertTrue("$now", s.holder != s.release)
            }
    }

    @Test
    fun withNoEngineReadyTheViewerIsToldSo() {
        assertEquals(Steps(trouble = Trouble.NONE_READY), steps(wantsZoom = true, target = null))
    }

    @Test
    fun anEngineThatStoppedBeingReadyIsReleased() {
        assertEquals(
            Steps(release = MAGNIFY, trouble = Trouble.NONE_READY),
            steps(wantsZoom = true, holder = MAGNIFY, target = null, alreadyOn = true),
        )
    }

    @Test
    fun duringTheHoldOffTheDisplayZoomIsLeftAloneAndTheViewerIsTold() {
        assertEquals(
            Steps(trouble = Trouble.HELPER_STOPPED, holder = DISPLAY_CROP),
            steps(wantsZoom = true, holder = DISPLAY_CROP, target = null, holding = true, alreadyOn = true),
        )
        assertEquals(
            Steps(trouble = Trouble.HELPER_STOPPED, holder = DISPLAY_OVERSIZE),
            steps(wantsZoom = true, holder = DISPLAY_OVERSIZE, target = null, holding = true),
        )
        // A zoom asked for during the hold-off, with nothing on: still nothing may zoom.
        assertEquals(Steps(trouble = Trouble.HELPER_STOPPED), steps(wantsZoom = true, target = null, holding = true))
    }

    @Test
    fun aMagnifierZoomIsTakenOffWhenTheHoldOffStarts() {
        // The helper may still be showing a zoom that was never confirmed off: the magnifier must not add to it.
        assertEquals(
            Steps(release = MAGNIFY, trouble = Trouble.HELPER_STOPPED),
            steps(wantsZoom = true, holder = MAGNIFY, target = null, holding = true, alreadyOn = true),
        )
    }

    @Test
    fun whenTheLinkReturnsTheZoomIsSentAgainToTheSameEngine() {
        // The manager clears "already on" for a display engine when the link comes back.
        assertEquals(
            Steps(zoom = DISPLAY_CROP, holder = DISPLAY_CROP),
            steps(wantsZoom = true, holder = DISPLAY_CROP, target = DISPLAY_CROP, alreadyOn = false),
        )
    }

    @Test
    fun aDisplayEngineThatCanNoLongerZoomGivesWayToTheMagnifier() {
        assertEquals(
            Steps(release = DISPLAY_CROP, zoom = MAGNIFY, jump = true, holder = MAGNIFY),
            steps(wantsZoom = true, holder = DISPLAY_CROP, target = MAGNIFY, holding = false),
        )
        // With no magnifier either, the display engine is let go and the viewer is told.
        assertEquals(
            Steps(release = DISPLAY_CROP, trouble = Trouble.NONE_READY),
            steps(wantsZoom = true, holder = DISPLAY_CROP, target = null, holding = false),
        )
    }
}
