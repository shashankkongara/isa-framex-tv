package com.isa.framextv.sense

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.isa.framextv.core.BarDetector
import com.isa.framextv.core.FrameReading
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Keeps screenshots apart: Android refuses one asked too soon after the last, and one look at a
 * time is enough. Pure logic; the caller brings the clock.
 */
internal class SamplePacer(
    private val minGapMs: Long = MIN_GAP_MS,
    private val lostAfterMs: Long = LOST_AFTER_MS,
) {
    private var asked = false
    private var lastAskedMs = 0L
    private var flying = 0L
    private var tickets = 0L

    /**
     * Returns a ticket (above 0) when a screenshot may be asked for at [nowMs], or 0 when it must
     * wait: the last one was asked less than [minGapMs] ago, or it has not come back yet. One that
     * has not come back after [lostAfterMs] is given up, so a lost answer cannot block for ever.
     */
    fun tryBegin(nowMs: Long): Long {
        if (asked) {
            val since = nowMs - lastAskedMs
            if (since in 0 until minGapMs) return 0L
            if (flying != 0L && since in 0 until lostAfterMs) return 0L
        }
        asked = true
        lastAskedMs = nowMs
        tickets++
        flying = tickets
        return flying
    }

    /** The screenshot asked for with [ticket] came back or failed. */
    fun finish(ticket: Long) {
        if (flying == ticket) flying = 0L
    }

    /** Stops waiting for the screenshot in flight. The time it was asked at still counts. */
    fun abandon() {
        flying = 0L
    }

    companion object {
        /** A little more than the second Android asks for between screenshots. */
        const val MIN_GAP_MS = 1_100L
        const val LOST_AFTER_MS = 8_000L
    }
}

/**
 * The size screenshots are shrunk to before the bar detector looks at them.
 *
 * Finer in height than in width: nearly every film has its bars above and below, and an edge is
 * only ever as exact as one line of the small copy. A line that stands for six lines of the screen
 * would zoom one or two percent too far into every film. The copy may have another shape than the
 * screen because the answer is given in fractions of the frame.
 */
internal object FrameShrink {
    const val WIDTH = 480
    const val HEIGHT = 540

    /** A 4K frame. Anything bigger is not a screen this app knows, and would cost too much memory. */
    private const val MAX_PIXELS = 3840L * 2160L
    private const val MIN_SIDE = 16

    /**
     * The size to shrink a [width] x [height] frame to: at most [WIDTH] x [HEIGHT], and never
     * bigger than it is. Null for a frame too small or too big to use.
     */
    fun sizeFor(width: Int, height: Int): PixelSize? {
        if (width < MIN_SIDE || height < MIN_SIDE || width.toLong() * height > MAX_PIXELS) return null
        return PixelSize(width.coerceAtMost(WIDTH), height.coerceAtMost(HEIGHT))
    }
}

/**
 * Looks at the screen through the accessibility service and reports where the picture is.
 *
 * The screenshot is shrunk and read on a worker thread of its own. A full-size copy of the screen
 * takes 8 MB, so every bitmap is freed as soon as it has been used.
 */
class FrameSampler(private val service: AccessibilityService) {

    /** True when this device can take the screenshots this needs (Android 11 or newer). */
    val isAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    private val main = Handler(Looper.getMainLooper())

    /** Marks this sampler's messages on the main thread, so [stop] can take them back. */
    private val deliveries = Any()
    private val lock = Any()

    // All four are guarded by [lock]: the screenshot comes back on a thread of the system's choosing.
    private val pacer = SamplePacer()
    private var worker: ExecutorService? = null
    private var generation = 0
    private var lastErrorCode = 0

