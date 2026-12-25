package com.isa.framextv.helper

import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.IOException

/**
 * Decides what to do when the worker dies: wait a little longer each time, and stop trying when it
 * keeps dying.
 *
 * Plain Kotlin, no clock of its own, so the rules can be tested off the device.
 */
internal class RestartPolicy(
    private val delaysMs: List<Long> = listOf(1_000L, 2_000L, 5_000L),
    private val maxFailures: Int = 5,
    private val windowMs: Long = 60_000L,
) {
    private val failures = ArrayDeque<Long>()

    /**
     * Notes that the worker failed at [nowMs] (any steady clock). Returns how long to wait before
     * starting it again, or null to give up: that many failures inside one window means starting
     * it once more would not help.
     */
    fun afterFailure(nowMs: Long): Long? {
        failures.addLast(nowMs)
        while (nowMs - failures.first() >= windowMs) failures.removeFirst()
        if (failures.size >= maxFailures) return null
        return delaysMs[minOf(failures.size, delaysMs.size) - 1]
    }
}

/**
 * Runs the worker again and again until the helper is no longer wanted. What it needs from the
 * process around it comes in as functions, so that it can be tested off the device.
 *
 * @param apkIsGone the app was updated or removed: no worker can be started any more.
 * @param runWorker runs one worker to its end. Returns its exit code, or null if it could not be started.
 * @param takeZoomOff puts the display back, for a worker that can no longer do it.
 * @param pause waits so many milliseconds. False when told to stop.
 */
internal class WorkerCare(
    private val apkIsGone: () -> Boolean,
    private val runWorker: () -> Int?,
    private val takeZoomOff: () -> Unit,
    private val nowMs: () -> Long,
    private val pause: (Long) -> Boolean,
) {
    /** A worker died by accident, and none has started since to clean up after it. */
    private var mayHaveLeftZoom = false

    /** Returns the code from [Exit] that says why it ended. */
    fun run(): Int {
        val code = watch()
        // Nobody will start a worker after this, so nobody else would take a stuck zoom off.
        if (mayHaveLeftZoom) takeZoomOff()
        return code
    }

    private fun watch(): Int {
        val policy = RestartPolicy()
        while (true) {
            if (apkIsGone()) return Exit.APK_GONE
            val code = runWorker()
            if (code != null && Exit.isOnPurpose(code)) {
                // It took its own zoom off, or left the display to the helper that replaced it.
                mayHaveLeftZoom = false
                return code
            }
            // Only a worker that got a port has touched the display.
            if (code != null && code != Exit.PORT_BUSY) mayHaveLeftZoom = true
            val wait = policy.afterFailure(nowMs())
            val how = if (code == null) "could not be started" else "ended (${Exit.describe(code)})"
            if (wait == null) {
                HelperLog.w("the worker $how again; giving up")
                return Exit.GAVE_UP
            }
            HelperLog.w("the worker $how; starting it again in $wait ms")
            if (!pause(wait)) return Exit.ERROR
        }
    }
}

/** Cuts the ties to the shell that started the helper, so the shell's end is not the helper's end. */
internal object Detach {
    /**
     * Leaves the shell's session. The launch command already does this with `setsid`; this covers a
     * helper started by hand without it. It fails harmlessly when there is nothing to leave.
     */
    fun fromSession() {
        try {
            Os.setsid()
        } catch (t: Throwable) {
            // Already leading a session or a job of its own: nothing to leave.
        }
    }

    /**
     * Points standard input, output and error at /dev/null. A helper that kept the shell's own
     * output open would keep `adb shell` from returning, and would be writing to a closed pipe once
     * the shell has gone.
     */
    fun fromTerminal() {
        try {
            val nowhere = Os.open("/dev/null", OsConstants.O_RDWR, 0)
            for (standard in 0..2) Os.dup2(nowhere, standard)
            Os.close(nowhere)
        } catch (t: Throwable) {
            HelperLog.w("cannot let go of the terminal: $t")
        }
    }
}

/**
 * "Main daemon": the small process that keeps the helper alive. It starts the real server (the
 * worker, [Daemon]) as a child, waits for it, and starts it again if it died by accident. It never
 * touches the display or the network itself, so there is very little in it that can break.
 *
 * It ends when the worker stopped on purpose (see [Exit]) or keeps failing.
 */
internal class Supervisor(private val port: Int) {

    private val self = Process.myPid()
    private val apkPath = Apk.path()

    /** Runs until the helper is no longer wanted. Returns this process's exit code. */
    fun run(): Int {
        Detach.fromSession()
        val stopped = Retirement.retire(PidFile.read())
        if (stopped.isNotEmpty()) HelperLog.i("stopped the helper that was running before (pid ${stopped.joinToString()})")
        // Claimed before the worker exists, so that this supervisor can be found and stopped from the first moment.
        PidFile.write(HelperPids(self, 0))
        HelperLog.i("supervisor pid=$self port=$port")
        println("OK helper starting on 127.0.0.1:$port supervisor pid=$self")
        Detach.fromTerminal()

        val care = WorkerCare(
            apkIsGone = { Apk.isGone(apkPath) },
            runWorker = ::runWorker,
            takeZoomOff = { Zoomer.resetWithin(RESET_WAIT_MS) },
            nowMs = SystemClock::elapsedRealtime,
            pause = ::pause,
        )
        return finish(care.run())
    }

    /** Sleeps for [ms]. False when the thread was told to stop. */
    private fun pause(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (e: InterruptedException) {
        false
    }

    /** Starts one worker and waits for it. Returns its exit code, or null if it could not be started. */
    private fun runWorker(): Int? {
        val nowhere = File("/dev/null")
        val child = try {
            // The worker gets no pipes back to this process: nothing here would read them, and a full pipe would stall it.
            ProcessBuilder(executable(), "/", Protocol.MAIN_CLASS, Role.WORKER.word, port.toString())
                .redirectInput(ProcessBuilder.Redirect.from(nowhere))
                .redirectOutput(ProcessBuilder.Redirect.to(nowhere))
                .redirectError(ProcessBuilder.Redirect.to(nowhere))
                .start()
        } catch (e: IOException) {
            HelperLog.w("cannot start the worker", e)
            return null
        }
        return try {
            child.waitFor()
        } catch (e: InterruptedException) {
            child.destroyForcibly()
            null
        }
    }

    /**
     * The program this process itself runs in, so that the worker is the same kind (32 or 64 bit)
     * and needs no search path.
     */
    private fun executable(): String =
        runCatching { File("/proc/self/exe").canonicalPath }.getOrNull()?.takeIf { File(it).canExecute() }
            ?: "/system/bin/app_process"

    private fun finish(code: Int): Int {
        HelperLog.i("supervisor stopping (${Exit.describe(code)})")
        // Leave the file alone if another helper has put its own name in it since.
        if (PidFile.read()?.supervisor == self) PidFile.delete()
        return code
    }

    private companion object {
        const val RESET_WAIT_MS = 1_500L
    }
}
