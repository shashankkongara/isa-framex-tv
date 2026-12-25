package com.isa.framextv.ui

import android.view.KeyEvent
import com.isa.framextv.data.Hotkey
import com.isa.framextv.data.Hotkey.Gesture
import com.isa.framextv.service.KeyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotkeyRulesTest {

    private val steering = listOf(
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_UP_LEFT,
        KeyEvent.KEYCODE_DPAD_UP_RIGHT,
        KeyEvent.KEYCODE_DPAD_DOWN_LEFT,
        KeyEvent.KEYCODE_DPAD_DOWN_RIGHT,
    )
    private val leaving = listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME)
    private val sound = listOf(
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE,
    )
    private val free = listOf(
        KeyEvent.KEYCODE_MENU,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_PROG_RED,
        KeyEvent.KEYCODE_CAPTIONS,
        KeyEvent.KEYCODE_SETTINGS,
        1001,
    )

    @Test
    fun theViewerNeedsTheButtonsThatSteerAndTheVolume() {
        for (key in steering + leaving) assertEquals(HotkeyRules.Need.MOVING, HotkeyRules.needOf(key))
        for (key in sound) assertEquals(HotkeyRules.Need.SOUND, HotkeyRules.needOf(key))
        for (key in free) assertNull(HotkeyRules.needOf(key))
    }

    @Test
    fun aSinglePressOfANeededButtonIsRefused() {
        for (key in leaving + sound) {
            assertFalse(HotkeyRules.steers(key))
            assertFalse(HotkeyRules.allows(key, Gesture.SINGLE))
            assertTrue(HotkeyRules.allows(key, Gesture.LONG))
            assertTrue(HotkeyRules.allows(key, Gesture.DOUBLE))
        }
    }

    @Test
    fun theArrowsAndOkAreRefusedHoweverTheyArePressed() {
        for (key in steering) {
            assertTrue(HotkeyRules.steers(key))
            for (gesture in Gesture.values()) assertFalse(HotkeyRules.allows(key, gesture))
        }
        for (key in free) assertFalse(HotkeyRules.steers(key))
    }

    @Test
    fun otherButtonsMayBePressedAnyWay() {
        for (key in free) {
            for (gesture in Gesture.values()) assertTrue(HotkeyRules.allows(key, gesture))
        }
    }

    @Test
    fun theDefaultIsAllowed() {
        assertTrue(HotkeyRules.allows(Hotkey.DEFAULT.keyCode, Hotkey.DEFAULT.gesture))
    }

    @Test
    fun powerButtonsAndNamelessPressesAreNeverUsed() {
        val never = listOf(
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_TV_POWER,
            KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_SOFT_SLEEP,
            KeyEvent.KEYCODE_WAKEUP,
            KeyEvent.KEYCODE_UNKNOWN,
            -1,
        )
        for (key in never) {
            assertFalse(HotkeyRules.usable(key))
            for (gesture in Gesture.values()) assertFalse(HotkeyRules.allows(key, gesture))
        }
        // The power buttons of other boxes do nothing to the projector and are fair game.
        assertTrue(HotkeyRules.usable(KeyEvent.KEYCODE_STB_POWER))
        assertTrue(HotkeyRules.usable(KeyEvent.KEYCODE_AVR_POWER))
    }

    @Test
    fun twoHotkeysClashWhenTheyShareAButton() {
        val holdBack = Hotkey(KeyEvent.KEYCODE_BACK, Gesture.LONG)
        assertTrue(HotkeyRules.clashes(holdBack, Hotkey(KeyEvent.KEYCODE_BACK, Gesture.LONG)))
        assertTrue(HotkeyRules.clashes(holdBack, Hotkey(KeyEvent.KEYCODE_BACK, Gesture.DOUBLE)))
        assertFalse(HotkeyRules.clashes(holdBack, Hotkey(KeyEvent.KEYCODE_MENU, Gesture.LONG)))
        assertFalse(HotkeyRules.clashes(holdBack, null))
    }

    /** Whatever pair the Remote button page lets through, the zoom service has to listen for both. */
    @Test
    fun aPairThatDoesNotClashWorksInTheService() {
        val panel = Hotkey.DEFAULT
        for (key in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU)) {
            val toggle = Hotkey(key, Gesture.DOUBLE)
            assertEquals(!HotkeyRules.clashes(toggle, panel), pressedTwiceToggles(panel, toggle))
        }
    }

    private fun pressedTwiceToggles(panel: Hotkey, toggle: Hotkey): Boolean {
        var toggled = false
        val flow = KeyFlow(
            object : KeyFlow.Host<String> {
                override val panelShowing = false
                override fun panelKey(event: String) = false
                override fun openPanel() = Unit
                override fun closePanel() = Unit
                override fun toggleZoom() {
                    toggled = true
                }
                override fun buttonPressed() = Unit
                override fun canReplay(keyCode: Int) = true
                override fun replay(keyCode: Int) = true
            },
        )
        flow.configure(panel, toggle)
        for (at in listOf(0L, 150L)) {
            flow.onKey(toggle.keyCode, down = true, repeatCount = 0, downTime = at, nowMs = at, event = "down")
            flow.onKey(toggle.keyCode, down = false, repeatCount = 0, downTime = at, nowMs = at + 60, event = "up")
        }
        flow.onTimer(1_000)
        return toggled
    }
}
