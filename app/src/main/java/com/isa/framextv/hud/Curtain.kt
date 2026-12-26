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
 * A loading screen, black with a turning ring, for the first moment of a Dolby Vision film whose start
 * the projector was too busy for. It shows the film's picture then, goes dark and shows it again.
 * Behind this nobody sees that, and the picture appears once, softly. The film runs on meanwhile: to
 * pause it here would make the projector flicker.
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

    /** Closes the curtain at once. */
    fun close() {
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
        if (runCatching { windows.addView(view, params) }.isFailure) return
        cloth = view
        Log.i(TAG, "curtain closed: loading a Dolby Vision film")
        handler.postDelayed(late, LONGEST_MS)
    }

    /** Opens it softly. Safe when it is open. */
    fun open() {
        val view = cloth ?: return
        cloth = null
        handler.removeCallbacks(late)
        Log.i(TAG, "curtain opens")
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

    private companion object {
        const val TAG = "FrameX"
        const val LONGEST_MS = 3_000L
        const val FADE_MS = 300L

        /** The ring is this part of the screen's height. */
        const val RING_PART = 11
        const val WINDOW_NAME = "FrameX curtain"
    }
}
