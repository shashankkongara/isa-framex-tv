package com.isa.framextv.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import com.isa.framextv.core.PictureKind
import com.isa.framextv.core.VideoApps
import com.isa.framextv.data.Settings
import com.isa.framextv.engine.HelperClient
import com.isa.framextv.engine.HelperCommands
import com.isa.framextv.engine.HelperWire
import com.isa.framextv.hud.KindAction
import com.isa.framextv.hud.KindBox
import com.isa.framextv.hud.KindState
import com.isa.framextv.sense.PictureMenu

/**
 * Looks after the kind of picture the apps are asked for (Dolby Vision, HDR10, SDR), and has the helper
 * make the change. It is chosen in the quick panel. The box beside the projector's picture menu is gone,
 * because the viewer did not want it; it only comes up by the debug command. Main thread only.
 */
internal class KindKeeper(
    private val service: AccessibilityService,
    private val settings: Settings,
    private val controller: ZoomController,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val helper = HelperClient.get(service)
    private val rule = KindRule()
    private val box = KindBox(service, ::state, ::act)
    private val menu = PictureMenu(service, handler) { open ->
        menuOpen = open
        showOrHide()
    }
    private var menuOpen = false
    private var pretended = false
    private var running = false
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            follow()
            handler.postDelayed(this, TICK_MS)
        }
    }

    fun start() {
        running = true
        // Nothing offers it any more, so nobody could leave it.
        if (settings.pictureKind == PictureKind.SDR) settings.pictureKind = PictureKind.DOLBY_VISION
        menu.start()
        menu.windowsChanged()
        linkChanged()
        handler.postDelayed(tick, TICK_MS)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        menu.stop()
        box.hide()
    }

    fun windowsChanged() = menu.windowsChanged()

    /** One button event. True when the box used it. */
    fun onKey(event: KeyEvent): Boolean = box.onKey(event)

    fun linkChanged() {
        if (!helper.isConnected) {
            rule.linkLost()
            showOrHide()
            return
        }
        helper.request("KIND") { reply ->
            val said = HelperWire.details(reply)?.removePrefix("kind=")
            rule.told(ok = said != null, kind = PictureKind.of(said))
            showOrHide()
            follow()
        }
    }

    fun settingsChanged() {
        rule.chosen()
        showOrHide()
        follow()
    }

    /** For trying the box on a device without that menu. */
    fun pretendMenu(open: Boolean) {
        pretended = open
        showOrHide()
    }

    /** What the apps are asked for now, or null when it cannot be changed. */
    fun now(): PictureKind? = rule.active.takeIf { rule.isPossible && settings.enabled }

    /** The name of the app that a change would start again, or null. */
    fun restarts(): String? = appToRestart()?.let(controller::nameOf)

    /** Changes it at once. The app on screen is ended and opened again, or it would not notice. */
    fun switchTo(kind: PictureKind) {
        settings.pictureKind = kind
        rule.chosen()
        if (appToRestart() != null) restart() else follow()
    }

    fun describe(): String = "picture type: chosen=${settings.pictureKind.key}, active=${rule.active?.key ?: "-"}, " +
        "possible=${rule.isPossible}, failed=${rule.failed}, menu open=$menuOpen, box=${box.isShowing}"

    private fun showOrHide() {
        if (running && pretended && rule.isPossible && settings.enabled) box.show(controller.screenZoom) else box.hide()
    }

    private fun state() = KindState(settings.pictureKind, rule.active, appToRestart()?.let(controller::nameOf), rule.failed)

    /** The app on screen, when it is one that the helper may end and that can be opened again. */
    private fun appToRestart(): String? = controller.frontPackage
        ?.takeIf { VideoApps.isKnown(it) && it != service.packageName && opener(it) != null }

    private fun opener(pkg: String): Intent? =
        service.packageManager.run { getLeanbackLaunchIntentForPackage(pkg) ?: getLaunchIntentForPackage(pkg) }

    private fun act(action: KindAction) {
        when (action) {
            // The settings listener takes it from here.
            is KindAction.Choose -> if (settings.pictureKind == action.kind) settingsChanged() else settings.pictureKind = action.kind
            KindAction.Restart -> restart()
        }
    }

    /** The viewer wants it now: the app on screen is ended, and opened again with the new kind. */
    private fun restart() {
        val pkg = appToRestart() ?: return
        if (!settings.enabled || !rule.isPossible) return
        val again = opener(pkg) ?: return
        box.hide()
        pretended = false
        // Closes the menu, which would stay on top.
        if (menuOpen) service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        ask(settings.pictureKind, pkg) { service.startActivity(again.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun follow() {
        val wanted = KindRule.wanted(settings.enabled, settings.pictureKind)
        rule.due(wanted, controller.isAtRest)?.let { ask(it, null) {} }
    }

    private fun ask(kind: PictureKind, restart: String?, onDone: () -> Unit) {
        rule.asked()
        helper.request(HelperCommands.kind(kind, restart)) { reply ->
            Log.i(TAG, "picture type ${kind.key}: $reply")
            rule.answered(kind, HelperWire.isOk(reply))
            // Also after a no: the app may have been ended, and the viewer was in the middle of something.
            onDone()
            if (running) box.refresh()
        }
    }

    companion object {
        private const val TAG = "FrameX"
        private const val TICK_MS = 2_000L

        /** The viewer has switched the service off: nothing of this app's doing is to stay. */
        fun giveBack(service: AccessibilityService) {
            HelperClient.get(service).request(HelperCommands.kind(PictureKind.DOLBY_VISION)) { reply ->
                Log.i(TAG, "picture type given back: $reply")
            }
        }
    }
}