    /**
     * Takes one look. [onResult] is called on the main thread with the reading, or null when the
     * screen could not be captured (asked too soon after the last one, protected window, not
     * supported). Never throws. Android allows about one screenshot a second; asking sooner than
     * that gives null without touching the system. The reading is in fractions of the screenshot,
     * which is the whole screen as apps drew it or, with some zoom methods, only the zoomed part.
     *
     * [onResult] is never called from inside this method, and never for a look that [stop] cut
     * short.
     */
    fun sample(onResult: (FrameReading?) -> Unit) {
        val asked: Int
        var ticket = 0L
        synchronized(lock) {
            asked = generation
            if (isAvailable) ticket = pacer.tryBegin(SystemClock.uptimeMillis())
            if (ticket != 0L && worker == null) worker = newWorker()
        }
        if (ticket == 0L || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            deliver(asked, onResult, null)
            return
        }
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, DIRECT, Shot(asked, ticket, onResult))
        } catch (t: Throwable) {
            Log.w(TAG, "A screenshot could not be asked for", t)
            finish(asked, ticket, onResult, null)
        }
    }

    /** Stop any work in progress. Later results are dropped. */
    fun stop() {
        val old: ExecutorService?
        synchronized(lock) {
            generation++
            pacer.abandon()
            old = worker
            worker = null
        }
        // Not shutdownNow: a screenshot already handed to the worker must still be freed there.
        old?.shutdown()
        main.removeCallbacksAndMessages(deliveries)
    }

    /** False once [stop] has been called since the look numbered [asked] began. */
    private fun isCurrent(asked: Int): Boolean = synchronized(lock) { asked == generation }

    private fun finish(asked: Int, ticket: Long, onResult: (FrameReading?) -> Unit, reading: FrameReading?) {
        synchronized(lock) { pacer.finish(ticket) }
        deliver(asked, onResult, reading)
    }

    /** Hands [reading] to [onResult] on the main thread, unless [stop] was called since it was asked for. */
    private fun deliver(asked: Int, onResult: (FrameReading?) -> Unit, reading: FrameReading?) {
        val message = Runnable {
            if (!isCurrent(asked)) return@Runnable
            try {
                onResult(reading)
            } catch (t: Throwable) {
                Log.w(TAG, "The listener for a screenshot failed", t)
            }
        }
        main.postAtTime(message, deliveries, SystemClock.uptimeMillis())
    }

    private fun newWorker(): ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread({
            try {
                // A film is playing; this work must not take processor time from it.
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            } catch (t: Throwable) {
                Log.w(TAG, "The screenshot thread keeps its normal priority", t)
            }
            task.run()
        }, "framex-frames").apply { isDaemon = true }
    }

    /**
     * Runs on the worker: reads one screenshot and reports what it shows. The screenshot is freed
     * here whatever happens, and nothing that goes wrong reaches the thread.
     */
    @TargetApi(Build.VERSION_CODES.R)
    private fun readAndReport(
        asked: Int,
        ticket: Long,
        onResult: (FrameReading?) -> Unit,
        buffer: HardwareBuffer,
        colors: ColorSpace?,
    ) {
        var reading: FrameReading? = null
        try {
            // Not worth reading when stop() was called meanwhile.
            if (isCurrent(asked)) reading = read(buffer, colors)
        } catch (t: Throwable) {
            // Includes running out of memory: better no reading than a crash.
            Log.w(TAG, "A screenshot could not be read", t)
        } finally {
            close(buffer)
        }
        finish(asked, ticket, onResult, reading)
    }

    /**
     * Shrinks the screenshot and lets the bar detector look at it. Every bitmap made on the way is
     * freed, whatever happens.
     */
    @TargetApi(Build.VERSION_CODES.R)
    private fun read(buffer: HardwareBuffer, colors: ColorSpace?): FrameReading? {
        var hardware: Bitmap? = null
        var full: Bitmap? = null
        var small: Bitmap? = null
        try {
            val size = FrameShrink.sizeFor(buffer.width, buffer.height) ?: return null
            hardware = Bitmap.wrapHardwareBuffer(buffer, colors) ?: return null
            // Pixels of a screenshot live on the graphics chip; they must be copied to be read.
            full = hardware.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            // The copy is all that is needed now. The screenshot goes back at once: it is large.
            hardware.recycle()
            hardware = null
            buffer.close()
            small = if (size.width == full.width && size.height == full.height) {
                full
            } else {
                Bitmap.createScaledBitmap(full, size.width, size.height, true)
            }
            if (small !== full) {
                full.recycle()
                full = null
            }
            val pixels = IntArray(size.width * size.height)
            small.getPixels(pixels, 0, size.width, 0, 0, size.width, size.height)
            return BarDetector.analyze(BarDetector.lumaOf(pixels), size.width, size.height)
        } finally {
            small?.recycle()
            full?.recycle()
            hardware?.recycle()
        }
    }

    private fun close(buffer: HardwareBuffer?) {
        try {
            buffer?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "A screenshot could not be freed", t)
        }
    }

    /**
     * One screenshot on its way. Android answers on a thread of its own, or inside the request
     * itself when it refuses at once, so nothing here touches the listener directly.
     */
    @TargetApi(Build.VERSION_CODES.R)
    private inner class Shot(
        private val asked: Int,
        private val ticket: Long,
        private val onResult: (FrameReading?) -> Unit,
    ) : AccessibilityService.TakeScreenshotCallback {

        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
            var buffer: HardwareBuffer? = null
            try {
                buffer = screenshot.hardwareBuffer
                val colors = screenshot.colorSpace
                val worker = synchronized(lock) {
                    lastErrorCode = 0
                    if (asked == generation) worker else null
                }
                if (worker == null) {
                    // stop() was called while the screenshot was on its way.
                    close(buffer)
                    finish(asked, ticket, onResult, null)
                    return
                }
                val held = buffer
                worker.execute { readAndReport(asked, ticket, onResult, held, colors) }
                // From here the worker frees it.
                buffer = null
            } catch (t: Throwable) {
                // Also when stop() shut the worker down between the two steps above.
                Log.w(TAG, "A screenshot could not be handed on", t)
                close(buffer)
                finish(asked, ticket, onResult, null)
            }
        }

        override fun onFailure(errorCode: Int) {
            try {
                // The same refusal would otherwise fill the log once a second.
                val isNew = synchronized(lock) { (errorCode != lastErrorCode).also { lastErrorCode = errorCode } }
                if (isNew) Log.i(TAG, "Android refused a screenshot, code $errorCode")
                finish(asked, ticket, onResult, null)
            } catch (t: Throwable) {
                Log.w(TAG, "A refused screenshot could not be reported", t)
            }
        }
    }

    private companion object {
        const val TAG = "FrameX"

        /** Runs the screenshot callback right where Android delivers it; it only hands the work on. */
        val DIRECT = Executor { it.run() }
    }
}
