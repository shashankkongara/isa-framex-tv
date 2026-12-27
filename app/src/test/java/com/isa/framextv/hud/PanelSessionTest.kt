package com.isa.framextv.hud

import android.view.KeyEvent
import com.isa.framextv.core.Presets
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.PictureSetting
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.SettingValue
import com.isa.framextv.core.Shape
import com.isa.framextv.core.SizeRange
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.core.ZoomPrefs
import com.isa.framextv.service.GestureMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelSessionTest {

    private fun PanelSession.goTo(row: PanelRow, state: PanelState = panelState()) {
        if (row.isPicture && !selected.isPicture) {
            goTo(PanelRow.PICTURE, state)
            press(PanelButton.OK, state)
        }
        while (selected.ordinal < row.ordinal) press(PanelButton.DOWN, state)
        while (selected.ordinal > row.ordinal) press(PanelButton.UP, state)
        assertEquals(row, selected)
    }

    private fun sessionOn(row: PanelRow) = PanelSession().apply { goTo(row) }

    private fun actions(vararg actions: PanelAction) = PanelSession.Outcome(actions.toList())

    @Test
    fun upAndDownMoveThroughTheRowsAndStopAtTheEnds() {
        val session = PanelSession()
        assertEquals(PanelRow.ZOOM, session.selected)
        // Up from the first row is the small page that closes apps.
        assertEquals(actions(), session.press(PanelButton.UP, panelState()))
        assertEquals(PanelRow.CLOSE_APP, session.selected)
        repeat(2) { assertEquals(actions(), session.press(PanelButton.UP, panelState())) }
        assertEquals(PanelRow.CLOSE_ALL, session.selected)
        repeat(2) { assertEquals(actions(), session.press(PanelButton.DOWN, panelState())) }
        assertEquals(PanelRow.ZOOM, session.selected)

        val visited = ArrayList<PanelRow>()
        repeat(PanelRow.ZOOM.page.size + 2) {
            visited.add(session.selected)
            assertEquals(actions(), session.press(PanelButton.DOWN, panelState()))
        }
        assertEquals(PanelRow.ZOOM.page + listOf(PanelRow.OPEN_APP, PanelRow.OPEN_APP), visited)
        session.press(PanelButton.UP, panelState())
        assertEquals(PanelRow.RESET, session.selected)
    }

    @Test
    fun theCloseRowsPickAndCloseOpenApps() {
        val session = sessionOn(PanelRow.CLOSE_APP)
        val open = panelState().copy(openCount = 2, closeName = "Netflix")
        assertEquals(actions(PanelAction.PickApp(true)), session.press(PanelButton.RIGHT, open))
        assertEquals(actions(PanelAction.CloseApp), session.press(PanelButton.OK, open))
        assertEquals(actions(), session.press(PanelButton.OK, panelState()))
        session.press(PanelButton.UP, open)
        assertEquals(
            PanelSession.Outcome(listOf(PanelAction.CloseAllApps, PanelAction.Close), closes = true),
            session.press(PanelButton.OK, open),
        )
    }

    @Test
    fun leftAndRightOnZoomChooseTheNeighbours() {
        val session = PanelSession()
        val state = panelState(choice = ZoomChoice.Auto)
        // The shape of most cinema films is one press away from Auto.
        assertEquals(actions(PanelAction.Choose(ZoomChoice.Aspect(2.39f))), session.press(PanelButton.RIGHT, state))
        assertEquals(actions(PanelAction.Choose(ZoomChoice.Off)), session.press(PanelButton.LEFT, state))
        assertEquals(
            actions(PanelAction.Choose(ZoomChoice.Aspect(2.0f))),
            session.press(PanelButton.RIGHT, panelState(choice = ZoomChoice.Aspect(2.39f))),
        )
    }

    @Test
    fun leftAndRightOnSizeStepThePrefsAndSayNothingAtTheEnds() {
        val session = sessionOn(PanelRow.SIZE)
        assertEquals(
            actions(PanelAction.ChangePrefs(ZoomPrefs(extra = 1.01f))),
            session.press(PanelButton.RIGHT, panelState()),
        )
        assertEquals(
            actions(PanelAction.ChangePrefs(ZoomPrefs(extra = 0.99f))),
            session.press(PanelButton.LEFT, panelState().copy(sizes = SizeRange(least = 0.5f))),
        )
        assertEquals(actions(), session.press(PanelButton.RIGHT, panelState(prefs = ZoomPrefs(extra = ZoomPrefs.MAX_EXTRA))))
        assertEquals(actions(), session.press(PanelButton.LEFT, panelState()))
    }

    @Test
    fun shapeGoesRoundItsThreeValues() {
        val session = sessionOn(PanelRow.SHAPE)
        fun right(from: Shape) = session.press(PanelButton.RIGHT, panelState(prefs = ZoomPrefs(shape = from)))
        fun left(from: Shape) = session.press(PanelButton.LEFT, panelState(prefs = ZoomPrefs(shape = from)))
        assertEquals(actions(PanelAction.ChangePrefs(ZoomPrefs(shape = Shape.BALANCED))), right(Shape.CROP))
        assertEquals(actions(PanelAction.ChangePrefs(ZoomPrefs(shape = Shape.STRETCH))), right(Shape.BALANCED))
        assertEquals(actions(PanelAction.ChangePrefs(ZoomPrefs(shape = Shape.CROP))), right(Shape.STRETCH))
        assertEquals(actions(PanelAction.ChangePrefs(ZoomPrefs(shape = Shape.STRETCH))), left(Shape.CROP))
    }

    @Test
    fun shapeCannotBeChangedWhenTheZoomMethodCannotStretch() {
        val session = sessionOn(PanelRow.SHAPE)
        val state = panelState(canStretch = false)
        assertEquals(actions(), session.press(PanelButton.RIGHT, state))
        assertEquals(actions(), session.press(PanelButton.LEFT, state))
        assertEquals(actions(), session.press(PanelButton.OK, state))
        assertEquals(PanelRow.SHAPE, session.selected)
    }

    @Test
    fun movePictureGoesUpWithRightAndDownWithLeft() {
        val session = sessionOn(PanelRow.MOVE)
        assertEquals(
            actions(PanelAction.ChangePrefs(ZoomPrefs(shiftY = 0.1f))),
            session.press(PanelButton.RIGHT, panelState()),
        )
        assertEquals(
            actions(PanelAction.ChangePrefs(ZoomPrefs(shiftY = -0.1f))),
            session.press(PanelButton.LEFT, panelState()),
        )
        assertEquals(actions(), session.press(PanelButton.RIGHT, panelState(prefs = ZoomPrefs(shiftY = 1f))))
        assertEquals(actions(), session.press(PanelButton.LEFT, panelState(prefs = ZoomPrefs(shiftY = -1f))))
    }

    @Test
    fun keepSubtitlesSwitchesWithEitherArrow() {
        val session = sessionOn(PanelRow.SUBTITLES)
        assertEquals(
            actions(PanelAction.ChangePrefs(ZoomPrefs(keepSubtitles = true))),
            session.press(PanelButton.RIGHT, panelState()),
        )
        assertEquals(
            actions(PanelAction.ChangePrefs(ZoomPrefs(keepSubtitles = false))),
            session.press(PanelButton.LEFT, panelState(prefs = ZoomPrefs(keepSubtitles = true))),
        )
    }

    @Test
    fun rememberGoesRoundFilmAppNotAtAll() {
        val session = sessionOn(PanelRow.REMEMBER)
        fun right(from: RememberScope) = session.press(PanelButton.RIGHT, panelState(remember = from))
        fun left(from: RememberScope) = session.press(PanelButton.LEFT, panelState(remember = from))
        assertEquals(actions(PanelAction.Remember(RememberScope.APP)), right(RememberScope.TITLE))
        assertEquals(actions(PanelAction.Remember(RememberScope.NONE)), right(RememberScope.APP))
        assertEquals(actions(PanelAction.Remember(RememberScope.TITLE)), right(RememberScope.NONE))
        assertEquals(actions(PanelAction.Remember(RememberScope.NONE)), left(RememberScope.TITLE))
    }

    @Test
    fun okOnARowWithAValueChangesNothing() {
        for (row in listOf(PanelRow.ZOOM, PanelRow.SIZE, PanelRow.SHAPE, PanelRow.MOVE, PanelRow.SUBTITLES, PanelRow.REMEMBER)) {
            val session = sessionOn(row)
            assertEquals(actions(), session.press(PanelButton.OK, panelState()))
            assertEquals(row, session.selected)
        }
    }

    @Test
    fun okOnCompareSwitchesBetweenThePictureAsItCameAndTheZoom() {
        val session = sessionOn(PanelRow.COMPARE)
        assertFalse(session.comparing)
        assertEquals(actions(PanelAction.Compare(true)), session.press(PanelButton.OK, panelState()))
        assertTrue(session.comparing)
        assertEquals(actions(PanelAction.Compare(false)), session.press(PanelButton.OK, panelState()))
        assertFalse(session.comparing)
        // Left and right have nothing to change here.
        assertEquals(actions(), session.press(PanelButton.LEFT, panelState()))
        assertEquals(actions(), session.press(PanelButton.RIGHT, panelState()))
    }

    @Test
    fun leavingTheCompareRowPutsTheZoomBack() {
        for (leave in listOf(PanelButton.UP, PanelButton.DOWN)) {
            val session = sessionOn(PanelRow.COMPARE)
            session.press(PanelButton.OK, panelState())
            assertEquals(actions(PanelAction.Compare(false)), session.press(leave, panelState()))
            assertFalse(session.comparing)
            // Not comparing any more: moving on says nothing further.
            assertEquals(actions(), session.press(leave, panelState()))
        }
        // Without a comparison on, leaving the row says nothing at all.
        assertEquals(actions(), sessionOn(PanelRow.COMPARE).press(PanelButton.UP, panelState()))
    }

    @Test
    fun backClosesAndEndsAComparisonFirst() {
        assertEquals(
            PanelSession.Outcome(listOf(PanelAction.Close), closes = true),
            PanelSession().press(PanelButton.BACK, panelState()),
        )
        val session = sessionOn(PanelRow.COMPARE)
        session.press(PanelButton.OK, panelState())
        assertEquals(
            PanelSession.Outcome(listOf(PanelAction.Compare(false), PanelAction.Close), closes = true),
            session.press(PanelButton.BACK, panelState()),
        )
        assertFalse(session.comparing)
    }

    @Test
    fun thePictureSettingsAreAPageOfTheirOwn() {
        val state = panelState().copy(picture = mapOf(PictureSetting.COLOUR to SettingValue(99, 50)))
        val session = PanelSession().apply { goTo(PanelRow.COLOUR, state) }
        assertEquals(actions(PanelAction.Tune(PictureSetting.COLOUR, 100)), session.press(PanelButton.RIGHT, state))
        assertEquals(actions(PanelAction.Tune(PictureSetting.COLOUR, 98)), session.press(PanelButton.LEFT, state))
        val full = state.copy(picture = mapOf(PictureSetting.COLOUR to SettingValue(100, 50)))
        assertEquals("the end of the scale", actions(), session.press(PanelButton.RIGHT, full))
        assertEquals("not known", actions(), session.press(PanelButton.RIGHT, panelState()))
        assertEquals("Back goes to the first page only", actions(), session.press(PanelButton.BACK, state))
        assertEquals(PanelRow.PICTURE, session.selected)
        assertTrue(session.press(PanelButton.BACK, state).closes)
    }

    @Test
    fun onePressChangesThePictureTypeAndClosesThePanel() {
        fun press(kind: PictureKind?) = sessionOn(PanelRow.KIND).press(PanelButton.OK, panelState().copy(kind = kind))
        assertEquals(
            PanelSession.Outcome(listOf(PanelAction.SwitchKind(PictureKind.HDR10), PanelAction.Close), closes = true),
            press(PictureKind.DOLBY_VISION),
        )
        assertEquals(PanelAction.SwitchKind(PictureKind.DOLBY_VISION), press(PictureKind.HDR10).actions.first())
        assertEquals(actions(), press(null))
    }

    @Test
    fun theArrowsChooseBetweenSmoothMotionAndNoStrips() {
        val session = sessionOn(PanelRow.DOLBY)
        val even = panelState().copy(dolbySmooth = false)
        assertEquals(actions(PanelAction.PreferSmoothDolby(true)), session.press(PanelButton.RIGHT, even))
        assertEquals(actions(PanelAction.PreferSmoothDolby(true)), session.press(PanelButton.LEFT, even))
        assertEquals(actions(PanelAction.PreferSmoothDolby(false)), session.press(PanelButton.RIGHT, even.copy(dolbySmooth = true)))
        assertEquals("no choice for HDR10", actions(), session.press(PanelButton.RIGHT, panelState()))
        assertFalse(session.repeats(PanelButton.RIGHT))
    }

    @Test
    fun okResetsWhenThereIsSomethingToReset() {
        val session = sessionOn(PanelRow.RESET)
        assertEquals(actions(PanelAction.Reset), session.press(PanelButton.OK, panelState()))
        assertEquals(actions(), session.press(PanelButton.OK, panelState().copy(isDefault = true)))
        assertEquals("the arrows do nothing", actions(), session.press(PanelButton.RIGHT, panelState()))
    }

    @Test
    fun okOnTheLastRowOpensTheAppAndClosesThePanel() {
        val session = sessionOn(PanelRow.OPEN_APP)
        assertEquals(
            PanelSession.Outcome(listOf(PanelAction.OpenApp, PanelAction.Close), closes = true),
            session.press(PanelButton.OK, panelState()),
        )
    }

    @Test
    fun stoppingAComparisonIsSaidOnce() {
        val session = sessionOn(PanelRow.COMPARE)
        assertEquals(emptyList<PanelAction>(), session.stopComparing())
        session.press(PanelButton.OK, panelState())
        assertEquals(listOf<PanelAction>(PanelAction.Compare(false)), session.stopComparing())
        assertEquals(emptyList<PanelAction>(), session.stopComparing())
    }

    @Test
    fun heldArrowsRepeatOnlyAlongTheRowsAndTheScales() {
        for (row in PanelRow.entries) {
            val session = sessionOn(row)
            val scale = row == PanelRow.SIZE || row == PanelRow.MOVE || row.setting != null
            assertTrue(session.repeats(PanelButton.UP) && session.repeats(PanelButton.DOWN))
            assertEquals(scale, session.repeats(PanelButton.LEFT))
            assertEquals(scale, session.repeats(PanelButton.RIGHT))
            assertFalse(session.repeats(PanelButton.OK) || session.repeats(PanelButton.BACK))
        }
    }

    @Test
    fun resetGoesBackToTheFirstRow() {
        val session = sessionOn(PanelRow.COMPARE)
        session.press(PanelButton.OK, panelState())
        session.reset()
        assertEquals(PanelRow.ZOOM, session.selected)
        assertFalse(session.comparing)
    }
}

