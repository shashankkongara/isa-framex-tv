package com.isa.framextv.adb

import com.isa.framextv.adb.AdbStarter.Progress
import com.isa.framextv.adb.AdbStarter.Step

/**
 * Runs one start of the helper at a time and tells everybody who asked how it is going. This is
 * the part of [AdbStarter] that needs nothing from Android, so that it can be tried out without a
 * device; what it does need from outside comes through [Env].
 *
 * Every function may be called from any thread. Listeners are only ever called through [Env.onMain].
 */
internal class StartRunner(private val env: Env) {

    /** What the runner needs from the world around it. */
    interface Env {
        /** Milliseconds on a clock that only goes forward. */
        fun now(): Long

        /** Runs [task] on the main thread, after everything that is already waiting there. */
        fun onMain(task: () -> Unit)

        /** Runs [task] on the main thread in [ms] milliseconds. */
        fun later(ms: Long, task: () -> Unit)

        /** Runs [task] on a thread of its own. */
        fun inBackground(task: () -> Unit)

        /** True when the helper answers already. Must not wait. */
        fun helperLinked(): Boolean

        /** True when Android has accepted this app's key before. */
        fun paired(): Boolean

        /** A new attempt, not yet started. */
        fun newFlow(mayAsk: () -> Boolean, onPhase: (StartFlow.Phase) -> Unit): StartFlow

        /** What to tell the viewer while an attempt is at [phase]. */
        fun words(phase: StartFlow.Phase): String

        /** What to tell the viewer about an attempt that ended with [outcome]. */
        fun words(outcome: StartFlow.Outcome): String

        /** Takes one line for the log. */
        fun log(message: String)
    }

    private class Watcher(val onProgress: (Progress) -> Unit) {
        /** Has heard at least one step. Touched on the main thread only. */
        var told = false
    }

    private inner class Attempt {
        /** Who hears every step. Guarded by [lock]. */
        val watchers = ArrayList<Watcher>()

        /** Who hears only that it is over. Guarded by [lock]. */
        val whenOver = ArrayList<() -> Unit>()

        /** The step last passed on. Touched on the main thread only. */
        var last: Progress? = null

        val flow: StartFlow = env.newFlow({ viewerPresent }) { phase ->
            env.onMain { passOn(this@Attempt, Progress(stepOf(phase), env.words(phase))) }
        }
    }

    private val lock = Any()

    /** The start in progress. Guarded by [lock]. */
    private var attempt: Attempt? = null

    /** Guarded by [lock]. */
    private val gate = RetryGate()

    /**
     * True while a start is in progress that somebody is watching. Only then may Android put its
     * question on screen: there is somebody to answer it.
     */
    @Volatile
    var viewerPresent = false
        private set

    /** Counts how often the app's screen gained or lost the viewer's attention. Touched on the main thread only. */
    private var focusChanges = 0

    /** What the viewer was told about the last start if it did not work, else null. */
    @Volatile
    var lastFailure: String? = null
        get() {
            // A helper that was slow to come up, or was started from elsewhere, makes the old trouble history.
            if (field != null && env.helperLinked()) field = null
            return field
        }
        private set

    /** True while a start is in progress. */
    val isRunning: Boolean get() = synchronized(lock) { attempt != null }

    /**
     * Starts the helper for somebody who is watching. [onProgress] hears every step, on the main
     * thread, ending with [Step.DONE] or [Step.FAILED]. While a start is in progress this only
     * adds the listener to it.
     */
    fun start(onProgress: (Progress) -> Unit) {
        val watcher = Watcher(onProgress)
        val joined = synchronized(lock) {
            val running = attempt
            if (running == null) {
                begin(watcher, null, "asked for")
            } else {
                running.watchers.add(watcher)
                // The start may have begun with nobody watching. Now there is somebody to answer Android's question.
                viewerPresent = true
            }
            running
        }
        // Whoever joins late hears where things stand, unless the next step reaches them first.
        if (joined != null) env.onMain { if (!watcher.told) joined.last?.let { tell(watcher, it) } }
    }

