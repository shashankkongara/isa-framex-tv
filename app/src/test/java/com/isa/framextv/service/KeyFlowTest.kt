package com.isa.framextv.service

import android.view.KeyEvent
import com.isa.framextv.data.Hotkey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyFlowTest {

    private class FakeHost : KeyFlow.Host<String> {
        override var panelShowing = false
        var panelUses = true
        var replayable = true
        val log = ArrayList<String>()

        override fun panelKey(event: String): Boolean {
            log.add("panel:$event")
            return panelUses
        }

        override fun openPanel() {
            log.add("open")
            panelShowing = true
        }

        override fun closePanel() {
            log.add("close")
            panelShowing = false
        }

        override fun toggleZoom() {
            log.add("toggle")
        }

        override fun buttonPressed() {
            log.add("button")
        }

        override fun canReplay(keyCode: Int) = replayable

        /** False stands for a press made through the helper, which takes its time. */
        var replayIsInstant = true

        override fun replay(keyCode: Int): Boolean {
            log.add("replay:$keyCode")
            return replayIsInstant
        }
    }

    private val host = FakeHost()
    private val flow = KeyFlow(host).apply { configure(Hotkey.DEFAULT, null) }
    private var pressNo = 0L

    private fun down(code: Int, now: Long, name: String = "d", repeat: Int = 0, downTime: Long = ++pressNo) =
        flow.onKey(code, true, repeat, downTime, now, name)

    private fun lateDown(code: Int, now: Long) = flow.onKey(code, true, 0, ++pressNo, now, "d", late = true)

    private fun up(code: Int, now: Long, name: String = "u") = flow.onKey(code, false, 0, pressNo, now, name)

    private val back = KeyEvent.KEYCODE_BACK
    private val left = KeyEvent.KEYCODE_DPAD_LEFT
    private val menu = KeyEvent.KEYCODE_MENU

    @Test
    fun shortBackIsHeldBackThenReplayed() {
        assertTrue(down(back, 0))
        assertEquals(450, flow.deadlineMs)
        assertTrue(up(back, 120))
        assertEquals(listOf("replay:$back", "button"), host.log)
        assertEquals(GestureMachine.NO_DEADLINE, flow.deadlineMs)
    }

    @Test
    fun holdingBackOpensThePanelAndTheReleaseIsSwallowed() {
        assertTrue(down(back, 0))
        flow.onTimer(450)
        assertEquals(listOf("open"), host.log)
        assertTrue(down(back, 500, repeat = 1, downTime = pressNo))
        assertTrue(up(back, 800))
        // Neither the repeat nor the release reached the panel that has just opened.
        assertEquals(listOf("open"), host.log)
    }

    @Test
    fun aRepeatSentAsAFreshPressIsStillARepeat() {
        assertTrue(down(back, 0))
        assertTrue(down(back, 100, downTime = pressNo))
        assertEquals(450, flow.deadlineMs)
        assertTrue(up(back, 200))
        assertEquals(listOf("replay:$back", "button"), host.log)
    }

    /** A remote that repeats by itself, as Android 12 passes it on: each repeat looks like a new press. */
    private fun holdOnSelfRepeatingRemote(code: Int, firstRepeat: Long, until: Long, every: Long = 110L) {
        down(code, 0)
        var now = firstRepeat
        while (now <= until) {
            // The timer in KeyRouter runs between the events.
            if (flow.deadlineMs in 0..now) flow.onTimer(flow.deadlineMs)
            assertTrue(down(code, now))
            now += every
        }
        assertTrue(up(code, now))
    }

    @Test
    fun holdingBackOpensThePanelOnARemoteThatRepeatsByItself() {
        holdOnSelfRepeatingRemote(back, firstRepeat = 110, until = 3_000)
        assertEquals(listOf("open"), host.log)
    }

    @Test
    fun aLateFirstRepeatDoesNotCloseThePanelThatHasJustOpened() {
        holdOnSelfRepeatingRemote(back, firstRepeat = 500, until = 1_500)
        assertEquals(listOf("open"), host.log)
    }

    @Test
    fun twoQuickPressesAreNotTakenForAHold() {
        flow.configure(Hotkey(menu, Hotkey.Gesture.DOUBLE), null)
        down(menu, 0)
        up(menu, 40)
        down(menu, 120)
        up(menu, 160)
        assertEquals(listOf("open"), host.log)
    }

    @Test
    fun aPressAfterALostReleaseIsANewPress() {
        down(back, 0)
        flow.onTimer(450)
        host.panelShowing = false
        host.log.clear()
        // The release never came. Much later the button is pressed again, and only briefly.
        assertTrue(down(back, 5_000))
        assertTrue(up(back, 5_080))
        assertEquals(listOf("replay:$back", "button"), host.log)
    }

    @Test
    fun aPressTheAppAlreadyHasIsNotPressedForItAgain() {
        assertFalse(lateDown(back, 0))
        assertEquals(GestureMachine.NO_DEADLINE, flow.deadlineMs)
        assertFalse(flow.onKey(back, false, 0, pressNo, 100, "u", late = true))
        // The app acts on it, so it still counts as a button press; nothing is replayed.
        assertEquals(listOf("button"), host.log)
        // The next press, handled in time, is an ordinary one.
        assertTrue(down(back, 900))
    }

    @Test
    fun aPressTheAppAlreadyHasDoesNothingInThePanel() {
        host.panelShowing = true
        assertFalse(lateDown(left, 0))
        assertFalse(up(left, 60))
        assertEquals(listOf("button"), host.log)
    }

    @Test
    fun aWaitingCaptureTakesALatePressToo() {
        var got: String? = null
        flow.captureNext { got = it }
        lateDown(menu, 0)
        assertEquals("d", got)
        assertFalse(flow.isCapturing)
    }

    @Test
    fun theReplayedPressIsLetThroughWhenItComesBack() {
        down(back, 0)
        up(back, 100)
        host.log.clear()
        assertFalse(down(back, 150))
        assertFalse(up(back, 180))
        assertTrue(host.log.isEmpty())
        // After the guard a press is handled as usual again.
        assertTrue(down(back, 1_000))
    }

    @Test
    fun aPressStillOnItsWayIsLetThroughHoweverLateItComesBack() {
        flow.configure(Hotkey(menu, Hotkey.Gesture.LONG), null)
        host.replayIsInstant = false
        down(menu, 0)
        up(menu, 100)
        assertEquals(listOf("replay:$menu", "button"), host.log)
        host.log.clear()
        // The helper took two seconds; its press must not be kept back and pressed again.
        assertFalse(down(menu, 2_100))
        assertFalse(up(menu, 2_110))
        flow.replayDone(menu, made = true, nowMs = 2_120)
        assertTrue(host.log.isEmpty())
        // It came back, so the next press is the viewer's again.
        assertTrue(down(menu, 2_200))
    }

    @Test
    fun onceAPressOnItsWayHasBeenMadeTheGuardIsShort() {
        flow.configure(Hotkey(menu, Hotkey.Gesture.LONG), null)
        host.replayIsInstant = false
        down(menu, 0)
        up(menu, 100)
        flow.replayDone(menu, made = true, nowMs = 150)
        // Injected presses do not come back on this device: the viewer's next press counts.
        assertTrue(down(menu, 150 + KeyFlow.REPLAY_GUARD_MS))
    }

    @Test
    fun aPressThatCouldNotBeMadeLeavesNoGuard() {
        flow.configure(Hotkey(menu, Hotkey.Gesture.LONG), null)
        host.replayIsInstant = false
        down(menu, 0)
        up(menu, 100)
        flow.replayDone(menu, made = false, nowMs = 120)
        assertTrue(down(menu, 130))
        // A late answer for a key that is not waited for changes nothing.
        flow.replayDone(left, made = true, nowMs = 140)
        assertFalse(down(left, 150))
    }

    @Test
    fun aKeyThatCannotBeReplayedIsOnlyWatched() {
        host.replayable = false
        flow.configure(Hotkey(menu, Hotkey.Gesture.LONG), null)
        assertFalse(down(menu, 0))
        assertEquals(listOf("button"), host.log)
        flow.onTimer(450)
        assertEquals(listOf("button", "open"), host.log)
        assertFalse(down(menu, 500, repeat = 1, downTime = pressNo))
        assertFalse(up(menu, 700))
        // The rest of that press still belongs to the app, not to the panel.
        assertEquals(listOf("button", "open"), host.log)
    }

    @Test
    fun otherButtonsCountOnceAndVolumeNeverCounts() {
        assertFalse(down(left, 0))
        assertFalse(down(left, 50, repeat = 1, downTime = pressNo))
        assertFalse(up(left, 90))
        assertEquals(listOf("button"), host.log)
        host.log.clear()
        assertFalse(down(KeyEvent.KEYCODE_VOLUME_UP, 100))
        assertFalse(up(KeyEvent.KEYCODE_VOLUME_UP, 150))
        assertFalse(down(KeyEvent.KEYCODE_POWER, 200))
        assertTrue(host.log.isEmpty())
    }

    @Test
    fun whileThePanelShowsEveryKeyGoesToIt() {
        host.panelShowing = true
        assertTrue(down(left, 0, "ld"))
        assertTrue(down(left, 60, "lr", repeat = 1, downTime = pressNo))
        assertTrue(up(left, 90, "lu"))
        assertEquals(listOf("panel:ld", "panel:lr", "panel:lu"), host.log)
        host.log.clear()
        host.panelUses = false
        assertFalse(down(left, 200, "ld"))
        assertFalse(up(left, 250, "lu"))
        assertEquals(listOf("panel:ld", "panel:lu"), host.log)
    }

    @Test
    fun aPressThePanelTookStaysTakenAfterThePanelCloses() {
        host.panelShowing = true
        assertTrue(down(left, 0, "ld"))
        host.panelShowing = false
        assertTrue(up(left, 80, "lu"))
        assertEquals(listOf("panel:ld"), host.log)
    }

    @Test
    fun holdingTheHotkeyAgainClosesThePanel() {
        host.panelShowing = true
        assertTrue(down(back, 0, "bd"))
        assertEquals(listOf("panel:bd"), host.log)
        flow.onTimer(450)
        assertEquals(listOf("panel:bd", "close"), host.log)
        assertTrue(up(back, 600, "bu"))
        assertEquals(listOf("panel:bd", "close"), host.log)
    }

    @Test
    fun aHoldThatThePanelAlreadyClosedOnDoesNotOpenItAgain() {
        host.panelShowing = true
        down(back, 0, "bd")
        host.panelShowing = false
        flow.onTimer(450)
        up(back, 600, "bu")
        assertEquals(listOf("panel:bd"), host.log)
        assertFalse(host.panelShowing)
    }

    @Test
    fun singlePressHotkeyTogglesThePanel() {
        flow.configure(Hotkey(menu, Hotkey.Gesture.SINGLE), null)
        assertTrue(down(menu, 0))
        assertTrue(up(menu, 60))
        assertEquals(listOf("open"), host.log)
        assertTrue(down(menu, 500))
        assertTrue(up(menu, 560))
        assertEquals(listOf("open", "close"), host.log)
    }

    @Test
    fun doublePressOpensAndALonePressIsReplayed() {
        flow.configure(Hotkey(menu, Hotkey.Gesture.DOUBLE), null)
        assertTrue(down(menu, 0))
        assertTrue(up(menu, 60))
        assertTrue(down(menu, 200))
        assertTrue(up(menu, 260))
        assertEquals(listOf("open"), host.log)
        host.panelShowing = false
        host.log.clear()

        assertTrue(down(menu, 1_000))
        assertTrue(up(menu, 1_060))
        assertEquals(1_350, flow.deadlineMs)
        flow.onTimer(1_350)
        assertEquals(listOf("replay:$menu", "button"), host.log)
    }

    @Test
    fun doublePressInThePanelClosesItWithoutReachingTheApp() {
        flow.configure(Hotkey(menu, Hotkey.Gesture.DOUBLE), null)
        host.panelShowing = true
        host.panelUses = false
        assertFalse(down(menu, 0, "1d"))
        assertFalse(up(menu, 60, "1u"))
        assertTrue(down(menu, 200, "2d"))
        assertTrue(up(menu, 260, "2u"))
        assertEquals(listOf("panel:1d", "panel:1u", "close"), host.log)
    }

    @Test
    fun theToggleKeySwitchesTheZoomButNotWhileThePanelShows() {
        flow.configure(Hotkey.DEFAULT, Hotkey(menu, Hotkey.Gesture.SINGLE))
        assertTrue(down(menu, 0))
        assertTrue(up(menu, 50))
        assertEquals(listOf("toggle"), host.log)
        host.log.clear()
        host.panelShowing = true
        assertTrue(down(menu, 500, "md"))
        assertTrue(up(menu, 550, "mu"))
        assertEquals(listOf("panel:md", "panel:mu"), host.log)
    }

    @Test
    fun aToggleKeyOnTheHotkeysButtonIsIgnored() {
        flow.configure(Hotkey.DEFAULT, Hotkey(back, Hotkey.Gesture.DOUBLE))
        down(back, 0)
        flow.onTimer(450)
        up(back, 500)
        assertEquals(listOf("open"), host.log)
    }

    @Test
    fun captureGetsTheNextPressOnlyAndSwallowsItsRelease() {
        var got: String? = null
        // The press that armed the capture is still down: its release is not the "next press".
        assertFalse(down(left, 0))
        flow.captureNext { got = it }
        assertFalse(up(left, 40))
        assertNull(got)
        assertTrue(flow.isCapturing)

        assertTrue(down(back, 100, "picked"))
        assertEquals("picked", got)
        assertFalse(flow.isCapturing)
        assertTrue(up(back, 160))
        assertEquals(GestureMachine.NO_DEADLINE, flow.deadlineMs)
        // The press after that is an ordinary one again.
        host.log.clear()
        assertFalse(down(left, 300))
        assertEquals(listOf("button"), host.log)
    }

    @Test
    fun captureCanBeCalledOff() {
        flow.captureNext { throw AssertionError("must not be called") }
        flow.captureNext(null)
        assertFalse(down(left, 0))
    }

    @Test
    fun theTailOfAPressNobodySawStartIsLeftAlone() {
        assertFalse(down(back, 0, repeat = 3))
        assertFalse(up(back, 50))
        assertEquals(GestureMachine.NO_DEADLINE, flow.deadlineMs)
        assertTrue(host.log.isEmpty())
    }
}
