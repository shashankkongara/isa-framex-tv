package com.isa.framextv.hud

import android.accessibilityservice.AccessibilityService
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar

/**
 * A loading screen, black with a turning ring, for the moment in which a Dolby Vision film changes its
 * picture path and its size. The projector goes dark for a third of a second then. Behind this nobody
 * sees that: the screen comes softly, stays a calm while and goes softly, and the film is there
 * enlarged. The film runs on meanwhile: to pause it here would make the projector flicker.
 *
 * It takes neither focus nor touches, and it opens by itself after [LONGEST_MS], whatever happens to
 * whoever closed it. Main thread only.
 */
class Curtain(private val service: AccessibilityService) {
    private val handler = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private val late = Runnable { open() }
    private var cloth: View? = null

    val isClosed: Boolean get() = cloth != null

    /** Closes the curtain: softly, over [SOFT_MS], or at once when a dark moment is already on its way. */
    fun close(soft: Boolean = false) {
        if (cloth != null) return
        val view = FrameLayout(service).apply {
            setBackgroundColor(Color.BLACK)
            val size = resources.displayMetrics.heightPixels / RING_PART
            val ring = ProgressBar(service).apply { indeterminateTintList = ColorStateList.valueOf(Color.WHITE) }
            addView(ring, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { title = WINDOW_NAME }
        if (soft) view.alpha = 0f
        if (runCatching { windows.addView(view, params) }.isFailure) return
        cloth = view
        if (soft) view.animate().alpha(1f).setDuration(SOFT_MS)
        Log.i(TAG, "curtain closed: loading a Dolby Vision film")
        handler.postDelayed(late, LONGEST_MS)
    }

    /** Opens it softly. Safe when it is open. */
    fun open() {
        val view = cloth ?: return
        cloth = null
        handler.removeCallbacks(late)
        Log.i(TAG, "curtain opens")
        view.animate().cancel()
        view.animate().alpha(0f).setDuration(FADE_MS)
        // Not left to the animation's own end, which does not come when the screen goes off.
        handler.postDelayed({ remove(view) }, FADE_MS + 50)
    }

    /** Takes it away at once, for the end of the service. */
    fun drop() {
        val view = cloth ?: return
        cloth = null
        handler.removeCallbacks(late)
        remove(view)
    }

    private fun remove(view: View) {
        runCatching { windows.removeViewImmediate(view) }
    }

    companion object {
        /** How long the curtain takes to close softly, and to open. */
        const val SOFT_MS = 300L
        const val FADE_MS = 300L

        private const val TAG = "FrameX"
        private const val LONGEST_MS = 4_000L

        /** The ring is this part of the screen's height. */
        private const val RING_PART = 11
        private const val WINDOW_NAME = "FrameX curtain"
    }
}
