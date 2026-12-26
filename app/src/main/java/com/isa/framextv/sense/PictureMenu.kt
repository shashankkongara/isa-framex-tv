package com.isa.framextv.sense

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Sees whether the first page of the projector's own picture menu is open. On Hisense's projector it is
 * a window that floats at the left of the screen, belongs to the settings app, and names itself in its
 * heading. The heading is compared with the settings app's own word for it, whatever the language.
 *
 * Asking for a window's text can take a while, so it is done on a thread of its own.
 */
internal class PictureMenu(private val service: AccessibilityService, private val main: Handler, private val onAnswer: (Boolean) -> Unit) {
    /** What was seen: no window of the settings app, one of its other pages, or the picture menu. */
    private enum class Seen { NOTHING, OTHER, MENU }

    private var thread: HandlerThread? = null
    private var worker: Handler? = null
    private val look = Runnable { look() }

    fun start() {
        if (thread != null) return
        val fresh = HandlerThread("framex-menu").apply { start() }
        thread = fresh
        worker = Handler(fresh.looper)
    }

    fun stop() {
        worker?.removeCallbacksAndMessages(null)
        thread?.quitSafely()
        thread = null
        worker = null
    }

    /** The windows have changed. */
    fun windowsChanged() = lookIn(0L)

    private fun lookIn(ms: Long) {
        val w = worker ?: return
        w.removeCallbacks(look)
        w.postDelayed(look, ms)
    }

    private fun look() {
        val seen = try {
            see()
        } catch (t: Throwable) {
            Log.w("FrameX", "the picture menu could not be looked for", t)
            Seen.NOTHING
        }
        main.post { if (thread != null) onAnswer(seen == Seen.MENU) }
        // Turning a page inside the menu is no change of windows, so it is looked at while it is open.
        if (seen != Seen.NOTHING) lookIn(EVERY_MS)
    }

    private fun see(): Seen {
        var seen = Seen.NOTHING
        for (window in service.windows) {
            if (window.type == AccessibilityWindowInfo.TYPE_APPLICATION ||
                window.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
            ) continue
            val root = window.root ?: continue
            if (root.packageName?.toString() != SETTINGS) continue
            seen = Seen.OTHER
            val name = heading() ?: return seen
            val titles = root.findAccessibilityNodeInfosByViewId("$SETTINGS:id/$HEADING_ID")
            if (titles.any { it.isVisibleToUser && it.text?.toString() == name }) return Seen.MENU
        }
        return seen
    }

    /** The settings app's own word for the menu, in the language it is shown in. Null on devices without this menu. */
    private fun heading(): String? {
        val resources = service.packageManager.getResourcesForApplication(SETTINGS)
        val id = resources.getIdentifier(HEADING_TEXT, "string", SETTINGS)
        return if (id == 0) null else resources.getString(id)
    }

    private companion object {
        const val SETTINGS = "com.android.tv.settings"
        const val HEADING_ID = "decor_title"
        const val HEADING_TEXT = "picture_settings_title"
        const val EVERY_MS = 300L
    }
}
