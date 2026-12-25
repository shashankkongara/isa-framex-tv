package com.isa.framextv.service

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.isa.framextv.data.Hotkey
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.HelperClient

/**
 * Takes the remote's buttons from the accessibility service and hands them to [KeyFlow], which
 * decides; this class only supplies the clock, the timer and the ways to press a key for an app.
 * Main thread only.
 */
class KeyRouter(
    private val service: AccessibilityService,
    private val settings: Settings,
    private val controller: ZoomController,
) {

    private val handler = Handler(Looper.getMainLooper())
    private val helper = HelperClient.get(service)
    private var hotkey: Hotkey? = null
    private var toggleKey: Hotkey? = null

    private val flow = KeyFlow(object : KeyFlow.Host<KeyEvent> {
        override val panelShowing: Boolean get() = controller.panelShowing
        override fun panelKey(event: KeyEvent): Boolean = controller.panelKey(event)
        override fun openPanel() = controller.openPanel()
        override fun closePanel() = controller.closePanel()
        override fun toggleZoom() = controller.toggleZoom()
        override fun buttonPressed() = controller.buttonPressed()

        // Back and Home can always be pressed for the app; any other key only through the helper.
        override fun canReplay(keyCode: Int): Boolean = KeyRules.hasGlobalAction(keyCode) || helper.isConnected

        override fun replay(keyCode: Int): Boolean = press(keyCode)
    })

    private val timer = Runnable {
        try {
            flow.onTimer(SystemClock.uptimeMillis())
        } catch (t: Throwable) {
            Log.w(TAG, "key timer failed", t)
        }
        armTimer()
    }

    init {
        reload()
    }

    /** Reads the two gesture buttons from the settings again. Presses in progress are kept unless they changed. */
    fun reload() {
        val nextHotkey = settings.hotkey
        val nextToggle = settings.toggleKey
        if (nextHotkey == hotkey && nextToggle == toggleKey) return
        hotkey = nextHotkey
        toggleKey = nextToggle
        flow.configure(nextHotkey, nextToggle)
        armTimer()
    }

    /**
     * The next button press goes to [onKey] (as a copy that stays valid) and to nothing else.
     * Null stops waiting.
     */
    fun captureNextKey(onKey: ((KeyEvent) -> Unit)?) {
        if (onKey == null) {
            flow.captureNext(null)
            return
        }
        flow.captureNext { event ->
            try {
                // The system reuses its event once the service has returned.
                onKey(KeyEvent(event))
            } catch (t: Throwable) {
                Log.w(TAG, "key capture failed", t)
            }
        }
    }

    /** One event from the system. Returns true when it must be kept from the app. Never throws. */
    fun onKeyEvent(event: KeyEvent): Boolean =
        handle(event, late = SystemClock.uptimeMillis() - event.eventTime >= TOO_LATE_MS)

    private fun handle(event: KeyEvent, late: Boolean): Boolean {
        val down = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        return try {
            flow.onKey(event.keyCode, down, event.repeatCount, event.downTime, event.eventTime, event, late)
        } catch (t: Throwable) {
            Log.w(TAG, "key handling failed", t)
            false
        } finally {
            armTimer()
        }
    }

    /**
     * For testing without a remote: acts as if [keyCode] had been pressed once, held, or pressed
     * twice. Nothing reaches the app unless the gesture logic presses the key for it.
     */
    fun simulate(keyCode: Int, gesture: Hotkey.Gesture) {
        val start = SystemClock.uptimeMillis()
        when (gesture) {
            Hotkey.Gesture.SINGLE -> pretend(keyCode, start, 0L, TAP_MS)
            Hotkey.Gesture.LONG -> pretend(keyCode, start, 0L, GestureMachine.LONG_PRESS_MS + HOLD_EXTRA_MS)
            Hotkey.Gesture.DOUBLE -> {
                pretend(keyCode, start, 0L, TAP_MS)
                pretend(keyCode, start, TAP_MS * 3, TAP_MS)
            }
        }
    }

    /** Forgets presses in progress and stops the timer. */
    fun stop() {
        handler.removeCallbacksAndMessages(null)
        flow.reset()
    }

    private fun pretend(keyCode: Int, start: Long, afterMs: Long, heldMs: Long) {
        val downAt = start + afterMs
        handler.postAtTime({ handle(KeyEvent(downAt, downAt, KeyEvent.ACTION_DOWN, keyCode, 0), late = false) }, downAt)
        val upAt = downAt + heldMs
        handler.postAtTime({ handle(KeyEvent(downAt, upAt, KeyEvent.ACTION_UP, keyCode, 0), late = false) }, upAt)
    }

    private fun armTimer() {
        handler.removeCallbacks(timer)
        val at = flow.deadlineMs
        if (at != GestureMachine.NO_DEADLINE) handler.postAtTime(timer, at)
    }

    /** Presses [keyCode] for the app. True when that is done on return, false when the helper is still at it. */
    private fun press(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BACK -> {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            true
        }
        KeyEvent.KEYCODE_HOME -> {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            true
        }
        else -> {
            helper.request("KEY $keyCode") { reply ->
                val made = reply != null && reply.startsWith("OK")
                if (!made) Log.w(TAG, "could not pass on key $keyCode: $reply")
                // The helper may be slow; only now is it known when its press can come back.
                flow.replayDone(keyCode, made, SystemClock.uptimeMillis())
            }
            false
        }
    }

    private companion object {
        const val TAG = "FrameX"
        const val TAP_MS = 60L

        /**
         * Android waits 500 ms for an answer about a button, then gives it to the app and ignores
         * what is said later. This is a little less, to leave time for the answer to arrive.
         */
        const val TOO_LATE_MS = 400L
        const val HOLD_EXTRA_MS = 250L
    }
}
