package com.isa.framextv.engine

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * The main thread's clock and timer. The engines reach both through this, so that everything they
 * do by the clock can be tested against a made-up one.
 */
internal interface Scheduler {
    /** Milliseconds on a clock that never jumps. */
    fun nowMs(): Long

    /** Runs [task] on the main thread after [delayMs]. */
    fun post(task: Runnable, delayMs: Long)

    /** Takes back every run of [task] that is still waiting. */
    fun cancel(task: Runnable)
}

/** The real one: Android's main thread. */
internal object MainScheduler : Scheduler {

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Time since the device started, not counting sleep. This is the clock the main thread's own
     * timer runs on, and the one the helper's watchdog counts on, so the two sides agree on how
     * long ago something was.
     */
    override fun nowMs(): Long = SystemClock.uptimeMillis()

    override fun post(task: Runnable, delayMs: Long) {
        handler.postDelayed(task, delayMs)
    }

    override fun cancel(task: Runnable) {
        handler.removeCallbacks(task)
    }
}
