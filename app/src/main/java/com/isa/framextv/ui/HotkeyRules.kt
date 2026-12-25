package com.isa.framextv.ui

import android.view.KeyEvent
import com.isa.framextv.data.Hotkey

/**
 * Which remote buttons may open the panel or switch the zoom, and pressed how.
 *
 * Pure rules: only key code numbers are used, so this can be tested without a device.
 */
internal object HotkeyRules {

    /** What the viewer needs a button's ordinary single press for. */
    enum class Need {
        /** Getting around: OK, the arrows, Back, Home. */
        MOVING,

        /** The sound: volume up, down and mute. */
        SOUND,
    }

    /**
     * Why a single press of this button must keep doing its usual job, or null when the app may
     * take it. A hotkey pressed once is no longer passed on to apps, so taking one of these would
     * leave the viewer unable to steer the projector.
     */
    fun needOf(keyCode: Int): Need? = when (keyCode) {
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
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_HOME,
        -> Need.MOVING

        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE,
        -> Need.SOUND

        else -> null
    }

    /**
     * False for buttons that can never be a hotkey: the ones that switch the projector off or on,
     * and presses Android gives no key code for.
     */
    fun usable(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_TV_POWER,
        KeyEvent.KEYCODE_SLEEP,
        KeyEvent.KEYCODE_SOFT_SLEEP,
        KeyEvent.KEYCODE_WAKEUP,
        -> false

        else -> keyCode > 0
    }

    /**
     * True for the arrows and OK, which can never be a hotkey, however they are pressed. Apps use
     * them held (to wind through a film) and pressed quickly one after the other (to move down a
     * list); a hotkey would take the first away and slow the second down.
     */
    fun steers(keyCode: Int): Boolean =
        needOf(keyCode) == Need.MOVING && keyCode != KeyEvent.KEYCODE_BACK && keyCode != KeyEvent.KEYCODE_HOME

    /** True when the button may be used pressed this way. */
    fun allows(keyCode: Int, gesture: Hotkey.Gesture): Boolean =
        usable(keyCode) && !steers(keyCode) && (gesture != Hotkey.Gesture.SINGLE || needOf(keyCode) == null)

    /**
     * True when [other] is the same button, however it is pressed. One button cannot do both jobs:
     * the service (KeyFlow) then only listens for the one that opens the panel.
     */
    fun clashes(hotkey: Hotkey, other: Hotkey?): Boolean =
        other != null && hotkey.keyCode == other.keyCode
}
