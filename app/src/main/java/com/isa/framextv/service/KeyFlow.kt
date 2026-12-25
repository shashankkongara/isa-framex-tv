package com.isa.framextv.service

import com.isa.framextv.data.Hotkey

/**
 * Decides where each remote button event goes: to a waiting capture, to the quick panel, to one of
 * the two gesture buttons, or on to the app.
 *
 * Pure logic, so it can be tested with a fake clock: [E] is whatever the caller uses for an event
 * (android.view.KeyEvent in the app). The fate of a press is settled when it starts, and its
 * repeats and its release follow it, so an app never sees half a press.
 */
class KeyFlow<E>(private val host: Host<E>) {

    /** What the flow needs from the rest of the app. */
    interface Host<E> {
        /** The quick panel is on screen. */
        val panelShowing: Boolean

        /** Hands one event to the panel. True when the panel used it. */
        fun panelKey(event: E): Boolean

        /** The hotkey asked for the panel. */
        fun openPanel()

        /** The hotkey was used again while the panel showed. */
        fun closePanel()

        /** The on/off button was used. */
        fun toggleZoom()

        /** A button that an app will act on was pressed. */
        fun buttonPressed()

        /** True when a press of [keyCode] that was kept from the app can be pressed for it later. */
        fun canReplay(keyCode: Int): Boolean

        /**
         * Presses [keyCode] for the app. Returns true when the press has been made by the time
         * this returns, and false when it is still on its way: [replayDone] must then be called
         * once it has been made or has failed.
         */
        fun replay(keyCode: Int): Boolean
    }

    private enum class Purpose { PANEL, TOGGLE }

    private class Binding(val keyCode: Int, val purpose: Purpose, val machine: GestureMachine) {
        /** The gesture began while the panel was showing, so it means "close". */
        var startedInPanel = false
    }

    private class Press(val downTime: Long, val consumed: Boolean, val toPanel: Boolean, val binding: Binding?) {
        /** When the last event of this press came. */
        var lastMs = 0L
    }

    private var hotkey: Binding? = null
    private var toggle: Binding? = null
    private val presses = HashMap<Int, Press>()
    private val replayedUntil = HashMap<Int, Long>()
    private var capture: ((E) -> Unit)? = null

    /** When [onTimer] must be called, or [GestureMachine.NO_DEADLINE]. Read it after every call. */
    val deadlineMs: Long
        get() {
            val a = hotkey?.machine?.deadlineMs ?: GestureMachine.NO_DEADLINE
            val b = toggle?.machine?.deadlineMs ?: GestureMachine.NO_DEADLINE
            return when {
                a == GestureMachine.NO_DEADLINE -> b
                b == GestureMachine.NO_DEADLINE -> a
                else -> minOf(a, b)
            }
        }

    /** True while a capture is waiting for the next press. */
    val isCapturing: Boolean get() = capture != null

    /**
     * Sets the two gesture buttons. An on/off button on the same key as the hotkey is ignored: one
     * key cannot be told apart into two gestures without delaying both.
     */
    fun configure(panelKey: Hotkey, toggleKey: Hotkey?) {
        hotkey = Binding(panelKey.keyCode, Purpose.PANEL, GestureMachine(panelKey.gesture))
        toggle = toggleKey?.takeIf { it.keyCode != panelKey.keyCode }
            ?.let { Binding(it.keyCode, Purpose.TOGGLE, GestureMachine(it.gesture)) }
    }

    /** The next press goes to [onKey] and nowhere else. Null stops waiting. */
    fun captureNext(onKey: ((E) -> Unit)?) {
        capture = onKey
    }

    /** Forget presses in progress and a waiting capture. */
    fun reset() {
        presses.clear()
        replayedUntil.clear()
        capture = null
        hotkey?.machine?.reset()
        toggle?.machine?.reset()
    }

    /**
     * One button event. [down] is true for a press or a repeat, false for a release; [downTime] is
     * the time the system says the button went down. [late] is true when the event has waited so
     * long that the system has given it to the app, or is about to. Returns true when the event
     * must be kept from the app.
     */
    fun onKey(
        keyCode: Int,
        down: Boolean,
        repeatCount: Int,
        downTime: Long,
        nowMs: Long,
        event: E,
        late: Boolean = false,
    ): Boolean {
        if (!down) {
            val press = presses.remove(keyCode) ?: return false
            press.binding?.let { act(it, it.machine.onUp(nowMs), nowMs) }
            if (press.toPanel && host.panelShowing) host.panelKey(event)
            return press.consumed
        }
        val press = presses[keyCode]
        if (press != null && continues(press, repeatCount, downTime, nowMs)) {
            press.lastMs = nowMs
            press.binding?.let { act(it, it.machine.onDown(nowMs, repeat = true, replayable = false), nowMs) }
            if (press.toPanel && host.panelShowing) host.panelKey(event)
            return press.consumed
        }
        // The tail of a press that began before anyone was listening belongs to the app.
        if (repeatCount > 0) return false
        val started = start(keyCode, downTime, nowMs, event, late)
        started.lastMs = nowMs
        presses[keyCode] = started
        return started.consumed
    }

