package com.isa.framextv.service

import android.view.KeyEvent
import com.isa.framextv.data.Hotkey

/** What to do with one key event, as [GestureMachine] decided. */
data class GestureStep(
    /** Keep this event from the app. */
    val consume: Boolean,
    /** The gesture is complete: do what the button is for. */
    val fire: Boolean = false,
    /** A press that was kept from the app turned out not to be the gesture: press it for the app now. */
    val replay: Boolean = false,
)

/**
 * Recognises one gesture (single press, long press or double press) on one button.
 *
 * Pure logic: the caller passes the time in, and after every call reads [deadlineMs] to know when
 * to call [onTimer]. A press is either "owned" (kept from the app, and replayed if it turns out to
 * be an ordinary press) or only watched (the app gets every event). Which of the two is decided
 * when the press starts, because an event that has been passed on cannot be taken back.
 */
class GestureMachine(
    /** The gesture this machine waits for. */
    val gesture: Hotkey.Gesture,
) {

    private enum class State {
        IDLE,

        /** Long press: the button is down and the timer is running. */
        LONG_HELD,

        /** Double press: the first press is down. */
        FIRST_HELD,

        /** Double press: the first press was let go; waiting for the second. */
        FIRST_UP,

        /** The gesture is over but the button is still down. */
        DONE_HELD,
    }

    private var state = State.IDLE
    private var owned = false
    private var startedAt = 0L

    /** When [onTimer] must be called (same clock as the events), or -1 when no timer is needed. */
    var deadlineMs: Long = NO_DEADLINE
        private set

    /** True when no press is being followed. */
    val isIdle: Boolean get() = state == State.IDLE

    /**
     * The button went down. [repeat] is true for the repeats a held button sends. [replayable]
     * says whether a press kept from the app could be pressed for it afterwards; it only matters
     * when a press starts.
     */
    fun onDown(nowMs: Long, repeat: Boolean, replayable: Boolean): GestureStep {
        if (repeat) {
            return when (state) {
                State.IDLE, State.FIRST_UP -> GestureStep(consume = false)
                // The timer should have fired by now; a late timer must not lose the long press.
                State.LONG_HELD -> if (nowMs >= deadlineMs) longPressDone() else GestureStep(owned)
                State.FIRST_HELD, State.DONE_HELD -> GestureStep(owned)
            }
        }
        return when (gesture) {
            Hotkey.Gesture.SINGLE -> {
                state = State.DONE_HELD
                owned = true
                deadlineMs = NO_DEADLINE
                GestureStep(consume = true, fire = true)
            }
            Hotkey.Gesture.LONG -> {
                state = State.LONG_HELD
                owned = replayable
                startedAt = nowMs
                deadlineMs = nowMs + LONG_PRESS_MS
                GestureStep(owned)
            }
            Hotkey.Gesture.DOUBLE -> {
                if (state == State.FIRST_UP && nowMs - startedAt <= DOUBLE_PRESS_MS) {
                    state = State.DONE_HELD
                    deadlineMs = NO_DEADLINE
                    GestureStep(owned, fire = true)
                } else {
                    // A first press that was kept back and never answered still has to reach the app.
                    val overdue = state == State.FIRST_UP && owned
                    state = State.FIRST_HELD
                    owned = replayable
                    startedAt = nowMs
                    deadlineMs = nowMs + DOUBLE_PRESS_MS
                    GestureStep(owned, replay = overdue)
                }
            }
        }
    }

    /** The button was let go. */
    fun onUp(nowMs: Long): GestureStep = when (state) {
        State.IDLE, State.FIRST_UP -> GestureStep(consume = false)
        State.LONG_HELD ->
            if (nowMs >= deadlineMs) {
                val step = longPressDone()
                state = State.IDLE
                step
            } else {
                state = State.IDLE
                deadlineMs = NO_DEADLINE
                GestureStep(owned, replay = owned)
            }
        State.FIRST_HELD -> {
            state = State.FIRST_UP
            GestureStep(owned)
        }
        State.DONE_HELD -> {
            state = State.IDLE
            GestureStep(owned)
        }
    }

    /** Call when the clock reaches [deadlineMs]. The step's [GestureStep.consume] has no meaning here. */
    fun onTimer(nowMs: Long): GestureStep {
        if (deadlineMs == NO_DEADLINE || nowMs < deadlineMs) return GestureStep(consume = false)
        return when (state) {
            State.LONG_HELD -> longPressDone()
            State.FIRST_HELD -> {
                // Held too long to be the first half of a double press: it is an ordinary press.
                state = State.DONE_HELD
                deadlineMs = NO_DEADLINE
                GestureStep(consume = false, replay = owned)
            }
            State.FIRST_UP -> {
                state = State.IDLE
                deadlineMs = NO_DEADLINE
                GestureStep(consume = false, replay = owned)
            }
            State.IDLE, State.DONE_HELD -> {
                deadlineMs = NO_DEADLINE
                GestureStep(consume = false)
            }
        }
    }

    /** Forget a press in progress. */
    fun reset() {
        state = State.IDLE
        deadlineMs = NO_DEADLINE
    }

    private fun longPressDone(): GestureStep {
        state = State.DONE_HELD
        deadlineMs = NO_DEADLINE
        return GestureStep(owned, fire = true)
    }

    companion object {
        /** [deadlineMs] when no timer is wanted. */
        const val NO_DEADLINE = -1L

        /** How long a button is held before it counts as a long press. */
        const val LONG_PRESS_MS = 450L

        /** The longest time from the first press to the second of a double press. */
        const val DOUBLE_PRESS_MS = 350L
    }
}

/** Facts about remote buttons that do not depend on the device. */
object KeyRules {

    private val QUIET_KEYS = setOf(
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_MUTE,
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_TV_POWER,
        KeyEvent.KEYCODE_SLEEP,
        KeyEvent.KEYCODE_SOFT_SLEEP,
        KeyEvent.KEYCODE_WAKEUP,
    )

    /** False for volume, power, sleep and wake-up: those do not bring up an app's menus. */
    fun bringsUpMenus(keyCode: Int): Boolean = keyCode !in QUIET_KEYS

    /** True for the buttons Android lets an accessibility service press by itself. */
    fun hasGlobalAction(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_HOME
}
