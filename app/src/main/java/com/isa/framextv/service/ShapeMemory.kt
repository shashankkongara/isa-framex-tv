package com.isa.framextv.service

import com.isa.framextv.core.Presets
import com.isa.framextv.core.ZoomChoice
import kotlin.math.max

/**
 * Remembers for each app the shape the viewer last picked there, so that the on/off button can
 * bring it back where the bars cannot be seen. [read] and [write] keep a short text under a name,
 * across restarts.
 *
 * In the panel every step along the Zoom row is a choice, so on the way to 1.85:1 the viewer also
 * "chooses" 2.39:1 and 2.00:1. Only the shape they stop at counts: [chose] takes each step and
 * [settle] keeps the last one, once the panel has closed.
 */
class ShapeMemory(
    private val read: (name: String) -> String?,
    private val write: (name: String, value: String) -> Unit,
) {

    private class Pick(val pkg: String, val aspect: Float)

    /** The shape the viewer is at while still choosing. */
    private var pick: Pick? = null

    /** The viewer chose [choice] in [pkg], on a screen of shape [frameAspect]. */
    fun chose(pkg: String?, choice: ZoomChoice, frameAspect: Float) {
        // The screen's own shape zooms nothing, and a button that brings that back seems broken.
        pick = if (pkg != null && choice is ZoomChoice.Aspect && zooms(choice, frameAspect)) Pick(pkg, choice.aspect) else null
    }

    /** The viewer is done choosing. Cheap when there is nothing to keep, so it may be called often. */
    fun settle() {
        val done = pick ?: return
        pick = null
        write(KEY + done.pkg, done.aspect.toString())
    }

    /** The shape last picked in [pkg], or the one of most cinema films. */
    fun shapeFor(pkg: String?): ZoomChoice.Aspect {
        val kept = pkg?.let { read(KEY + it) }?.toFloatOrNull()?.takeIf { it > 0.2f && it < 10f }
        return ZoomChoice.Aspect(kept ?: Presets.CINEMA)
    }

    companion object {
        /** What the names given to [read] and [write] start with; the app's package follows. */
        const val KEY = "lastShape."

        /** A shape this close to the screen's own is not zoomed. */
        const val LEAST_ZOOM = 1.03f

        /** True when [shape] makes a difference on a screen of shape [frameAspect]. */
        fun zooms(shape: ZoomChoice.Aspect, frameAspect: Float): Boolean =
            max(shape.aspect / frameAspect, frameAspect / shape.aspect) >= LEAST_ZOOM
    }
}
