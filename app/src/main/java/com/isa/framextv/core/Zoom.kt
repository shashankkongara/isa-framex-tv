package com.isa.framextv.core

import kotlin.math.abs

/**
 * A zoom of the whole screen.
 *
 * [sx] and [sy] are scale factors (1 = no zoom, 2 = twice as big). ([cx], [cy]) is the point of the
 * un-zoomed frame, as fractions from 0 to 1, that ends up in the middle of the screen.
 *
 * [size] makes the result smaller than the screen, in its middle and with black all around: 1 is
 * the whole screen, 0.9 nine tenths of its width and height. Only the video chip can do that.
 */
data class ZoomSpec(
    val sx: Float = 1f,
    val sy: Float = 1f,
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    val size: Float = 1f,
) {
    val isIdentity: Boolean get() = sx < 1f + EPSILON && sy < 1f + EPSILON && !isSmaller

    /** True when it leaves black all around the picture. */
    val isSmaller: Boolean get() = size < 1f - EPSILON

    val isUniform: Boolean get() = abs(sx - sy) < EPSILON

    /**
     * The same zoom made safe to show: scales held between 1 and [maxScale], and the centre moved
     * so that no edge of the frame comes inside the screen.
     */
    fun clamped(maxScale: Float = MAX_SCALE): ZoomSpec {
        // A limit below 1, or one that is not a number, leaves no zoom to allow. Passed on as it
        // is, it would make the lines below throw.
        val most = if (maxScale >= 1f) maxScale else 1f
        val x = if (sx.isNaN()) 1f else sx.coerceIn(1f, most)
        val y = if (sy.isNaN()) 1f else sy.coerceIn(1f, most)
        val halfW = 0.5f / x
        val halfH = 0.5f / y
        val centreX = if (cx.isNaN()) 0.5f else cx.coerceIn(halfW, 1f - halfW)
        val centreY = if (cy.isNaN()) 0.5f else cy.coerceIn(halfH, 1f - halfH)
        return ZoomSpec(x, y, centreX, centreY, if (size.isNaN()) 1f else size.coerceIn(MIN_SIZE, 1f))
    }

    /** The part of the un-zoomed frame that stays on screen, as fractions of the frame. */
    fun visible(): PictureRect {
        val z = clamped()
        val halfW = 0.5f / z.sx
        val halfH = 0.5f / z.sy
        return PictureRect(z.cx - halfW, z.cy - halfH, z.cx + halfW, z.cy + halfH)
    }

    /** True when [other] would look the same on screen (differences too small to see). */
    fun closeTo(other: ZoomSpec, tolerance: Float = 0.002f): Boolean =
        abs(sx - other.sx) < tolerance && abs(sy - other.sy) < tolerance &&
            abs(cx - other.cx) < tolerance && abs(cy - other.cy) < tolerance && abs(size - other.size) < tolerance

    companion object {
        const val MAX_SCALE = 4f

        /** The smallest [size]: half the screen's width and height. */
        const val MIN_SIZE = 0.5f
        const val EPSILON = 0.0005f
        val IDENTITY = ZoomSpec()
    }
}

/** A rectangle inside the frame, as fractions of the frame's width and height (0 to 1). */
data class PictureRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    /** True when it lies inside the frame and is big enough to be a picture. */
    fun isValid(): Boolean =
        left >= -0.001f && top >= -0.001f && right <= 1.001f && bottom <= 1.001f &&
            width > MIN_SIDE && height > MIN_SIDE

    /** True when it covers the frame to within [tolerance] on every side (no bars worth removing). */
    fun isFull(tolerance: Float = 0.012f): Boolean =
        left <= tolerance && top <= tolerance && right >= 1f - tolerance && bottom >= 1f - tolerance

    /** Width divided by height of this rectangle on a frame whose own shape is [frameAspect]. */
    fun aspect(frameAspect: Float): Float = if (height <= 0f) frameAspect else frameAspect * width / height

    fun closeTo(other: PictureRect, tolerance: Float): Boolean =
        abs(left - other.left) <= tolerance && abs(top - other.top) <= tolerance &&
            abs(right - other.right) <= tolerance && abs(bottom - other.bottom) <= tolerance

    /**
     * This rectangle was measured inside [window] (as fractions of the window); returns it as
     * fractions of the whole frame. Used when a screenshot shows only the zoomed part.
     */
    fun within(window: PictureRect): PictureRect = PictureRect(
        window.left + left * window.width,
        window.top + top * window.height,
        window.left + right * window.width,
        window.top + bottom * window.height,
    )

    companion object {
        const val MIN_SIDE = 0.05f
        val FULL = PictureRect(0f, 0f, 1f, 1f)

        /** A picture of shape [aspect] (width / height) centred in a frame of shape [frameAspect]. */
        fun forAspect(aspect: Float, frameAspect: Float): PictureRect {
            if (!(aspect > 0f) || !(frameAspect > 0f)) return FULL
            return if (aspect > frameAspect) {
                val h = frameAspect / aspect
                PictureRect(0f, (1f - h) / 2f, 1f, (1f + h) / 2f)
            } else {
                val w = aspect / frameAspect
                PictureRect((1f - w) / 2f, 0f, (1f + w) / 2f, 1f)
            }
        }
    }
}
