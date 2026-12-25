package com.isa.framextv.service

import com.isa.framextv.core.PictureRect

/**
 * Says when a video that moved, with no zoom on, is worth measuring anew: it is most likely another
 * video, a film after the trailer in the menu. A place that is not known for a moment is no move,
 * and a video that keeps going back and forth is measured anew less and less often. Without that
 * it would be measured without end, and every short clip in it taken for the film.
 */
class SurfaceMoves {
    private var last: PictureRect? = null
    private var lastTunneled = false
    private var moves = 0
    private var quietUntil = 0L

    /** The video is at [rect], and that is the place its picture belongs to: under a zoom, or while it is being measured. */
    fun follow(rect: PictureRect?, tunneled: Boolean) {
        if (rect == null) return
        last = rect
        lastTunneled = tunneled
    }

    /**
     * True when the video at [rect] is to be measured anew at [nowMs]. To be asked again and again:
     * a move that comes too soon after the last one is not forgotten, only put off. A video that is
     * suddenly [tunneled], or no longer, is another one in the same place.
     */
    fun isDue(rect: PictureRect?, tunneled: Boolean, nowMs: Long): Boolean {
        if (rect == null || nowMs < quietUntil) return false
        if (last?.closeTo(rect, SAME) == true && tunneled == lastTunneled) return false
        follow(rect, tunneled)
        quietUntil = nowMs + (PAUSE_MS shl moves.coerceAtMost(LONGEST_PAUSE))
        moves++
        return true
    }

    /** Playback started anew, so another film may be on: its first move is not put off for those before it. */
    fun playbackStarted() {
        moves = 0
        quietUntil = 0L
    }

    /** Another film or app. */
    fun reset() {
        last = null
        moves = 0
        quietUntil = 0L
    }

    companion object {
        private const val SAME = 0.005f

        /** After the first move, doubled with each one, up to a minute and a half. */
        const val PAUSE_MS = 3_000L
        private const val LONGEST_PAUSE = 5
    }
}