    /**
     * Starts the helper with nobody watching, if there is a point: not while it answers, not while
     * a start is in progress, not before Android knows this app's key, and not too soon after the
     * last try. [whenOver], if given, is called once on the main thread: when the start this call
     * began or found in progress has ended, or straight away when there is nothing to wait for.
     * [reason] is only for the log.
     */
    fun ensure(reason: String, whenOver: (() -> Unit)?) {
        val waiting = synchronized(lock) {
            val running = attempt
            when {
                running != null -> {
                    if (whenOver != null) running.whenOver.add(whenOver)
                    true
                }

                env.helperLinked() || !env.paired() || !gate.mayTry(env.now()) -> false

                else -> {
                    begin(null, whenOver, reason)
                    true
                }
            }
        }
        if (!waiting && whenOver != null) env.onMain { call(whenOver) }
    }

    /** Gives up the start in progress. Its listeners hear [Step.FAILED] shortly after. */
    fun cancel() {
        synchronized(lock) { attempt }?.flow?.cancel()
    }

    /**
     * The app's own screen got the viewer's attention ([hasFocus]) or lost it. Android's question
     * lies on top of that screen, so attention that comes back and stays means that the question is
     * gone. A yes is through within moments; when nothing came, it was a no. Call on the main thread.
     */
    fun screenFocus(hasFocus: Boolean) {
        val change = ++focusChanges
        if (!hasFocus) return
        val asking = synchronized(lock) { attempt } ?: return
        if (!asking.flow.isAsking) return
        env.later(ANSWER_MS) {
            val same = synchronized(lock) { attempt === asking }
            if (same && change == focusChanges) asking.flow.decline()
        }
    }

    /** Call with [lock] held. */
    private fun begin(watcher: Watcher?, whenOver: (() -> Unit)?, why: String) {
        val started = Attempt()
        if (watcher != null) started.watchers.add(watcher)
        if (whenOver != null) started.whenOver.add(whenOver)
        viewerPresent = watcher != null
        attempt = started
        env.log("starting the helper through the debug bridge ($why)")
        env.inBackground {
            val outcome = started.flow.run()
            env.onMain { finish(started, outcome) }
        }
    }

    /** On the main thread. */
    private fun passOn(running: Attempt, progress: Progress) {
        running.last = progress
        val watchers = synchronized(lock) { running.watchers.toList() }
        for (watcher in watchers) tell(watcher, progress)
    }

    /** On the main thread. */
    private fun finish(ended: Attempt, outcome: StartFlow.Outcome) {
        val worked = outcome.worked
        val last = Progress(if (worked) Step.DONE else Step.FAILED, env.words(outcome))
        val watchers: List<Watcher>
        val whenOver: List<() -> Unit>
        synchronized(lock) {
            watchers = ended.watchers.toList()
            whenOver = ended.whenOver.toList()
            // Cleared before anybody hears of the end, so that a listener can start again from its callback.
            attempt = null
            viewerPresent = false
            gate.onEnd(
                env.now(),
                when {
                    worked -> RetryGate.Result.WORKED
                    outcome == StartFlow.Outcome.STOPPED -> RetryGate.Result.STOPPED
                    else -> RetryGate.Result.FAILED
                },
            )
            // A start the viewer called off is no failure.
            lastFailure = if (worked || outcome == StartFlow.Outcome.STOPPED) null else last.message
        }
        env.log("the start through the debug bridge ended: $outcome")
        for (watcher in watchers) tell(watcher, last)
        for (callback in whenOver) call(callback)
    }

    private fun tell(watcher: Watcher, progress: Progress) {
        watcher.told = true
        try {
            watcher.onProgress(progress)
        } catch (e: Exception) {
            // One listener's trouble must not keep the news from the others.
            env.log("a listener for the start failed: $e")
        }
    }

    private fun call(whenOver: () -> Unit) {
        try {
            whenOver()
        } catch (e: Exception) {
            env.log("a listener for the end of the start failed: $e")
        }
    }

    private fun stepOf(phase: StartFlow.Phase): Step = when (phase) {
        StartFlow.Phase.CONNECTING, StartFlow.Phase.WAITING_FOR_WIRELESS -> Step.CONNECTING
        StartFlow.Phase.WAITING_FOR_ALLOW -> Step.WAITING_FOR_ALLOW
        StartFlow.Phase.STARTING -> Step.STARTING
    }

    private companion object {
        /** How long a yes may take from the viewer's button press to this app being let in. */
        const val ANSWER_MS = 3_000L
    }
}
