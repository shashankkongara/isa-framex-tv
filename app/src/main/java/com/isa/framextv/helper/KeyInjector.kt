package com.isa.framextv.helper

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import java.lang.reflect.Method

/**
 * Presses a key as the shell user, so the app can pass on a button press it had to swallow.
 *
 * The press looks like one from a real remote (it carries the "from the system" flag) except for
 * its device, which is Android's virtual keyboard. Android does not show injected keys to
 * accessibility services, so the app does not get its own key back.
 */
internal object KeyInjector {

    /** The system's input manager with its inject call, looked up once. */
    private class Direct(val manager: Any, val inject: Method)

    private const val SHELL_TIMEOUT_MS = 3_500L
    private const val MAX_ERROR = 200

    /** Android's "do not wait for the app to handle it" way of injecting. */
    private const val MODE_ASYNC = 0

    private var direct: Direct? = null

    /** Why the last press failed, or null. */
    @Volatile
    var lastError: String? = null
        private set

    /** Presses [keyCode] down and lets it go. True when the system took the press. */
    @Synchronized
    fun press(keyCode: Int): Boolean {
        lastError = null
        val link = direct ?: findDirect()?.also { direct = it }
        if (link != null) {
            val now = SystemClock.uptimeMillis()
            if (send(link, keyCode, KeyEvent.ACTION_DOWN, now)) {
                // The key is down, so it has to come up again. Falling back to the shell now would
                // press it a second time, so that is not tried.
                if (send(link, keyCode, KeyEvent.ACTION_UP, now) || send(link, keyCode, KeyEvent.ACTION_UP, now)) {
                    lastError = null
                    return true
                }
                lastError = "the key went down but not up (${lastError ?: "refused"})"
                return false
            }
            // Nothing was pressed; forget the link in case it has gone stale and try the slow way.
            direct = null
        }
        val result = Exec.call(listOf("input", "keyevent", keyCode.toString()), SHELL_TIMEOUT_MS)
        if (result.exitCode == 0 && result.output.isEmpty()) {
            lastError = null
            return true
        }
        lastError = Setup.problemIn(result)?.take(MAX_ERROR) ?: result.output.take(MAX_ERROR)
        return false
    }

    /** One half of a press, or a repeat of a held key. For moving a corner, where holding means larger steps. */
    @Synchronized
    fun event(keyCode: Int, down: Boolean, repeat: Int, downTime: Long): Boolean {
        val link = direct ?: findDirect()?.also { direct = it } ?: return false
        return send(link, keyCode, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, SystemClock.uptimeMillis(), repeat, downTime)
    }

    private fun send(link: Direct, keyCode: Int, action: Int, time: Long, repeat: Int = 0, downTime: Long = time): Boolean {
        return try {
            val event = KeyEvent(
                downTime, time, action, keyCode, repeat, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD,
            )
            if (link.inject.invoke(link.manager, event, MODE_ASYNC) == true) {
                true
            } else {
                lastError = "the system refused the key"
                false
            }
        } catch (t: Throwable) {
            val root = generateSequence(t) { it.cause }.last()
            lastError = "${root.javaClass.simpleName}: ${root.message}"
            false
        }
    }

    private fun findDirect(): Direct? {
        // Android 14+ keeps the singleton in InputManagerGlobal; older versions in InputManager.
        for (name in arrayOf("android.hardware.input.InputManagerGlobal", "android.hardware.input.InputManager")) {
            try {
                val type = Class.forName(name)
                val manager = type.getMethod("getInstance").invoke(null) ?: continue
                val inject = manager.javaClass.getMethod(
                    "injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType,
                )
                return Direct(manager, inject)
            } catch (t: Throwable) {
                lastError = "${t.javaClass.simpleName}: ${t.message}"
            }
        }
        return null
    }
}
