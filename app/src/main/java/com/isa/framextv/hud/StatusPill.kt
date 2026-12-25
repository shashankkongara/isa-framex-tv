package com.isa.framextv.hud

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.TextView
import com.isa.framextv.R
import com.isa.framextv.core.ZoomSpec

/**
 * A short note at the edge of the picture ("Zoom 2.39:1"), gone after a moment. Main thread only.
 *
 * It sits in the top right corner of what the viewer sees, fades in, and fades out again. Like the
 * quick panel it is an accessibility overlay that never takes focus or touches, and its window is
 * on screen only while a note is. Call [hide] before the service goes away.
 */
class StatusPill(private val service: AccessibilityService) {

    private val handler = Handler(Looper.getMainLooper())
    private val overlay = CornerOverlay(service, WINDOW_NAME)
    private val fading = FrameTicker { step() }
    private val wake = Runnable { guarded("note timer") { step() } }

    /** The note on screen, or null when there is none. */
    private var note: TextView? = null

    /** When the note on screen fades and when it is over. */
    private var timeline: PillTimeline? = null

    /**
     * True while a note is on screen, fading or not. A look at the screen taken then has the note
     * in it.
     */
    val isShowing: Boolean get() = note != null

    /**
     * Shows [text] for [durationMs]. [zoom] is the zoom on screen, used as in [QuickPanel.setScreenZoom].
     *
     * A note that is still up is replaced: the words change and the time starts again, without a
     * blink. The text is shown on one line and cut with an ellipsis when it is too long. Blank
     * text, or a time of zero or less, shows nothing and takes away any note that is up.
     */
    fun show(text: String, zoom: ZoomSpec, durationMs: Long = 2_200L) {
        guarded("note show") {
            val words = oneLine(text)
            if (words == null || durationMs <= 0L) {
                hide()
                return
            }
            // A note mostly tells of a zoom change that starts with it, so a zoom that is news is
            // taken as setting off now, just as when the panel is told. Said before a new note
            // goes up, so that it starts where the screen is and keeps still while the picture zooms.
            overlay.screenGlidesTo(zoom)
            val now = SystemClock.uptimeMillis()
            var current = note
            var startAlpha = 0f
            if (current == null) {
                val fresh = noteView()
                fresh.alpha = 0f
                if (!overlay.put(fresh, ViewGroup.LayoutParams.WRAP_CONTENT)) return
                note = fresh
                current = fresh
            } else {
                // Carries on from how visible the old note is, so the new one does not blink.
                startAlpha = timeline?.alphaAt(now) ?: 1f
            }
            timeline = PillTimeline(now, durationMs, startAlpha)
            if (current.text.toString() != words) current.text = words
            step()
        }
    }

    /** Takes the note off the screen at once, without fading, and stops its timers. Safe when none is up. */
    fun hide() {
        guarded("note hide") {
            handler.removeCallbacks(wake)
            fading.cancel()
            timeline = null
            if (note == null) return
            note = null
            overlay.take()
        }
    }

    /** Brings the note's fading up to date and arranges to be called when it next has to change. */
    private fun step() {
        val current = note ?: return
        val line = timeline ?: return
        val now = SystemClock.uptimeMillis()
        if (line.isOver(now)) {
            hide()
            return
        }
        current.alpha = line.alphaAt(now)
        handler.removeCallbacks(wake)
        if (line.isFading(now)) {
            fading.request()
        } else {
            // Nothing changes until the fade-out starts: no need to wake up sixty times a second.
            handler.postDelayed(wake, (line.fadeOutStartMs - now).coerceAtLeast(1L))
        }
    }

    private fun noteView(): TextView {
        val res = service.resources
        val padX = res.getDimensionPixelSize(R.dimen.hud_pill_pad_x)
        val padY = res.getDimensionPixelSize(R.dimen.hud_pill_pad_y)
        val view = hudLine(service, R.dimen.hud_text_row, R.color.hud_text)
        view.setBackgroundResource(R.drawable.hud_pill)
        view.setPadding(padX, padY, padX, padY)
        view.maxWidth = res.getDimensionPixelSize(R.dimen.hud_pill_max_width)
        return view
    }

    private companion object {
        /** The window's name in system window lists. The viewer never sees it. */
        const val WINDOW_NAME = "FrameX note"
    }
}
