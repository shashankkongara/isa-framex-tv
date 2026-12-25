package com.isa.framextv.adb

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.isa.framextv.R
import com.isa.framextv.engine.HelperClient
import java.io.File

/**
 * Starts the helper process from inside the app, by talking to the projector's own debug bridge
 * (ADB) over the loopback address, the way a computer would over the network.
 *
 * The first time, Android asks on screen whether to allow debugging from "this computer" (it is
 * this app); once the viewer allows it for always, later starts need nobody.
 *
 * The work is spread over a few classes: [StartRunner] keeps track of the one start in progress
 * and of who wants to hear about it, [StartFlow] is the steps of a start, [AdbConnection] speaks to
 * the bridge, and [DeviceHost] is what the steps need from the device. This class ties them to
 * Android and is what the rest of the app uses.
 */
class AdbStarter private constructor(private val context: Context) {

    /** Where a start has got to. */
    enum class Step {
        /** Looking for the debug bridge. */
        CONNECTING,

        /** Android is showing its "Allow debugging?" question; waiting for the viewer. */
        WAITING_FOR_ALLOW,

        /** Allowed; starting the helper. */
        STARTING,

        /** The helper is running. */
        DONE,

        /** It did not work; the message says why and what to do. */
        FAILED,
    }

    /** One piece of news about a start: the [step] it is at and a [message] for the viewer. */
    data class Progress(val step: Step, val message: String)

    private val main = Handler(Looper.getMainLooper())
    private val helper = HelperClient.get(context)
    private val keys = AdbKeyStore(File(context.filesDir, KEY_FILE))
    private val device = DeviceHost(context, helper) { runner.viewerPresent }
    private val runner = StartRunner(World())

    /** True while a start is in progress. */
    val isRunning: Boolean get() = runner.isRunning

    /** True once Android has accepted this app's key for always, as far as this app can tell. */
    val hasPaired: Boolean get() = device.paired

    /**
     * Tries to start the helper. [onProgress] is called on the main thread for each step and ends
     * with [Step.DONE] or [Step.FAILED]. Calling it while a start is in progress only adds the
     * listener to the one that is running.
     */
    fun start(onProgress: (Progress) -> Unit) {
        runner.start(onProgress)
    }

    /** One line about why the last try failed, or null if it worked or none was made. */
    val lastFailure: String? get() = runner.lastFailure

    /**
     * Background use: makes sure the helper is running, showing nothing. Does nothing when the
     * helper is already linked, when a start is in progress, when Android has never accepted this
     * app's key ([hasPaired] is false: the first start must come from [start], because Android
     * then asks the viewer a question), or when the last try was a moment ago. Safe to call often;
     * [reason] is only for the log.
     */
    fun ensure(reason: String) {
        runner.ensure(reason, null)
    }

    /**
     * Like [ensure], and tells when it is over: [whenOver] is called once, on the main thread,
     * when the start this call began or found in progress has ended, or straight away when there
     * was nothing to start.
     */
    internal fun ensure(reason: String, whenOver: () -> Unit) {
        runner.ensure(reason, whenOver)
    }

    /** Gives up a start in progress. */
    fun cancel() {
        runner.cancel()
    }

    /**
     * To be told by the app's own screen whenever its window gains or loses the focus. That is how
     * a "no" to Android's question is noticed; Android itself does not pass it on. Main thread only.
     */
    fun screenFocus(hasFocus: Boolean) {
        runner.screenFocus(hasFocus)
    }

    /** Android's side of what [StartRunner] needs. */
    private inner class World : StartRunner.Env {
        override fun now(): Long = SystemClock.elapsedRealtime()

        override fun onMain(task: () -> Unit) = later(0, task)

        override fun later(ms: Long, task: () -> Unit) {
            main.postDelayed(
                {
                    try {
                        task()
                    } catch (e: Exception) {
                        // Nothing of ours may bring down the main thread.
                        Log.w(TAG, "a step of starting the helper failed", e)
                    }
                },
                ms,
            )
        }

        override fun inBackground(task: () -> Unit) {
            Thread(task, THREAD_NAME).apply { isDaemon = true }.start()
        }

        override fun helperLinked(): Boolean = helper.isConnected

        override fun paired(): Boolean = device.paired

        override fun newFlow(mayAsk: () -> Boolean, onPhase: (StartFlow.Phase) -> Unit): StartFlow =
            StartFlow(device, keys, mayAsk, onPhase)

        override fun words(phase: StartFlow.Phase): String = context.getString(
            when (phase) {
                StartFlow.Phase.CONNECTING -> R.string.adb_connecting
                StartFlow.Phase.WAITING_FOR_WIRELESS -> R.string.adb_waiting_for_wireless
                StartFlow.Phase.WAITING_FOR_ALLOW -> R.string.adb_waiting_for_allow
                StartFlow.Phase.STARTING -> R.string.adb_starting
            },
        )

        override fun words(outcome: StartFlow.Outcome): String = context.getString(
            when (outcome) {
                StartFlow.Outcome.DONE -> R.string.adb_done
                StartFlow.Outcome.ALLOWED_ONCE -> R.string.adb_allowed_once
                StartFlow.Outcome.RUNNING_WITHOUT_KEY -> R.string.adb_running_without_key
                StartFlow.Outcome.NO_BRIDGE -> R.string.adb_no_bridge
                StartFlow.Outcome.WIRELESS_SILENT -> R.string.adb_wireless_silent
                StartFlow.Outcome.NOT_ALLOWED -> R.string.adb_not_allowed
                StartFlow.Outcome.KEY_REFUSED -> R.string.adb_key_refused
                StartFlow.Outcome.WIRELESS_KEY_UNKNOWN -> R.string.adb_wireless_key_unknown
                StartFlow.Outcome.BRIDGE_FAILED -> R.string.adb_bridge_failed
                StartFlow.Outcome.HELPER_SILENT -> R.string.adb_helper_silent
                StartFlow.Outcome.STOPPED -> R.string.adb_stopped
            },
        )

        override fun log(message: String) {
            Log.i(TAG, message)
        }
    }

    companion object {
        private const val TAG = "FrameX"
        private const val THREAD_NAME = "framex-adb"

        /** The app's key for the debug bridge, in the app's private files. */
        private const val KEY_FILE = "adbkey"

        @Volatile
        private var instance: AdbStarter? = null

        /** The one starter of this app. */
        fun get(context: Context): AdbStarter =
            instance ?: synchronized(this) {
                instance ?: AdbStarter(context.applicationContext).also { instance = it }
            }
    }
}
