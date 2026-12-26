package com.isa.framextv.service

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.isa.framextv.adb.AdbStarter
import com.isa.framextv.align.AlignSession
import com.isa.framextv.boot.ServiceKeeper
import com.isa.framextv.core.PictureKind
import com.isa.framextv.data.ProfileStore
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.EngineManager
import com.isa.framextv.engine.HelperClient
import com.isa.framextv.hud.Curtain
import com.isa.framextv.hud.QuickPanel
import com.isa.framextv.hud.StatusPill
import com.isa.framextv.sense.FrameSampler
import com.isa.framextv.sense.LayerProbe
import com.isa.framextv.sense.PlaybackSensor
import com.isa.framextv.sense.SurfaceFinder
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The accessibility service: the one part of the app that runs while other apps are on screen.
 *
 * It builds the parts (zoom engines, sensors, quick panel), hands window events and the remote's
 * buttons to [ZoomController] and [KeyRouter], keeps the helper process linked, and takes
 * everything down again when Android unbinds it. It decides nothing itself.
 */
class FrameXService : AccessibilityService() {

    /** Everything built in [onServiceConnected], so it can be taken down as one. */
    private class Parts(
        val settings: Settings,
        val engines: EngineManager,
        val sensor: PlaybackSensor,
        val sampler: FrameSampler,
        val controller: ZoomController,
        val router: KeyRouter,
        val debug: DebugCommands,
        val kinds: KindKeeper,
        val worker: ExecutorService,
    )

    private val main = Handler(Looper.getMainLooper())
    private var parts: Parts? = null

    /** The alignment screen while it is open. */
    private var align: AlignSession? = null

    /** The helper has been linked since the service started, so it is wanted whatever the setting for restarts says. */
    private var wasLinked = false

    /** True once the helper has been asked to grant what is missing, until that fails or the link drops. */
    private var setupAsked = false

    private val handle = object : ServiceHandle {
        override fun align() = onMain { startAligning(practice = false) }

        override fun openPanel() = onMain { parts?.controller?.openPanel() }

        override fun captureNextKey(onKey: ((KeyEvent) -> Unit)?) = onMain { parts?.router?.captureNextKey(onKey) }

        override fun refresh() = onMain {
            val p = parts ?: return@onMain
            p.sensor.refresh()
            p.router.reload()
            p.controller.refresh()
            if (HelperClient.get(this@FrameXService).isConnected) askHelperForSetup()
        }
    }

    private val linkListener = HelperClient.Listener { connected ->
        guarded("helper link") {
            Log.i(TAG, "helper link connected=$connected")
            if (parts == null) return@guarded
            if (connected) {
                wasLinked = true
                main.removeCallbacks(lookAfterHelper)
                askHelperForSetup()
            } else {
                setupAsked = false
                // A helper whose worker died starts a new one by itself within seconds; a second
                // helper started meanwhile would only throw the first one out.
                lookAfterHelperIn(HELPER_GRACE_MS)
            }
            parts?.controller?.linkChanged()
            parts?.kinds?.linkChanged()
        }
    }

