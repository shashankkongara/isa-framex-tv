package com.isa.framextv.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.view.Display
import com.isa.framextv.core.RememberScope
import com.isa.framextv.core.Shape
import com.isa.framextv.core.ZoomChoice
import com.isa.framextv.data.Hotkey
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.EngineId
import com.isa.framextv.engine.HelperClient
import com.isa.framextv.hud.PanelAction
import com.isa.framextv.sense.LayerProbe
import java.io.File
import java.util.concurrent.Executor

/**
 * The commands a developer can send from an ADB shell to see and steer what the service does:
 *
 *     adb shell am broadcast -a com.isa.framextv.DEBUG --es do <command> [extras]
 *
 * - state: everything the controller knows, to logcat (tag FrameXState) and to state.txt
 * - panel [--ez show true|false]: open or close the quick panel; without "show", the other of the two
 * - key --ei code <keycode> [--es gesture single|long|double]: as if that button had been pressed
 * - choice --es value off|auto|<shape such as 2.39>
 * - prefs [--es shape crop|balanced|stretch] [--ef fill f] [--ef extra f] [--ef shiftY f] [--ez subs b]
 * - remember --es value title|app|none
 * - engine --es value auto|crop|oversize|video|magnify
 * - hold --ez on true|false: count as watching even when nothing reports playback
 * - reset [--ez shots true]: forget where the picture was found (and, with shots, what was learned
 *   about screenshots) and measure again
 * - layers: the front app's layers, to the log and to layers.txt
 * - helper --es line "<request>": a raw request to the helper; the reply goes to the log
 * - align [--ez practice true]: open the alignment screen; with practice, no projector is moved (see [FrameXService])
 * - kind [--es value dolby|hdr10|sdr] [--ez menu true|false]: choose the kind of picture; with menu, show the
 *   box as if the projector's picture menu were open (see [FrameXService])
 * - shot [--es name <file name>]: save a screenshot as PNG
 *
 * Files go to the app's external files folder. Called on the main thread; file work is done on
 * [worker].
 */
