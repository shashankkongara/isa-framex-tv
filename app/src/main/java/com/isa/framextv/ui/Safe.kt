package com.isa.framextv.ui

import android.util.Log

/** Everything this app writes to the log goes under this tag. */
internal const val TAG = "FrameX"

/**
 * Runs [block] and keeps whatever it throws from getting out, writing it to the log instead.
 *
 * The app's screens run in the same process as the zoom service. A mistake on a screen must not
 * take the service, and with it the zoom of a film that is playing, down with it. So every
 * callback Android makes into the screens (buttons, focus, timers, results from other threads)
 * goes through here. [what] says what was being done, for the log.
 */
internal inline fun safely(what: String, block: () -> Unit) {
    try {
        block()
    } catch (e: Exception) {
        Log.e(TAG, "Screens: could not $what", e)
    } catch (e: LinkageError) {
        // A method that this version of Android does not have. Losing one button is better than
        // losing the zoom.
        Log.e(TAG, "Screens: could not $what", e)
    }
}

/** A task for a Handler that runs [block] the way [safely] does. */
internal inline fun guarded(what: String, crossinline block: () -> Unit): Runnable =
    Runnable { safely(what) { block() } }