    // SharedPreferences keeps listeners weakly, so this one is held in a field.
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        guarded("settings") {
            parts?.router?.reload()
            parts?.controller?.settingsChanged()
            parts?.kinds?.settingsChanged()
        }
    }

    /**
     * While there is no helper, asks for one again and again: one try can fail for a passing
     * reason (the network is not up yet, the projector is still busy starting). How often a try is
     * really made is for [AdbStarter] to decide, which also does nothing unless Android knows this
     * app already.
     */
    private val lookAfterHelper = Runnable {
        guarded("helper start") {
            val p = parts
            if (p != null && !HelperClient.get(this).isConnected) {
                lookAfterHelperIn(HELPER_CHECK_MS)
                if (wasLinked || p.settings.startHelperAtBoot) AdbStarter.get(this).ensure("no helper")
            }
        }
    }

    private fun lookAfterHelperIn(delayMs: Long) {
        main.removeCallbacks(lookAfterHelper)
        main.postDelayed(lookAfterHelper, delayMs)
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            guarded("screen") {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        align?.end()
                        parts?.controller?.screenOff()
                    }
                    Intent.ACTION_SCREEN_ON -> parts?.controller?.screenOn()
                }
            }
        }
    }

    private val debugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            guarded("debug command") {
                if (intent.action != ACTION_DEBUG) return@guarded
                // While the picture is aligned, simulated buttons go there, like real ones do.
                val aligning = align
                when (intent.getStringExtra("do")) {
                    "align" -> startAligning(intent.getBooleanExtra("practice", false))
                    "key" -> if (aligning == null) parts?.debug?.run(intent) else {
                        val code = intent.getIntExtra("code", 0)
                        aligning.onKey(KeyEvent(KeyEvent.ACTION_DOWN, code))
                        aligning.onKey(KeyEvent(KeyEvent.ACTION_UP, code))
                    }
                    "kind" -> parts?.kinds?.let { kinds ->
                        if (intent.hasExtra("menu")) kinds.pretendMenu(intent.getBooleanExtra("menu", false))
                        PictureKind.of(intent.getStringExtra("value"))?.let { Settings.get(context).pictureKind = it }
                        Log.i(TAG, kinds.describe())
                    }
                    else -> parts?.debug?.run(intent)
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        guarded("connect") {
            // Android may connect again without having unbound first.
            takeDown()
            bringUp()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        guarded("accessibility event") {
            when (event?.eventType) {
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOWS_CHANGED,
                -> {
                    parts?.controller?.windowChanged()
                    parts?.kinds?.windowsChanged()
                }
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        val aligning = align
        if (aligning != null) {
            var taken = true
            guarded("align key") { taken = aligning.onKey(event) }
            return taken
        }
        if (parts?.kinds?.onKey(event) == true) return true
        return parts?.router?.onKeyEvent(event) ?: false
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        guarded("unbind") { takeDown() }
        guarded("remember off") {
            ServiceKeeper.serviceStopped(this)
            if (!ServiceKeeper.isWanted(this)) KindKeeper.giveBack(this)
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        guarded("destroy") { takeDown() }
        super.onDestroy()
    }

    // The export flag only exists from Android 13; older versions take the receivers without it.
    @Suppress("UnspecifiedRegisterReceiverFlag")
    private fun bringUp() {
        val settings = Settings.get(this)
        val store = ProfileStore.get(this)
        val engines = EngineManager(this)
        val sensor = PlaybackSensor(this)
        val sampler = FrameSampler(this)
        val finder = SurfaceFinder(this)
        val probe = LayerProbe(this)
        val pill = StatusPill(this)
        val controller = ZoomController(this, settings, store, engines, sensor, sampler, finder, probe, pill, Curtain(this))
        controller.attach(QuickPanel(this, controller))
        val router = KeyRouter(this, settings, controller)
        val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "framex-debug").apply { isDaemon = true } }
        // A screenshot may come back after the service has stopped; the worker is gone by then.
        val lenient = Executor { task ->
            try {
                worker.execute(task)
            } catch (e: RejectedExecutionException) {
                Log.i(TAG, "dropped background work after stopping")
            }
        }
        val kinds = KindKeeper(this, settings, controller)
        controller.alsoDescribe = kinds::describe
        controller.kindNow = kinds::now
        controller.kindRestarts = kinds::restarts
        controller.switchKind = kinds::switchTo
        val debug = DebugCommands(this, controller, router, settings, probe, lenient)
        parts = Parts(settings, engines, sensor, sampler, controller, router, debug, kinds, worker)
        setupAsked = false

        // One part failing to start must not keep the others, or the receivers below, from starting.
        guarded("engine start") { engines.start() }
        guarded("sensor start") { sensor.start() }
        guarded("controller start") { controller.start() }

        guarded("picture type start") { kinds.start() }

        FrameXStatus.handle = handle
        FrameXStatus.update { it.copy(serviceOn = true) }

        guarded("remember on") { ServiceKeeper.serviceStarted(this) }
        settings.addListener(settingsListener)
        val helper = HelperClient.get(this)
        helper.addListener(linkListener)
        helper.connect()
        if (helper.isConnected) {
            wasLinked = true
            askHelperForSetup()
        } else {
            lookAfterHelperIn(HELPER_START_DELAY_MS)
        }

        val screen = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val debugFilter = IntentFilter(ACTION_DEBUG)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenReceiver, screen, Context.RECEIVER_NOT_EXPORTED)
            // Exported so the ADB shell can reach it; the permission keeps every ordinary app out.
            registerReceiver(debugReceiver, debugFilter, Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(screenReceiver, screen)
            registerReceiver(debugReceiver, debugFilter, Manifest.permission.DUMP, null)
        }
        Log.i(TAG, "connected")
    }

    private fun startAligning(practice: Boolean) {
        if (align != null || parts == null) return
        parts?.controller?.closePanel()
        val session = AlignSession(this, practice) { align = null }
        align = session
        if (!session.start()) align = null
    }

    private fun takeDown() {
        guarded("align end") { align?.end() }
        val p = parts ?: return
        parts = null
        main.removeCallbacksAndMessages(null)
        guarded("unregister") { unregisterReceiver(screenReceiver) }
        guarded("unregister") { unregisterReceiver(debugReceiver) }
        p.settings.removeListener(settingsListener)
        HelperClient.get(this).removeListener(linkListener)
        p.router.stop()
        guarded("picture type stop") { p.kinds.stop() }
        guarded("controller stop") { p.controller.stop() }
        guarded("engine stop") { p.engines.stop() }
        guarded("sensor stop") { p.sensor.stop() }
        guarded("sampler stop") { p.sampler.stop() }
        p.worker.shutdown()
        FrameXStatus.handle = null
        FrameXStatus.update { FrameXStatus.Snapshot(serviceOn = false) }
        Log.i(TAG, "disconnected")
    }

    /**
     * With the helper linked, has it grant what the app still lacks (the two permissions given
     * over ADB, and reading media sessions). Asked once per link: if it was done and did not
     * help, asking again would not either. If it failed or ran out of time, as it can just after
     * a restart, the next [ServiceHandle.refresh] asks again.
     */
    private fun askHelperForSetup() {
        val p = parts ?: return
        if (setupAsked || !somethingMissing(p)) return
        setupAsked = true
        HelperClient.get(this).request("SH setup") { reply ->
            guarded("helper setup") {
                Log.i(TAG, "helper setup -> $reply")
                val now = parts ?: return@guarded
                if (reply?.startsWith("OK") != true) setupAsked = false
                now.sensor.refresh()
                now.controller.refresh()
            }
        }
    }

    private fun somethingMissing(p: Parts): Boolean =
        checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.DUMP) != PackageManager.PERMISSION_GRANTED ||
            !p.sensor.canReadSessions

    /** Runs [block] on the main thread: now when already there, otherwise soon. */
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) guarded("handle", block) else main.post { guarded("handle", block) }
    }

    /** Nothing thrown inside a callback may reach the system: it would take the service down. */
    private inline fun guarded(what: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "$what failed", t)
        }
    }

    companion object {
        /** The logcat tag of the whole app. */
        const val TAG = "FrameX"

        /** The broadcast the ADB shell sends to steer the service; see [DebugCommands]. */
        const val ACTION_DEBUG = "com.isa.framextv.DEBUG"

        private const val HELPER_START_DELAY_MS = 4_000L

        /** How long a lost helper gets to come back by itself. */
        private const val HELPER_GRACE_MS = 6_000L

        /** How often a missing helper is asked for again. */
        private const val HELPER_CHECK_MS = 30_000L
    }
}
