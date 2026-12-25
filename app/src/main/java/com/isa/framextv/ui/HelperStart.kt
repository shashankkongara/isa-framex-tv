package com.isa.framextv.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.isa.framextv.adb.AdbStarter
import com.isa.framextv.service.FrameXStatus

/**
 * Starts the helper for the Set up page and keeps what was reported along the way, so that the
 * steps are still there when the viewer looks at another section and comes back. Main thread only.
 */
internal class HelperStart(context: Context) {

    /** One reported step. */
    class Line(val step: AdbStarter.Step, val message: String)

    private val starter: AdbStarter = AdbStarter.get(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private val reported = ArrayList<Line>()
    private var alive = true

    /** Called on the main thread whenever [lines] changed. */
    var onChange: (() -> Unit)? = null

    /** The steps of the last start made from this screen, oldest first. */
    val lines: List<Line> get() = reported

    /** True when the last start made from this screen ended without a helper. */
    private val endedInFailure: Boolean get() = !isRunning && reported.lastOrNull()?.step == AdbStarter.Step.FAILED

    /**
     * The [lines] worth showing. A failed start is old news once the helper is [linked] all the
     * same, for example because it was started from a computer.
     */
    fun linesToShow(linked: Boolean): List<Line> = if (linked && endedInFailure) emptyList() else reported

    /** True while a start is in progress, whoever began it. */
    val isRunning: Boolean get() = starter.isRunning

    /** True once Android has accepted this app's debugging key, so that later starts need no question. */
    val hasPaired: Boolean get() = starter.hasPaired

    /** One line about why the last start failed, or null. */
    val lastFailure: String? get() = starter.lastFailure

    // One function object for every start, so that it is the same listener each time.
    private val progress: (AdbStarter.Progress) -> Unit = { step ->
        // The starter promises the main thread; a step from elsewhere is brought over all the same.
        if (Looper.myLooper() == Looper.getMainLooper()) accept(step) else main.post { accept(step) }
    }

    /** Begins a start. The steps reported from here on replace the ones kept so far. */
    fun start() {
        reported.clear()
        onChange?.invoke()
        starter.start(progress)
    }

    /** Gives up a start in progress. */
    fun cancel() {
        starter.cancel()
    }

    private fun accept(step: AdbStarter.Progress) {
        safely("show a step of the helper's start") {
            if (!alive) return
            val message = step.message.trim()
            val last = reported.lastOrNull()
            if (last == null || last.step != step.step || last.message != message) {
                reported.add(Line(step.step, message))
                while (reported.size > MAX_LINES) reported.removeAt(0)
            }
            // The first start also gives the app new rights; the zoom service has to look again.
            if (step.step == AdbStarter.Step.DONE) FrameXStatus.handle?.refresh()
            onChange?.invoke()
        }
    }

    /**
     * The screen is going away. A start that is in progress carries on, because the helper is
     * wanted either way, but nothing is reported to this screen any more.
     */
    fun release() {
        alive = false
        onChange = null
        main.removeCallbacksAndMessages(null)
    }

    companion object {
        /** No more steps than this are kept: the newest ones are the ones that matter. */
        const val MAX_LINES = 5

        /**
         * What to say about a start from before this screen was opened, or one the app made by
         * itself, or an empty text for nothing. [failure] is why the last start failed. Nothing is
         * said while a start is [running], when its steps are on the page already ([stepsShown]),
         * or when the helper is [linked] by now: then there is no problem left.
         */
        fun oldFailure(failure: String?, running: Boolean, linked: Boolean, stepsShown: Boolean): String =
            if (running || linked || stepsShown) "" else failure?.trim().orEmpty()
    }
}
