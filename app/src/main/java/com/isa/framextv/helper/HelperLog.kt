package com.isa.framextv.helper

import android.util.Log
import java.io.File

/** The helper's log. One tag, so `logcat -s FrameXHelper` shows everything the helper did. */
internal object HelperLog {
    /** The tag on every line the helper logs. */
    const val TAG = "FrameXHelper"

    /** Notes something that happened. */
    fun i(message: String) {
        // Logging must never be the reason the helper stops.
        runCatching { Log.i(TAG, message) }
    }

    /** Notes something that went wrong, with [error] when there is one. */
    fun w(message: String, error: Throwable? = null) {
        runCatching { if (error == null) Log.w(TAG, message) else Log.w(TAG, message, error) }
    }
}

/**
 * How a helper process ended. The supervisor reads its worker's code to tell "stopped on purpose"
 * from "died and should be started again".
 */
internal object Exit {
    /** Did what it was asked: a one-shot command worked, or the app sent QUIT. */
    const val OK = 0

    /** Something went wrong. */
    const val ERROR = 1

    /** There was no port to be had, so this worker never served and never touched the display. */
    const val PORT_BUSY = 2

    /** The APK the helper runs from is gone: the app was updated or removed. */
    const val APK_GONE = 10

    /** Another helper has taken over. */
    const val REPLACED = 11

    /** The worker lost its supervisor and stopped rather than run unwatched. */
    const val ORPHANED = 12

    /** The supervisor stopped trying after its worker failed too often. */
    const val GAVE_UP = 13

    /** Exit codes above this mean "killed by signal (code - 128)", as the system reports them. */
    private const val SIGNAL_BASE = 128

    /** True when a worker that ended with [code] meant to stop, so it must not be started again. */
    fun isOnPurpose(code: Int): Boolean = code == OK || code == APK_GONE || code == REPLACED

    /** A few words about [code] for the log. */
    fun describe(code: Int): String = when {
        code == OK -> "asked to stop"
        code == PORT_BUSY -> "port taken"
        code == APK_GONE -> "app updated or removed"
        code == REPLACED -> "another helper took over"
        code == ORPHANED -> "supervisor gone"
        code == GAVE_UP -> "gave up"
        code > SIGNAL_BASE -> "killed by signal ${code - SIGNAL_BASE}"
        else -> "error $code"
    }
}

/** The APK a helper process was started from. */
internal object Apk {
    /** Its path: the first .apk on the class path, or null when the helper was started some other way. */
    fun path(): String? = System.getenv("CLASSPATH")?.split(':')?.firstOrNull { it.endsWith(".apk") }

    /** True when [path] is known and no longer there (the app was updated or removed). */
    fun isGone(path: String?): Boolean = path != null && !File(path).exists()
}