class DebugCommands(
    private val service: AccessibilityService,
    private val controller: ZoomController,
    private val router: KeyRouter,
    private val settings: Settings,
    private val probe: LayerProbe,
    private val worker: Executor,
) {

    /** Runs the command in [intent]. Unknown commands and bad values are logged and ignored. */
    fun run(intent: Intent) {
        when (val command = intent.getStringExtra("do")) {
            "state" -> publish("state.txt", STATE_TAG, controller.describe())
            "panel" -> when {
                !intent.hasExtra("show") -> controller.togglePanel()
                intent.getBooleanExtra("show", true) -> controller.openPanel()
                else -> controller.closePanel()
            }
            "key" -> {
                val code = intent.getIntExtra("code", 0)
                if (code <= 0) {
                    Log.w(TAG, "debug key: no code")
                } else {
                    router.simulate(code, gestureOf(intent.getStringExtra("gesture")))
                }
            }
            "choice" -> choiceOf(intent.getStringExtra("value"))
                ?.let { controller.onPanelAction(PanelAction.Choose(it)) }
                ?: Log.w(TAG, "debug choice: want off, auto or a shape such as 2.39")
            "prefs" -> changePrefs(intent)
            "remember" -> RememberScope.values().firstOrNull { it.key == intent.getStringExtra("value") }
                ?.let { controller.onPanelAction(PanelAction.Remember(it)) }
                ?: Log.w(TAG, "debug remember: want title, app or none")
            "engine" -> {
                val value = intent.getStringExtra("value")
                if (value == Settings.ENGINE_AUTO || EngineId.of(value) != null) {
                    // The settings listener tells the controller.
                    settings.enginePref = value ?: Settings.ENGINE_AUTO
                } else {
                    Log.w(TAG, "debug engine: want auto, crop, oversize or magnify")
                }
            }
            "hold" -> controller.setHold(intent.getBooleanExtra("on", true))
            "reset" -> controller.forgetAndMeasure(alsoScreenshots = intent.getBooleanExtra("shots", false))
            "layers" -> {
                val pkg = controller.frontPackage
                if (pkg == null) {
                    Log.i(TAG, "debug layers: no app in front")
                } else {
                    probe.describe(pkg) { text -> publish("layers.txt", TAG, "layers of $pkg\n$text") }
                }
            }
            "helper" -> {
                val line = intent.getStringExtra("line") ?: "INFO"
                HelperClient.get(service).request(line) { reply -> Log.i(TAG, "helper '$line' -> $reply") }
            }
            "shot" -> screenshot(intent.getStringExtra("name") ?: "shot")
            else -> Log.w(TAG, "debug: unknown command $command")
        }
    }

    private fun gestureOf(key: String?): Hotkey.Gesture =
        Hotkey.Gesture.values().firstOrNull { it.key == key } ?: Hotkey.Gesture.SINGLE

    private fun choiceOf(value: String?): ZoomChoice? = when (value) {
        "off" -> ZoomChoice.Off
        "auto" -> ZoomChoice.Auto
        else -> value?.toFloatOrNull()?.takeIf { it > 0.2f && it < 10f }?.let { ZoomChoice.Aspect(it) }
    }

    private fun changePrefs(intent: Intent) {
        var prefs = controller.currentPrefs
        intent.getStringExtra("shape")?.let { prefs = prefs.copy(shape = Shape.of(it)) }
        if (intent.hasExtra("fill")) prefs = prefs.copy(fill = intent.getFloatExtra("fill", prefs.fill))
        if (intent.hasExtra("extra")) prefs = prefs.copy(extra = intent.getFloatExtra("extra", prefs.extra))
        if (intent.hasExtra("shiftY")) prefs = prefs.copy(shiftY = intent.getFloatExtra("shiftY", prefs.shiftY))
        if (intent.hasExtra("subs")) prefs = prefs.copy(keepSubtitles = intent.getBooleanExtra("subs", prefs.keepSubtitles))
        controller.onPanelAction(PanelAction.ChangePrefs(prefs))
    }

    /** Writes [text] to the log, a line at a time, and to [fileName]. */
    private fun publish(fileName: String, tag: String, text: String) {
        text.lineSequence().forEach { Log.i(tag, it) }
        worker.execute {
            try {
                val file = File(service.getExternalFilesDir(null), fileName)
                file.writeText(text + "\n")
                Log.i(TAG, "wrote $file")
            } catch (t: Throwable) {
                Log.w(TAG, "could not write $fileName", t)
            }
        }
    }

    private fun screenshot(name: String) {
        if (Build.VERSION.SDK_INT < 30) {
            Log.i(TAG, "screenshot needs Android 11")
            return
        }
        // Only a plain file name: the command must not be able to write outside the app's folder.
        val safeName = name.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(60).ifEmpty { "shot" }
        val started = System.currentTimeMillis()
        // The callback runs on the worker, because copying and packing a full frame is heavy.
        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            worker,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    try {
                        val took = System.currentTimeMillis() - started
                        val buffer = result.hardwareBuffer
                        val soft = try {
                            // The wrapper holds on to the frame's memory until it is recycled.
                            val hard = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            try {
                                hard?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hard?.recycle()
                            }
                        } finally {
                            buffer.close()
                        }
                        if (soft == null) {
                            Log.i(TAG, "screenshot: no bitmap")
                            return
                        }
                        try {
                            val file = File(service.getExternalFilesDir(null), "$safeName.png")
                            file.outputStream().use { soft.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            Log.i(TAG, "screenshot ${soft.width}x${soft.height} in $took ms -> $file")
                        } finally {
                            soft.recycle()
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "screenshot could not be saved", t)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    Log.i(TAG, "screenshot failed code=$errorCode")
                }
            },
        )
    }

    companion object {
        private const val TAG = "FrameX"

        /** The logcat tag of the state dump. */
        const val STATE_TAG = "FrameXState"
    }
}
