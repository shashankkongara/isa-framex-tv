package com.isa.framextv.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.isa.framextv.adb.AdbStarter
import com.isa.framextv.data.Settings

/**
 * Runs once the projector has started, to bring the zoom service and the helper back.
 *
 * The helper is started through [AdbStarter.ensure], which shows nothing and does nothing unless
 * Android already knows this app's key.
 */
class BootReceiver : BroadcastReceiver() {

    /** Called by Android on the main thread when the projector has finished starting. */
    override fun onReceive(context: Context, intent: Intent) {
        try {
            if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
            val app = context.applicationContext
            // Without the zoom service the helper has nobody to work for, so this comes first and
            // does not depend on the setting, which is about the helper only.
            ServiceKeeper.bringBack(app)
            if (!Settings.get(app).startHelperAtBoot) return
            startHelper(AdbStarter.get(app), goAsync())
        } catch (e: Exception) {
            Log.w(TAG, "could not start the helper after the restart", e)
        }
    }

    /**
     * Starts the helper and keeps the broadcast open meanwhile. An app that was only woken for a
     * broadcast may be put away again as soon as the broadcast is done with; holding [pending]
     * tells Android that work is still going on. Android allows that for about ten seconds, so
     * the hold ends after [HOLD_MS] at the latest. A start that takes longer simply goes on.
     */
    private fun startHelper(starter: AdbStarter, pending: PendingResult?) {
        if (pending == null) {
            starter.ensure("boot")
            return
        }
        val main = Handler(Looper.getMainLooper())
        val release = Release(pending, main)
        main.postDelayed(release, HOLD_MS)
        try {
            starter.ensure("boot") { release.run() }
        } catch (e: Exception) {
            release.run()
            throw e
        }
    }

    /** Hands the broadcast back to Android, once, and takes back the timer that would have done it. */
    private class Release(private val pending: PendingResult, private val main: Handler) : Runnable {
        private var done = false

        /** On the main thread. */
        override fun run() {
            if (done) return
            done = true
            main.removeCallbacks(this)
            try {
                pending.finish()
            } catch (e: Exception) {
                Log.w(TAG, "could not hand the restart broadcast back", e)
            }
        }
    }

    private companion object {
        const val TAG = "FrameX"

        /** A little under the ten seconds Android allows a broadcast to stay open. */
        const val HOLD_MS = 9_000L
    }
}