    /**
     * True when a button going down is only [press] still being held. Some remotes send the
     * repeats of a held button as fresh presses. Android 14 stamps those with the time of the
     * first one; Android 12 gives each a time of its own, so there only the missing release tells.
     */
    private fun continues(press: Press, repeatCount: Int, downTime: Long, nowMs: Long): Boolean =
        repeatCount > 0 || press.downTime == downTime || nowMs - press.lastMs < HELD_GAP_MS

    /**
     * A press that [Host.replay] left on its way has now been made ([made]) or could not be.
     * Until this is called the key is let through untouched, however long the press takes: were
     * it taken for a new press of the gesture button, it would be kept back and pressed again
     * without end.
     */
    fun replayDone(keyCode: Int, made: Boolean, nowMs: Long) {
        // No entry: the press has already come back through the filter, or everything was reset.
        if (keyCode !in replayedUntil) return
        if (made) replayedUntil[keyCode] = nowMs + REPLAY_GUARD_MS else replayedUntil.remove(keyCode)
    }

    /** Call when the clock reaches [deadlineMs]. */
    fun onTimer(nowMs: Long) {
        hotkey?.let { act(it, it.machine.onTimer(nowMs), nowMs) }
        toggle?.let { act(it, it.machine.onTimer(nowMs), nowMs) }
    }

    private fun start(keyCode: Int, downTime: Long, nowMs: Long, event: E, late: Boolean): Press {
        capture?.let { waiting ->
            capture = null
            waiting(event)
            return Press(downTime, consumed = true, toPanel = false, binding = null)
        }
        // A press this app made for the app may come back through the filter: let it through.
        val guard = replayedUntil.remove(keyCode)
        if (guard != null && nowMs < guard) return Press(downTime, consumed = false, toPanel = false, binding = null)
        // The app has this press already. Acting on it here too, or pressing it for the app
        // again, would make one press of Back count twice.
        if (late) {
            if (KeyRules.bringsUpMenus(keyCode)) host.buttonPressed()
            return Press(downTime, consumed = false, toPanel = false, binding = null)
        }

        val showing = host.panelShowing
        val binding = when {
            hotkey?.keyCode == keyCode -> hotkey
            !showing && toggle?.keyCode == keyCode -> toggle
            else -> null
        }
        if (binding == null) {
            if (showing) return Press(downTime, host.panelKey(event), toPanel = true, binding = null)
            if (KeyRules.bringsUpMenus(keyCode)) host.buttonPressed()
            return Press(downTime, consumed = false, toPanel = false, binding = null)
        }

        if (binding.machine.isIdle) binding.startedInPanel = showing
        // While the panel shows, its buttons are never held back: the panel must feel direct.
        val step = binding.machine.onDown(nowMs, repeat = false, replayable = !showing && host.canReplay(keyCode))
        act(binding, step, nowMs)
        if (showing) {
            // The press that closes the panel is used up; any other one is the panel's.
            if (step.consume || step.fire) return Press(downTime, consumed = true, toPanel = false, binding = binding)
            return Press(downTime, host.panelKey(event), toPanel = true, binding = binding)
        }
        if (!step.consume && KeyRules.bringsUpMenus(keyCode)) host.buttonPressed()
        return Press(downTime, step.consume, toPanel = false, binding = binding)
    }

    private fun act(binding: Binding, step: GestureStep, nowMs: Long) {
        if (step.fire) {
            when (binding.purpose) {
                Purpose.PANEL ->
                    if (binding.startedInPanel) {
                        if (host.panelShowing) host.closePanel()
                    } else if (!host.panelShowing) {
                        host.openPanel()
                    }
                Purpose.TOGGLE -> host.toggleZoom()
            }
        }
        if (step.replay) {
            val made = host.replay(binding.keyCode)
            replayedUntil[binding.keyCode] = nowMs + if (made) REPLAY_GUARD_MS else REPLAY_PENDING_MS
            if (KeyRules.bringsUpMenus(binding.keyCode)) host.buttonPressed()
        }
    }

    companion object {
        /** How long after pressing a key for the app the same key is let through untouched. */
        const val REPLAY_GUARD_MS = 300L

        /** The longest a press that is still on its way is waited for before the key counts as new again. */
        const val REPLAY_PENDING_MS = 10_000L

        /**
         * A button going down again within this time, with no release in between, is still the
         * same press. Longer than the half second a remote may wait before its first repeat.
         * After it, the release is taken to have been lost.
         */
        const val HELD_GAP_MS = 700L
    }
}