class KeyGateTest {
    private val back = KeyEvent.KEYCODE_BACK
    private val ok = KeyEvent.KEYCODE_DPAD_CENTER
    private val right = KeyEvent.KEYCODE_DPAD_RIGHT

    // An event is given to the gate as Android stamps it: every event of one press carries the
    // time its button went down.
    private fun KeyGate.down(
        key: Int,
        repeat: Int = 0,
        showing: Boolean = true,
        pressedAt: Long = 100L,
        at: Long = pressedAt + repeat * 50L,
    ) = judge(KeyEvent.ACTION_DOWN, key, repeat, pressedAt, at, showing)

    private fun KeyGate.up(key: Int, showing: Boolean = true, pressedAt: Long = 100L) =
        judge(KeyEvent.ACTION_UP, key, 0, pressedAt, pressedAt + 60L, showing)

    private fun acts(button: PanelButton) = KeyGate.Verdict(true, button)

    @Test
    fun buttonsThePanelUnderstands() {
        assertEquals(PanelButton.UP, PanelButton.of(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(PanelButton.DOWN, PanelButton.of(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(PanelButton.LEFT, PanelButton.of(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(PanelButton.RIGHT, PanelButton.of(KeyEvent.KEYCODE_DPAD_RIGHT))
        for (key in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)) {
            assertEquals(PanelButton.OK, PanelButton.of(key))
        }
        for (key in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B)) {
            assertEquals(PanelButton.BACK, PanelButton.of(key))
        }
    }

    @Test
    fun everyOtherButtonPassesThrough() {
        val gate = KeyGate()
        val others = listOf(
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_MENU,
        )
        for (key in others) {
            assertNull(PanelButton.of(key))
            assertEquals(KeyGate.PASS, gate.down(key))
            assertEquals(KeyGate.PASS, gate.down(key, repeat = 1))
            assertEquals(KeyGate.PASS, gate.up(key))
        }
    }

    @Test
    fun aPressIsTakenGoingDownAndComingUp() {
        val gate = KeyGate()
        assertEquals(acts(PanelButton.RIGHT), gate.down(right))
        assertEquals(KeyGate.TAKEN, gate.up(right))
        // That press is over: a release with no press before it is not the panel's.
        assertEquals(KeyGate.PASS, gate.up(right))
    }

    @Test
    fun repeatsThatComeFromOutsideDoNotAct() {
        val gate = KeyGate()
        for (arrow in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            val button = PanelButton.of(arrow)!!
            assertEquals(acts(button), gate.down(arrow))
            // The panel times the repeats of a held arrow itself; acting on these too would double them.
            assertEquals(KeyGate.TAKEN, gate.down(arrow, repeat = 1))
            assertEquals(KeyGate.TAKEN, gate.down(arrow, repeat = 2))
            assertEquals(KeyGate.TAKEN, gate.up(arrow))
        }
        assertEquals(acts(PanelButton.OK), gate.down(ok))
        assertEquals(KeyGate.TAKEN, gate.down(ok, repeat = 1))
        assertEquals(KeyGate.TAKEN, gate.up(ok))
        assertEquals(acts(PanelButton.BACK), gate.down(back))
        assertEquals(KeyGate.TAKEN, gate.down(back, repeat = 3))
        assertEquals(KeyGate.TAKEN, gate.up(back))
    }

    @Test
    fun repeatsStampedAsNewPressesActOnce() {
        // A remote that repeats by itself, on Android 12: no repeat count and a new time on each.
        val gate = KeyGate()
        assertEquals(acts(PanelButton.OK), gate.down(ok, pressedAt = 100L))
        assertEquals(KeyGate.TAKEN, gate.down(ok, pressedAt = 600L))
        assertEquals(KeyGate.TAKEN, gate.down(ok, pressedAt = 710L))
        assertEquals(KeyGate.TAKEN, gate.up(ok, pressedAt = 710L))
        // Let go and pressed again at once: that is a new press.
        assertEquals(acts(PanelButton.OK), gate.down(ok, pressedAt = 800L))
        // Its release went missing; long after, the button counts again.
        assertEquals(acts(PanelButton.OK), gate.down(ok, pressedAt = 2_000L))
    }

    @Test
    fun aPanelThatOpensAgainTakesTheNextBackPress() {
        // The release of the Back press that closed the panel is not passed on to it.
        val gate = KeyGate()
        assertEquals(acts(PanelButton.BACK), gate.down(back, pressedAt = 100L))
        gate.reset()
        assertEquals(acts(PanelButton.BACK), gate.down(back, pressedAt = 600L))
    }

    @Test
    fun theBackPressThatClosesThePanelIsTakenToItsEnd() {
        val gate = KeyGate()
        assertEquals(acts(PanelButton.BACK), gate.down(back, showing = true))
        // The panel has closed. The app must see neither the rest of the hold nor the release.
        assertEquals(KeyGate.TAKEN, gate.down(back, repeat = 1, showing = false))
        assertEquals(KeyGate.TAKEN, gate.down(back, repeat = 2, showing = false))
        assertEquals(KeyGate.TAKEN, gate.up(back, showing = false))
        // The next Back press is the app's, start to finish.
        assertEquals(KeyGate.PASS, gate.down(back, showing = false, pressedAt = 900L))
        assertEquals(KeyGate.PASS, gate.down(back, repeat = 1, showing = false, pressedAt = 900L))
        assertEquals(KeyGate.PASS, gate.up(back, showing = false, pressedAt = 900L))
    }

    @Test
    fun aButtonHeldSinceBeforeThePanelOpenedIsKeptFromTheAppWithoutActing() {
        // A long press on Back or OK is the usual way to open the panel: it opens while the button
        // is still down, and the repeats that follow must neither close it again nor reach the app.
        val gate = KeyGate()
        assertEquals(KeyGate.TAKEN, gate.down(back, repeat = 9))
        assertEquals(KeyGate.TAKEN, gate.down(back, repeat = 10))
        assertEquals(KeyGate.TAKEN, gate.up(back))
    }

    @Test
    fun anArrowHeldSinceBeforeThePanelOpenedDoesNothingUntilPressedAgain() {
        // The viewer may have chosen a long press on an arrow to open the panel. What is left of
        // that press must not run through the Zoom row's choices.
        val gate = KeyGate()
        assertEquals(KeyGate.TAKEN, gate.down(right, repeat = 12))
        assertEquals(KeyGate.TAKEN, gate.down(right, repeat = 13))
        assertEquals(KeyGate.TAKEN, gate.up(right))
        assertEquals(acts(PanelButton.RIGHT), gate.down(right, pressedAt = 900L))
        assertEquals(KeyGate.TAKEN, gate.down(right, repeat = 1, pressedAt = 900L))
        assertEquals(KeyGate.TAKEN, gate.up(right, pressedAt = 900L))
    }

    @Test
    fun aReleaseWithNothingBeforeItIsLeftToTheService() {
        // Pressed before the panel opened and let go just after: whoever took the press going
        // down deals with its release.
        assertEquals(KeyGate.PASS, KeyGate().up(ok))
    }

    @Test
    fun whileHiddenNothingIsTaken() {
        val gate = KeyGate()
        for (key in listOf(KeyEvent.KEYCODE_DPAD_LEFT, ok, back)) {
            assertEquals(KeyGate.PASS, gate.down(key, showing = false))
            assertEquals(KeyGate.PASS, gate.down(key, repeat = 1, showing = false))
            assertEquals(KeyGate.PASS, gate.up(key, showing = false))
        }
    }

    @Test
    fun aPressWhoseReleaseNeverArrivedIsNotMistakenForALaterOne() {
        // A service may swallow the release of a press the panel took without passing it on.
        val gate = KeyGate()
        assertEquals(acts(PanelButton.RIGHT), gate.down(right, pressedAt = 100L))
        assertEquals(acts(PanelButton.BACK), gate.down(back, pressedAt = 200L))

        // Later, with the panel hidden, the same buttons belong to the app from start to finish.
        assertEquals(KeyGate.PASS, gate.down(back, repeat = 1, showing = false, pressedAt = 5_000L))
        assertEquals(KeyGate.PASS, gate.up(back, showing = false, pressedAt = 5_000L))

        // And an arrow held when the panel opens again does not act, though one acted before.
        assertEquals(KeyGate.TAKEN, gate.down(right, repeat = 7, pressedAt = 6_000L))
        assertEquals(KeyGate.TAKEN, gate.up(right, pressedAt = 6_000L))
    }

    @Test
    fun aReleaseFromAnotherPressIsNotTaken() {
        val gate = KeyGate()
        assertEquals(acts(PanelButton.BACK), gate.down(back, pressedAt = 100L))
        // Its release went missing; this one closes a press the app saw begin.
        assertEquals(KeyGate.PASS, gate.up(back, showing = false, pressedAt = 700L))
    }

    @Test
    fun eventsThatAreNeitherDownNorUpPassThrough() {
        val neither = 7
        assertEquals(KeyGate.PASS, KeyGate().judge(neither, ok, 0, 100L, 100L, showing = true))
    }
}

class HoldRepeatTest {
    private val left = KeyEvent.KEYCODE_DPAD_LEFT
    private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val hold = HoldRepeat()

    /** Lets the clock run as the panel's timer does and counts the steps up to [until]. */
    private fun steps(until: Long): Int {
        var count = 0
        while (hold.button != null && hold.nextMs <= until) if (hold.step(hold.nextMs) != null) count++
        return count
    }

    @Test
    fun aHeldArrowActsAgainUntilItIsLetGo() {
        hold.start(right, PanelButton.RIGHT, 1_000L)
        assertEquals(0, steps(until = 1_499L))
        assertNull(hold.step(1_499L))
        assertEquals(6, steps(until = 2_000L))
        assertEquals(PanelButton.RIGHT, hold.button)
        hold.onEvent(right, isUp = true)
        assertNull(hold.button)
        assertNull(hold.step(5_000L))
    }

    @Test
    fun anotherButtonGoingDownEndsItButARepeatOrAnotherReleaseDoesNot() {
        hold.start(right, PanelButton.RIGHT, 0L)
        hold.onEvent(right, isUp = false)
        hold.onEvent(left, isUp = true)
        assertEquals(PanelButton.RIGHT, hold.button)
        hold.onEvent(KeyEvent.KEYCODE_VOLUME_UP, isUp = false)
        assertNull(hold.button)
    }

    @Test
    fun oneHoldGoesFromAFullScreenToTheSmallestSizeAndALostReleaseEndsByItself() {
        hold.start(right, PanelButton.RIGHT, 0L)
        val range = SizeRange(least = 0.5f)
        var prefs = ZoomPrefs()
        repeat(steps(until = 60_000L)) { prefs = SizeSteps.less(prefs, range) }
        assertFalse(SizeSteps.canLess(prefs, range))
        assertNull(hold.button)
    }

    @Test
    fun aShortHoldOfTheButtonThatClosesThePanelDoesNotStep() {
        assertTrue(HoldRepeat.FIRST_AFTER_MS > GestureMachine.LONG_PRESS_MS)
    }
}
